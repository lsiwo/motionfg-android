package dev.lsiwo.motionfg;

import java.util.Arrays;

/** Synthetic forward/backward consistency and occlusion-mask tests. */
final class EngineFlowConsistencyTest {
    public static void main(String[] args) {
        staticFieldMustRemainReliable();
        matchingTranslationMustRemainReliable();
        inconsistentVectorsMustBeRejected();
        outOfFrameProjectionMustBeRejected();
        lowConfidenceMustBeRejected();
        invalidInputsMustBeRejected();
        System.out.println("EngineFlowConsistency tests passed.");
    }

    private static void staticFieldMustRemainReliable() {
        int count = 8 * 6;
        float[] zero = new float[count];
        float[] confidence = filled(count, 1.0f);
        EngineFlowConsistency.Result result = EngineFlowConsistency.evaluate(
                64, 48, 8, zero, zero, confidence, zero, zero, confidence);
        check(result.gridWidth == 8 && result.gridHeight == 6, "static grid dimensions");
        for (int i = 0; i < count; i++) {
            check(result.residual[i] == 0.0f, "static residual must be zero");
            check(result.reliability[i] == 1.0f, "static confidence must be preserved");
            check(!result.rejected[i], "static tile must not be rejected");
        }
    }

    private static void matchingTranslationMustRemainReliable() {
        int count = 8 * 6;
        float[] forwardX = filled(count, 2.0f);
        float[] forwardY = new float[count];
        float[] backwardX = filled(count, -2.0f);
        float[] backwardY = new float[count];
        float[] confidence = filled(count, 0.95f);
        EngineFlowConsistency.Result result = EngineFlowConsistency.evaluate(
                64, 48, 8, forwardX, forwardY, confidence,
                backwardX, backwardY, confidence);
        for (int i = 0; i < count; i++) {
            check(result.residual[i] < 1e-5f, "opposite translations must cancel");
            check(result.reliability[i] > 0.9f, "consistent translation must retain confidence");
            check(!result.rejected[i], "consistent translation must not be rejected");
        }
    }

    private static void inconsistentVectorsMustBeRejected() {
        int count = 8 * 6;
        float[] forwardX = filled(count, 2.0f);
        float[] zero = new float[count];
        float[] confidence = filled(count, 1.0f);
        EngineFlowConsistency.Result result = EngineFlowConsistency.evaluate(
                64, 48, 8, forwardX, zero, confidence,
                zero, zero, confidence);
        for (int i = 0; i < count; i++) {
            check(result.residual[i] > 0.5f, "mismatch residual must be measurable");
            check(result.reliability[i] == 0.0f, "inconsistent vectors must have zero reliability");
            check(result.rejected[i], "inconsistent vectors must be rejected");
        }
    }

    private static void outOfFrameProjectionMustBeRejected() {
        int count = 8 * 6;
        float[] forwardX = new float[count];
        float[] forwardY = new float[count];
        forwardX[7] = 8.0f;
        float[] zero = new float[count];
        float[] confidence = filled(count, 1.0f);
        EngineFlowConsistency.Result result = EngineFlowConsistency.evaluate(
                64, 48, 8, forwardX, forwardY, confidence, zero, zero, confidence);
        check(result.rejected[7], "projection past the right edge must be rejected");
        check(Float.isInfinite(result.residual[7]), "out-of-frame residual must be marked infinite");
        check(result.reliability[7] == 0.0f, "out-of-frame reliability must be zero");
        check(!result.rejected[0], "unaffected tile must remain valid");
    }

    private static void lowConfidenceMustBeRejected() {
        int count = 8 * 6;
        float[] zero = new float[count];
        float[] forwardConfidence = filled(count, 0.1f);
        float[] backwardConfidence = filled(count, 1.0f);
        EngineFlowConsistency.Result result = EngineFlowConsistency.evaluate(
                64, 48, 8, zero, zero, forwardConfidence,
                zero, zero, backwardConfidence);
        check(result.rejected[0], "low confidence must reject a tile");
        check(result.reliability[0] == 0.0f, "rejected confidence must be zero");
    }

    private static void invalidInputsMustBeRejected() {
        int count = 8 * 6;
        float[] zero = new float[count];
        float[] confidence = filled(count, 1.0f);
        expectFailure(() -> EngineFlowConsistency.evaluate(
                0, 48, 8, zero, zero, confidence, zero, zero, confidence));
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 12, zero, zero, confidence, zero, zero, confidence));
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 8, null, zero, confidence, zero, zero, confidence));
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 8, zero, zero, confidence, zero, zero, new float[count - 1]));
        float[] invalidConfidence = Arrays.copyOf(confidence, count);
        invalidConfidence[0] = Float.NaN;
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 8, zero, zero, invalidConfidence, zero, zero, confidence));
        invalidConfidence[0] = 1.5f;
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 8, zero, zero, invalidConfidence, zero, zero, confidence));
        float[] excessiveFlow = Arrays.copyOf(zero, count);
        excessiveFlow[0] = 65.0f;
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 8, excessiveFlow, zero, confidence, zero, zero, confidence));
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 8, zero, zero, confidence, zero, zero, confidence,
                Float.NaN, 0.01f, 0.1f));
        expectFailure(() -> EngineFlowConsistency.evaluate(
                64, 48, 8, zero, zero, confidence, zero, zero, confidence,
                0.5f, 2.0f, 0.1f));
    }

    private static float[] filled(int count, float value) {
        float[] values = new float[count];
        Arrays.fill(values, value);
        return values;
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("invalid consistency input was accepted");
        } catch (IllegalArgumentException expected) {
            // Expected invalid-input rejection.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
