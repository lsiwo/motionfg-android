package dev.lsiwo.motionfg;

import java.util.function.BooleanSupplier;

/**
 * Backend-neutral contract for an approved MFG1 model.
 * Implementations own their delegate/session resources and must honor the
 * cooperative current supplier. cancel() and close() may be called from a
 * different thread while initialize(), warmUp() or infer() is active; both
 * must be safe and non-blocking.
 */
interface EngineInferenceBackend extends AutoCloseable {
    String id();
    boolean supports(EngineModelCatalog.Contract contract);
    boolean isAvailable();
    boolean initialize(EngineModelCatalog.Approval approval, BooleanSupplier current);
    boolean warmUp(BooleanSupplier current);
    double[] infer(EngineNeuralFusionReference model, double[][] features,
            double[] priors, BooleanSupplier current);
    void cancel();
    @Override void close();
}
