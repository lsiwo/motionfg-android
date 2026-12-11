package dev.lsiwo.motionfg;

import java.util.function.BooleanSupplier;

/** Research-only bridge from the Java batch worker to a dedicated GLES transport.
 * No Android API dependency; the transport owns its context, PBOs and fences. */
final class Mfg1GlesBatchBridge implements EngineInferenceWorker.BatchProvider {
    interface Transport {
        /** On the external worker thread, consume owned arrays (3 RGBA texels
         * per row, 57 vec4 uniforms). Return 4 floats per row: residual,0,0,1.
         * Cancellation must not permit reuse of a live GPU resource. Return
         * only after safe completion, retirement, or context abandonment. */
        float[] execute(int rows, float[] features, float[] coefficients, BooleanSupplier current);
    }
    private final Transport transport;
    private final int maxRows;

    Mfg1GlesBatchBridge(Transport transport, int maxRows) {
        if (transport == null || maxRows < 1 || maxRows > EngineInferenceWorker.MAX_ROWS)
            throw new IllegalArgumentException("Invalid research transport capacity");
        this.transport = transport;
        this.maxRows = maxRows;
    }

    @Override public double[] predict(EngineNeuralFusionReference model, double[][] features,
            double[] priors, BooleanSupplier current) {
        if (model == null || features == null || priors == null || current == null
                || features.length != priors.length || priors.length < 1 || priors.length > maxRows)
            throw new IllegalArgumentException("Invalid MFG1 batch");
        if (!current.getAsBoolean()) return null;
        int rows = priors.length;
        float[] packed = new float[rows * 12];
        double[] ownedPriors = priors.clone();
        for (int i = 0; i < rows; i++) {
            if (!current.getAsBoolean()) return null;
            double prior = ownedPriors[i];
            if (!Double.isFinite(prior) || prior <= 0 || prior >= 1
                    || features[i] == null || features[i].length != 12)
                throw new IllegalArgumentException("Invalid MFG1 row");
            for (int k = 0; k < 12; k++) {
                double v = features[i][k];
                if (!Double.isFinite(v) || v < 0 || v > 1 + 1e-12)
                    throw new IllegalArgumentException("Invalid MFG1 feature");
                packed[i * 12 + k] = (float)v;
            }
        }
        float[] weights = java.util.Arrays.copyOf(model.researchCoefficients(), 228);
        double offset = weights[224]; // preserve before handing ownership to transport
        if (!current.getAsBoolean()) return null;
        float[] rgba = transport.execute(rows, packed, weights, current);
        if (!current.getAsBoolean()) return null;
        if (rgba == null || rgba.length != rows * 4)
            throw new IllegalStateException("Invalid MFG1 readback length");
        // Transport must not mutate returned data concurrently.
        double[] out = new double[rows];
        for (int i = 0; i < rows; i++) {
            if (!current.getAsBoolean()) return null;
            int base = i * 4;
            float residual = rgba[base];
            // 16 tanh terms, each with |head| <= 100. Allow small FP32 rounding.
            if (!Float.isFinite(residual) || Math.abs(residual) > 1600.01f
                    || rgba[base+1] != 0f || rgba[base+2] != 0f || rgba[base+3] != 1f)
                throw new IllegalStateException("Invalid MFG1 residual or marker lanes");
            double prior = ownedPriors[i];
            double z = Math.log(prior / (1-prior)) + residual + offset;
            z = Math.max(-30, Math.min(30, z));
            out[i] = 1 / (1 + Math.exp(-z));
        }
        return current.getAsBoolean() ? out : null;
    }
}
