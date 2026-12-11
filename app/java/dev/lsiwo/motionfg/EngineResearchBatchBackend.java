package dev.lsiwo.motionfg;

import java.util.function.BooleanSupplier;

/** Lifecycle adapter for the existing portable MFG1 research batch provider. */
final class EngineResearchBatchBackend implements EngineInferenceBackend {
    private final EngineInferenceWorker.BatchProvider provider;
    private EngineModelCatalog.Approval approval;
    private long epoch;
    private boolean closed;

    EngineResearchBatchBackend(EngineInferenceWorker.BatchProvider provider) {
        if(provider==null) throw new IllegalArgumentException("Research provider required");
        this.provider=provider;
    }
    @Override public String id() { return "mfg1-research-batch"; }
    @Override public synchronized boolean supports(EngineModelCatalog.Contract contract) {
        return !closed && contract!=null;
    }
    @Override public synchronized boolean isAvailable() { return !closed; }
    @Override public boolean initialize(EngineModelCatalog.Approval candidate, BooleanSupplier current) {
        if(candidate==null || current==null || candidate.deployment() || candidate.model()==null
                || !current.getAsBoolean()) return false;
        // The caller's cancellation/deadline predicate is external code: never invoke it while
        // holding this backend's monitor, or a concurrent cancel/close can deadlock.
        synchronized(this) {
            if(closed) return false;
            if(approval!=null) return approval==candidate;
            approval=candidate;
            return true;
        }
    }
    @Override public boolean warmUp(BooleanSupplier current) {
        if(current==null || !current.getAsBoolean()) return false;
        final EngineModelCatalog.Approval candidate;
        final long ticket;
        synchronized(this) {
            if(closed || approval==null) return false;
            candidate=approval; ticket=epoch;
        }
        double[] output=provider.predict(candidate.model(),new double[][]{new double[EngineNeuralFusionReference.FEATURES]},
                new double[]{0.5},()->current.getAsBoolean() && isCurrent(ticket));
        return current.getAsBoolean() && isCurrent(ticket) && output!=null && output.length==1
                && Double.isFinite(output[0]) && output[0]>=0.0 && output[0]<=1.0;
    }
    @Override public double[] infer(EngineNeuralFusionReference model,double[][] features,
            double[] priors,BooleanSupplier current) {
        final long ticket;
        synchronized(this) {
            if(closed || approval==null || model!=approval.model() || current==null) return null;
            ticket=epoch;
        }
        return provider.predict(model,features,priors,()->current.getAsBoolean() && isCurrent(ticket));
    }
    private synchronized boolean isCurrent(long ticket) { return !closed && epoch==ticket; }
    @Override public synchronized void cancel() { epoch++; }
    @Override public synchronized void close() { closed=true; epoch++; approval=null; }
}
