package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Portable host/Android reference for the independently trained logistic
 * fusion/coverage models. No renderer caller or model asset is enabled.
 * Inputs are the exact normalized feature contract, not raw game buffers.
 * Neither root nor a particular GPU is required. This is not a fast backend.
 */
final class EngineNeuralFusionReference {
    static final int FEATURES = 12;
    static final int HIDDEN = 16;
    static final int PARAMETERS = HIDDEN * (FEATURES + 2) + 1;
    static final int MODEL_BYTES = 5 + PARAMETERS * 8;
    private static final int MAGIC = 0x4d464731; // MFG1, big endian.
    enum Kind {
        FG_FUSION(1), COVERAGE_REPAIR(2);
        final int id;
        Kind(int id) { this.id = id; }
    }

    private final Kind kind;
    private final double[][] hidden;
    private final double[] bias, head;
    private final double offset;

    private EngineNeuralFusionReference(Kind kind, ByteBuffer buffer) {
        this.kind = kind;
        hidden = new double[HIDDEN][FEATURES];
        bias = new double[HIDDEN];
        head = new double[HIDDEN];
        for (int j = 0; j < HIDDEN; ++j) {
            for (int k = 0; k < FEATURES; ++k) hidden[j][k] = coefficient(buffer);
        }
        for (int j = 0; j < HIDDEN; ++j) bias[j] = coefficient(buffer);
        for (int j = 0; j < HIDDEN; ++j) head[j] = coefficient(buffer);
        offset = coefficient(buffer);
        if (buffer.hasRemaining()) throw new IllegalArgumentException("Unexpected model data");
    }

    /** expectedSha256 must come from an independently trusted manifest.
     * A matching hash proves integrity, not model quality or authorization.
     */
    static EngineNeuralFusionReference load(byte[] payload, byte[] expectedSha256, Kind kind) {
        if (payload == null || payload.length != MODEL_BYTES || expectedSha256 == null
                || expectedSha256.length != 32 || kind == null) {
            throw new IllegalArgumentException("Invalid neural model size or contract");
        }
        byte[] owned = payload.clone();
        if (!MessageDigest.isEqual(digest(owned), expectedSha256)) {
            throw new IllegalArgumentException("Neural model digest mismatch");
        }
        ByteBuffer b = ByteBuffer.wrap(owned).order(ByteOrder.BIG_ENDIAN);
        if (b.getInt() != MAGIC || (b.get() & 255) != kind.id) {
            throw new IllegalArgumentException("Neural model schema mismatch");
        }
        return new EngineNeuralFusionReference(kind, b);
    }

    private static byte[] digest(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    private static double coefficient(ByteBuffer b) {
        double value = b.getDouble();
        if (!Double.isFinite(value) || Math.abs(value) > 100.0) {
            throw new IllegalArgumentException("Invalid neural coefficient");
        }
        return value;
    }

    Kind kind() { return kind; }

    /** Owned FP32 parameter snapshot for research providers, in MFG1 order. */
    float[] researchCoefficients() {
        float[] out = new float[PARAMETERS];
        int i = 0;
        for (double[] row : hidden) for (double v : row) out[i++] = (float)v;
        for (double v : bias) out[i++] = (float)v;
        for (double v : head) out[i++] = (float)v;
        out[i] = (float)offset;
        return out;
    }

    /** Pure mathematical reference; callers must retain their analytic fallback.
     * A missing or invalid observation must never be treated as model output.
     */
    double predict(double[] features, double prior) {
        if (features == null || features.length != FEATURES
                || !Double.isFinite(prior) || prior <= 0.0 || prior >= 1.0) {
            throw new IllegalArgumentException("Invalid neural features/prior");
        }
        for (double value : features) {
            if (!Double.isFinite(value) || value < 0.0 || value > 1.0 + 1.0e-12) {
                throw new IllegalArgumentException("Unnormalized neural feature");
            }
        }
        double residual = 0.0;
        for (int j = 0; j < HIDDEN; ++j) {
            double dot = 0.0;
            for (int k = 0; k < FEATURES; ++k) dot += hidden[j][k] * features[k];
            residual += head[j] * Math.tanh(dot + bias[j]);
        }
        double z = Math.log(prior / (1.0 - prior)) + residual + offset;
        z = Math.max(-30.0, Math.min(30.0, z));
        return 1.0 / (1.0 + Math.exp(-z));
    }
}
