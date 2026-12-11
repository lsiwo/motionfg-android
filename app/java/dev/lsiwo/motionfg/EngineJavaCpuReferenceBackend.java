package dev.lsiwo.motionfg;

import java.util.function.BooleanSupplier;

/**
 * Deterministic Java CPU reference adapter for the approved MFG1 scalar model.
 * This is not XNNPACK, an optimized runtime, a vendor delegate or a renderer path.
 */
final class EngineJavaCpuReferenceBackend implements EngineInferenceBackend {
    private EngineModelCatalog.Approval approval;
    private long epoch;
    private boolean closed;

    @Override public String id() { return "mfg1-java-cpu-reference"; }

    @Override public synchronized boolean supports(EngineModelCatalog.Contract contract) {
        return !closed && (contract==EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1
                || contract==EngineModelCatalog.Contract.COVERAGE_GRAY8_SRGB_V1);
    }

    @Override public synchronized boolean isAvailable() { return !closed; }

    @Override public boolean initialize(EngineModelCatalog.Approval candidate, BooleanSupplier current) {
        if(candidate==null || current==null || candidate.deployment() || candidate.model()==null
                || candidate.model().kind()!=candidate.contract.kind) return false;
        final long ticket;
        synchronized(this) {
            if(closed) return false;
            if(approval!=null) return approval==candidate;
            ticket=epoch;
        }
        // Never execute caller code while holding this backend's lifecycle monitor.
        if(!current.getAsBoolean()) return false;
        synchronized(this) {
            if(closed || epoch!=ticket) return false;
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
        double value=candidate.model().predict(
                new double[EngineNeuralFusionReference.FEATURES],0.5);
        return Double.isFinite(value) && value>=0.0 && value<=1.0
                && current.getAsBoolean() && isCurrent(ticket);
    }

    @Override public double[] infer(EngineNeuralFusionReference model,double[][] features,
            double[] priors,BooleanSupplier current) {
        if(model==null || features==null || priors==null || current==null
                || features.length==0 || features.length!=priors.length) return null;
        final long ticket;
        synchronized(this) {
            if(closed || approval==null || model!=approval.model()) return null;
            ticket=epoch;
        }
        double[] output=new double[priors.length];
        for(int i=0;i<output.length;i++) {
            // Callbacks and model math stay outside the monitor so cancellation/close remain
            // responsive while a batch is being evaluated.
            if(!current.getAsBoolean() || !isCurrent(ticket)) return null;
            double value=model.predict(features[i],priors[i]);
            if(!Double.isFinite(value) || value<0.0 || value>1.0) return null;
            output[i]=value;
        }
        return current.getAsBoolean() && isCurrent(ticket) ? output : null;
    }

    private synchronized boolean isCurrent(long ticket) { return !closed && epoch==ticket; }
    @Override public synchronized void cancel() { epoch++; }
    @Override public synchronized void close() { closed=true; epoch++; approval=null; }
}
