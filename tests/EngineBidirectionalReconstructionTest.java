package dev.lsiwo.motionfg;

/** Synthetic correctness tests for phase-aware bidirectional reconstruction. */
final class EngineBidirectionalReconstructionTest {
    public static void main(String[] args) {
        matchingTranslationMustReconstructMiddlePhase();
        reliabilityMustPreferTheVisibleDirection();
        invalidWarpsMustFallBackToTheOtherFrame();
        bothInvalidDirectionsMustUseNearestSourceFrame();
        invalidInputsMustBeRejected();
        System.out.println("EngineBidirectionalReconstruction tests passed.");
    }

    private static void matchingTranslationMustReconstructMiddlePhase() {
        int width = 16, height = 8, tile = 8, cells = 2;
        float[] a = gradient(width, height, 0.0f);
        float[] b = gradient(width, height, 0.1f);
        float[] fx = filled(cells, 2.0f), fy = new float[cells];
        float[] bx = filled(cells, -2.0f), by = new float[cells];
        float[] reliability = filled(cells, 1.0f);
        float[] out = EngineBidirectionalReconstruction.reconstruct(width, height, tile, 0.5f,
                a, b, fx, fy, reliability, bx, by, reliability);
        // Constant colour offset is preserved by symmetric warping and blending.
        for (int y = 1; y < height - 1; y++) {
            for (int x = 2; x < width - 2; x++) {
                int i = (y * width + x) * 3;
                for (int c = 0; c < 3; c++) {
                    check(Math.abs(out[i + c] - (a[i + c] + b[i + c]) * 0.5f) < 0.025f,
                            "middle phase should blend both reliable source frames");
                }
            }
        }
    }

    private static void reliabilityMustPreferTheVisibleDirection() {
        int width = 8, height = 8, cells = 1;
        float[] a = filled(width * height * 3, 0.2f);
        float[] b = filled(width * height * 3, 0.8f);
        float[] zero = new float[cells];
        float[] reliable = filled(cells, 1.0f);
        float[] rejected = new float[cells];
        float[] out = EngineBidirectionalReconstruction.reconstruct(width, height, 8, 0.5f,
                a, b, zero, zero, reliable, zero, zero, rejected);
        for (float value : out) check(Math.abs(value - 0.2f) < 1e-6f,
                "rejected backward direction must not contaminate the output");
    }

    private static void invalidWarpsMustFallBackToTheOtherFrame() {
        int width = 8, height = 8, cells = 1;
        float[] a = filled(width * height * 3, 0.3f);
        float[] b = filled(width * height * 3, 0.7f);
        float[] forwardX = filled(cells, 64.0f), zero = new float[cells];
        float[] reliability = filled(cells, 1.0f);
        float[] out = EngineBidirectionalReconstruction.reconstruct(width, height, 8, 0.5f,
                a, b, forwardX, zero, reliability, zero, zero, reliability);
        for (float value : out) check(Math.abs(value - 0.7f) < 1e-6f,
                "out-of-frame forward warp must use the valid reverse warp");
    }

    private static void bothInvalidDirectionsMustUseNearestSourceFrame() {
        int width = 8, height = 8, cells = 1;
        float[] a = filled(width * height * 3, 0.25f);
        float[] b = filled(width * height * 3, 0.75f);
        float[] zero = new float[cells], rejected = new float[cells];
        float[] out = EngineBidirectionalReconstruction.reconstruct(width, height, 8, 0.75f,
                a, b, zero, zero, rejected, zero, zero, rejected);
        for (float value : out) check(Math.abs(value - 0.75f) < 1e-6f,
                "fallback must select the temporally nearest source frame");
    }

    private static void invalidInputsMustBeRejected() {
        int width = 8, height = 8, cells = 1;
        float[] frame = filled(width * height * 3, 0.5f);
        float[] zero = new float[cells], reliable = filled(cells, 1.0f);
        expectFailure(() -> EngineBidirectionalReconstruction.reconstruct(
                width, height, 8, 0.0f, frame, frame, zero, zero, reliable, zero, zero, reliable));
        expectFailure(() -> EngineBidirectionalReconstruction.reconstruct(
                width, height, 8, 0.5f, frame, frame, new float[0], zero, reliable, zero, zero, reliable));
        float[] invalid = new float[] { Float.NaN };
        expectFailure(() -> EngineBidirectionalReconstruction.reconstruct(
                width, height, 8, 0.5f, frame, frame, invalid, zero, reliable, zero, zero, reliable));
        float[] badReliability = new float[] { 1.1f };
        expectFailure(() -> EngineBidirectionalReconstruction.reconstruct(
                width, height, 8, 0.5f, frame, frame, zero, zero, badReliability, zero, zero, reliable));
    }

    private static float[] gradient(int width, int height, float offset) {
        float[] values = new float[width * height * 3];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float value = Math.min(1.0f, x / (float) width + offset);
                int p = (y * width + x) * 3;
                values[p] = value;
                values[p + 1] = value;
                values[p + 2] = value;
            }
        }
        return values;
    }

    private static float[] filled(int count, float value) {
        float[] result = new float[count];
        java.util.Arrays.fill(result, value);
        return result;
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Invalid reconstruction input must fail");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
