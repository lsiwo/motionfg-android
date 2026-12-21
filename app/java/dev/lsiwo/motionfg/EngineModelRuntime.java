package dev.lsiwo.motionfg;

import java.util.function.BooleanSupplier;

/**
 * Bounded, single-model runtime lifecycle. Model bytes must first be opened by
 * EngineModelCatalog, which validates the source-owned SHA-256 and contract.
 * This class does not choose an unmeasured delegate or connect to GlVideo.
 */
final class EngineModelRuntime implements AutoCloseable {
    static final int MAX_ROWS = 4096;
    enum State { NEW, PREPARING, READY, FAILED, CLOSED }
    enum Status { READY, COMPLETED, UNAVAILABLE, BUSY, DROPPED, INVALID, FAILED }

    static final class Result {
        final Status status;
        private final double[] values;
        private Result(Status status, double[] values) {
            this.status=status;
            this.values=values==null?null:values.clone();
        }
        double[] values() { return values==null?null:values.clone(); }
    }

    private final EngineModelCatalog.Approval approval;
    private final EngineInferenceBackend backend;
    private State state=State.NEW;
    private long epoch;
    private boolean busy, closePending, backendClosed;

    private EngineModelRuntime(EngineModelCatalog.Approval approval, EngineInferenceBackend backend) {
        this.approval=approval; this.backend=backend;
    }
    static EngineModelRuntime forResearch(EngineModelCatalog.Approval approval,
            EngineInferenceBackend backend) {
        if(approval==null || approval.deployment() || backend==null)
            throw new IllegalArgumentException("Research approval and backend required");
        return new EngineModelRuntime(approval,backend);
    }
    static EngineModelRuntime forProduction(EngineModelCatalog.Approval approval,
            EngineInferenceBackend backend) {
        if(approval==null || !approval.deployment() || backend==null)
            throw new IllegalArgumentException("Deployment approval and backend required");
        return new EngineModelRuntime(approval,backend);
    }

    synchronized State state() { return state; }
    String backendId() { return backend.id(); }

    /** One-time initialize + warm-up. READY reuses the already loaded model/session. */
    Status prepare(BooleanSupplier current) {
        if(current==null) return Status.INVALID;
        final long ticket;
        synchronized(this) {
            if(state==State.READY) return Status.READY;
            if(state==State.PREPARING || busy) return Status.BUSY;
            if(state!=State.NEW) return Status.UNAVAILABLE;
            state=State.PREPARING; busy=true; ticket=epoch;
        }
        Status result=Status.FAILED;
        try {
            String id=backend.id();
            if(id==null || id.trim().isEmpty()) result=Status.INVALID;
            else if(!backend.isAvailable() || !backend.supports(approval.contract)) result=Status.UNAVAILABLE;
            else if(!current.getAsBoolean()) result=Status.DROPPED;
            else if(!backend.initialize(approval,()->current.getAsBoolean() && isPreparing(ticket)))
                result=current.getAsBoolean() && isPreparing(ticket)?Status.FAILED:Status.DROPPED;
            else if(!current.getAsBoolean() || !isPreparing(ticket)) result=Status.DROPPED;
            else if(!backend.warmUp(()->current.getAsBoolean() && isPreparing(ticket)))
                result=current.getAsBoolean() && isPreparing(ticket)?Status.FAILED:Status.DROPPED;
            else if(!current.getAsBoolean() || !isPreparing(ticket)) result=Status.DROPPED;
            else result=Status.READY;
        } catch(RuntimeException failure) {
            result=Status.FAILED;
        }
        boolean shutdown;
        synchronized(this) {
            busy=false;
            if(state==State.CLOSED) {
                result=Status.DROPPED;
                closePending=true;
            } else if(epoch!=ticket) {
                state=State.FAILED;
                result=Status.DROPPED;
                closePending=true;
            } else if(result==Status.READY) {
                state=State.READY;
            } else {
                state=State.FAILED;
                epoch++;
                closePending=true;
            }
            shutdown=closePending && !backendClosed;
        }
        if(shutdown) shutdownBackend();
        return result;
    }

    /** Input geometry is rejected before cloning or backend allocation. */
    Result infer(double[][] features, double[] priors, BooleanSupplier current) {
        if(current==null || features==null || priors==null || features.length<1
                || features.length>MAX_ROWS || features.length!=priors.length)
            return new Result(Status.INVALID,null);
        int rows=features.length;
        for(int i=0;i<rows;i++)
            if(!validRow(features[i],priors[i])) return new Result(Status.INVALID,null);
        final long ticket;
        synchronized(this) {
            if(state!=State.READY) return new Result(Status.UNAVAILABLE,null);
            if(busy) return new Result(Status.BUSY,null);
            busy=true; ticket=epoch;
        }
        BooleanSupplier live=()->current.getAsBoolean() && isCurrent(ticket);
        try {
            if(!live.getAsBoolean()) return new Result(Status.DROPPED,null);
            double[][] owned=new double[rows][];
            double[] ownedPriors=priors.clone();
            // Only a validated owned snapshot may reach a backend. A producer
            // can replace a borrowed row between the initial check and copy.
            for(int i=0;i<rows;i++) {
                double[] row=features[i];
                if(row==null || row.length!=EngineNeuralFusionReference.FEATURES)
                    return new Result(Status.INVALID,null);
                owned[i]=row.clone();
                if(!validRow(owned[i],ownedPriors[i])) return new Result(Status.INVALID,null);
            }
            if(!live.getAsBoolean()) return new Result(Status.DROPPED,null);
            double[] output=backend.infer(approval.model(),owned,ownedPriors,live);
            if(!live.getAsBoolean()) return new Result(Status.DROPPED,null);
            if(output==null || output.length!=rows) {
                failBackend();
                return new Result(Status.FAILED,null);
            }
            double[] result=output.clone();
            for(double value:result) {
                if(!Double.isFinite(value) || value<0.0 || value>1.0) {
                    failBackend();
                    return new Result(Status.FAILED,null);
                }
            }
            if(!live.getAsBoolean()) return new Result(Status.DROPPED,null);
            return new Result(Status.COMPLETED,result);
        } catch(RuntimeException failure) {
            if(!isCurrent(ticket)) return new Result(Status.DROPPED,null);
            failBackend();
            return new Result(Status.FAILED,null);
        } finally {
            boolean shutdown;
            synchronized(this) {
                busy=false;
                shutdown=closePending && !backendClosed;
            }
            if(shutdown) shutdownBackend();
        }
    }

    private static boolean validRow(double[] row,double prior) {
        if(row==null || row.length!=EngineNeuralFusionReference.FEATURES
                || !Double.isFinite(prior) || prior<=0.0 || prior>=1.0) return false;
        for(double value:row)
            if(!Double.isFinite(value) || value<0.0 || value>1.0+1.0e-12) return false;
        return true;
    }

    private synchronized boolean isCurrent(long ticket) {
        return state==State.READY && epoch==ticket;
    }
    private synchronized boolean isPreparing(long ticket) {
        return state==State.PREPARING && epoch==ticket;
    }

    /** Invalidate an in-flight batch; the runtime remains reusable after it drains. */
    void cancelCurrent() {
        synchronized(this) {
            if(state!=State.READY && state!=State.PREPARING) return;
            epoch++;
        }
        try { backend.cancel(); }
        catch(RuntimeException failure) { failBackend(); }
    }

    private void failBackend() {
        boolean shutdown;
        synchronized(this) {
            if(state!=State.CLOSED) state=State.FAILED;
            epoch++;
            closePending=true;
            shutdown=!busy && !backendClosed;
        }
        try { backend.cancel(); } catch(RuntimeException ignored) { }
        if(shutdown) shutdownBackend();
    }

    private void shutdownBackend() {
        synchronized(this) {
            if(backendClosed) return;
            backendClosed=true;
        }
        try { backend.close(); } catch(RuntimeException ignored) { }
    }

    /** Close defers backend destruction until any active initialize/infer call drains. */
    @Override public void close() {
        boolean shutdown;
        synchronized(this) {
            if(state==State.CLOSED) return;
            state=State.CLOSED; epoch++; closePending=true;
            shutdown=!busy && !backendClosed;
        }
        try { backend.cancel(); } catch(RuntimeException ignored) { }
        if(shutdown) shutdownBackend();
    }
}
