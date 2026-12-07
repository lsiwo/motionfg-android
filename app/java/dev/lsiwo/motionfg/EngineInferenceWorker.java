package dev.lsiwo.motionfg;

import java.util.function.LongSupplier;

/** Bounded CPU reference worker. Caller owns the worker thread and model approval. */
final class EngineInferenceWorker {
    static final int MAX_ROWS = 4096;
    enum Run { IDLE, BUSY, DROPPED, COMPLETED, FAILED }
    private final EngineNeuralFusionReference model;
    private final EngineModelCatalog.Contract contract;
    private long generation = -1, sequence = -1;
    private boolean closed;
    private Ticket pending, running, latest;
    private static final class Ticket {
        final Job job;
        Ticket(Job job) { this.job=job; }
    }
    private Result ready;

    private EngineInferenceWorker(EngineModelCatalog.Approval approval) {
        this.model=approval.model(); this.contract=approval.contract;
    }
    static EngineInferenceWorker forProduction(EngineModelCatalog.Approval approval) {
        if (approval==null || !approval.deployment()) throw new IllegalArgumentException("No deployment approval");
        return new EngineInferenceWorker(approval);
    }
    static EngineInferenceWorker forResearch(EngineModelCatalog.Approval approval) {
        if (approval==null || approval.deployment()) throw new IllegalArgumentException("No research approval");
        return new EngineInferenceWorker(approval);
    }

    static final class Job {
        final long generation, sequence, source, deadline, maxAge, pre, infer, post, reserve;
        final EngineModelCatalog.Contract contract;
        private final double[][] features;
        private final double[] priors;
        Job(EngineModelCatalog.Contract contract, long generation, long sequence, long source, long deadline, long maxAge,
                long pre, long infer, long post, long reserve, double[][] features, double[] priors) {
            if (contract == null || features == null || priors == null || features.length != priors.length
                    || features.length == 0 || features.length > MAX_ROWS)
                throw new IllegalArgumentException("Invalid inference batch");
            this.contract=contract;
            this.generation=generation; this.sequence=sequence; this.source=source;
            this.deadline=deadline; this.maxAge=maxAge; this.pre=pre; this.infer=infer;
            this.post=post; this.reserve=reserve;
            this.features=new double[features.length][]; this.priors=priors.clone();
            for (int i=0;i<features.length;i++) {
                if (features[i]==null || features[i].length!=EngineNeuralFusionReference.FEATURES)
                    throw new IllegalArgumentException("Invalid feature row");
                this.features[i]=features[i].clone();
            }
        }
    }
    static final class Result {
        final Job job;
        final long started;
        private final double[] values;
        private final Ticket ticket;
        private Result(Ticket ticket, long started, double[] values) {
            this.ticket=ticket; this.job=ticket.job; this.started=started; this.values=values;
        }
        double[] values() { return values.clone(); }
    }

    synchronized void advance(long gen, long seq) {
        if (closed || gen<0 || seq<0 || gen<generation || (gen==generation && seq<sequence))
            throw new IllegalArgumentException("Invalid generation/sequence");
        if (gen!=generation || seq!=sequence) {
            generation=gen; sequence=seq; pending=null; latest=null; ready=null;
        }
    }
    private EngineInferenceGate.Reason before(Job j,long now) {
        return EngineInferenceGate.before(true,!closed && model!=null,j.generation,j.sequence,
                generation,sequence,j.source,now,j.deadline,j.maxAge,j.pre,j.infer,j.post,j.reserve);
    }
    private EngineInferenceGate.Reason after(Job j,long started,long now) {
        return EngineInferenceGate.after(j.generation,j.sequence,generation,sequence,j.source,
                started,now,j.deadline,j.maxAge,j.reserve,true);
    }
    synchronized EngineInferenceGate.Reason submit(Job j,long now) {
        if (j==null || j.contract!=contract) return EngineInferenceGate.Reason.INVALID;
        EngineInferenceGate.Reason reason=before(j,now);
        if (reason==EngineInferenceGate.Reason.READY) {
            pending=new Ticket(j); latest=pending; ready=null;
        }
        return reason;
    }
    private synchronized boolean current(Ticket ticket,long started,long now) {
        return !closed && latest==ticket && after(ticket.job,started,now)==EngineInferenceGate.Reason.READY;
    }
    // Call only from an external worker, never the GL thread. No callback under lock.
    Run runNext(LongSupplier clock) {
        final Ticket ticket;
        synchronized(this) {
            if (running!=null) return Run.BUSY;
            if (closed || pending==null) return Run.IDLE;
            ticket=pending; pending=null; running=ticket;
        }
        final Job j=ticket.job;
        try {
            long started=clock.getAsLong();
            synchronized(this) {
                if (latest!=ticket || before(j,started)!=EngineInferenceGate.Reason.READY) return Run.DROPPED;
            }
            double[] values=new double[j.priors.length];
            for (int i=0;i<values.length;i++) {
                if (!current(ticket,started,clock.getAsLong())) return Run.DROPPED;
                double v=model.predict(j.features[i],j.priors[i]);
                if (!Double.isFinite(v) || v<0 || v>1) return Run.FAILED;
                values[i]=v;
            }
            long finished=clock.getAsLong();
            synchronized(this) {
                if (!current(ticket,started,finished)) return Run.DROPPED;
                ready=new Result(ticket,started,values);
                return Run.COMPLETED;
            }
        } catch (RuntimeException failure) {
            return Run.FAILED;
        } finally {
            synchronized(this) { running=null; }
        }
    }
    // Consume once; caller must also recheck immediately before actual presentation.
    synchronized Result take(long now) {
        Result r=ready; ready=null;
        return canPresent(r,now) ? r : null;
    }
    synchronized boolean canPresent(Result r,long now) {
        return r!=null && current(r.ticket,r.started,now);
    }
    synchronized void close() {
        closed=true; pending=null; latest=null; ready=null;
    }
}
