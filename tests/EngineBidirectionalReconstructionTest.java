package dev.lsiwo.motionfg;

/** Synthetic correctness tests for phase-aware bidirectional reconstruction. */
final class EngineBidirectionalReconstructionTest {
    public static void main(String[] args) {
        matchingTranslationMustReconstructMiddlePhase();
        reverseWarpMustUsePreviousToCurrentSign();
        reliabilityMustPreferTheVisibleDirection();
        invalidWarpsMustFallBackToTheOtherFrame();
        bothInvalidDirectionsMustUseNearestSourceFrame();
        invalidInputsMustBeRejected();
        System.out.println("EngineBidirectionalReconstruction tests passed.");
    }

    private static void matchingTranslationMustReconstructMiddlePhase() {
        int width = 16, height = 8, tile = 8, cells = 2;
        float[] a = filled(width * height * 3, 0.2f);
        float[] b = filled(width * height * 3, 0.6f);
        float[] fx = filled(cells, 2.0f), fy = new float[cells];
        float[] bx = filled(cells, -2.0f), by = new float[cells];
        float[] reliability = filled(cells, 1.0f);
        float[] out = EngineBidirectionalReconstruction.reconstruct(width, height, tile, 0.5f,
                a, b, fx, fy, reliability, bx, by, reliability);
        // The left edge can only use frame B; the right edge can only use frame A.
        // Interior pixels have two valid warped samples and blend to 0.4.
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float expected = x == 0 ? 0.6f : (x == width - 1 ? 0.2f : 0.4f);
                int pixel = (y * width + x) * 3;
                for (int channel = 0; channel < 3; channel++) {
                    check(Math.abs(out[pixel + channel] - expected) < 1e-6f,
                            (x == 0 || x == width - 1)
                                    ? "one-sided edge warp must use the valid source frame"
                                    : "middle phase should blend both reliable source frames");
                }
            }
        }
    }

    private static void reverseWarpMustUsePreviousToCurrentSign() {
        int width = 32, height = 8, tile = 8, cells = width / tile;
        float[] a = gradient(width, height, 0.0f);
        float[] b = shiftRight(a, width, height, 2);
        float[] forwardX = filled(cells, 2.0f);
        float[] backwardX = filled(cells, -2.0f);
        float[] zero = new float[cells];
        float[] reliability = filled(cells, 1.0f);
        float[] out = EngineBidirectionalReconstruction.reconstruct(width, height, tile, 0.5f,
                a, b, forwardX, zero, reliability, backwardX, zero, reliability);
        for (int y = 0; y < height; y++) {
            for (int x = 3; x < width - 3; x++) {
                int output = (y * width + x) * 3;
                int expected = (y * width + x - 1) * 3;
                for (int channel = 0; channel < 3; channel++) {
                    check(Math.abs(out[output + channel] - a[expected + channel]) < 1e-6f,
                            "forward and reverse warps must sample the same translated scene point");
                }
            }
        }
    }

    private static float[] shiftRight(float[] source, int width, int height, int shift) {
        float[] result = new float[source.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int sourceX = Math.max(0, x - shift);
                for (int channel = 0; channel < 3; channel++) {
                    result[(y * width + x) * 3 + channel] =
                            source[(y * width + sourceX) * 3 + channel];
                }
            }
        }
        return result;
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
