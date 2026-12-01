package dev.lsiwo.motionfg;

public final class ReferenceMotionSolverTest {
    public static void main(String[] args) {
        staticFrameHasZeroMotion();
        translatedTextureHasExpectedDirection();
        subpixelTranslationIsRefined();
        flatFrameHasLowConfidence();
        searchStaysInsideConfiguredBound();
        paddedStrideIsSupported();
        invalidBuffersAreRejected();
        System.out.println("ReferenceMotionSolver tests passed.");
    }

    private static void staticFrameHasZeroMotion() {
        byte[] frame = texture(96, 80);
        ReferenceMotionSolver.FlowField flow = ReferenceMotionSolver.solve(
                frame, frame, 96, 80, 96, 8, 3, 12);
        check(flow.validTiles > 0, "static frame should produce valid tiles");
        check(Math.abs(flow.dxAt(5, 4)) <= 1f, "static scene horizontal motion should be near zero");
        check(Math.abs(flow.dyAt(5, 4)) <= 1f, "static scene vertical motion should be near zero");
        check(flow.meanBestCost < 0.02f, "static scene should have a low matching cost");
    }

    private static void translatedTextureHasExpectedDirection() {
        int width = 128;
        int height = 96;
        int shiftX = 4;
        int shiftY = -2;
        byte[] before = texture(width, height);
        byte[] after = translate(before, width, height, shiftX, shiftY);
        ReferenceMotionSolver.FlowField flow = ReferenceMotionSolver.solve(
                before, after, width, height, width, 8, 3, 12);
        float dx = flow.dxAt(7, 5);
        float dy = flow.dyAt(7, 5);
        check(Math.abs(dx - shiftX) <= 1f, "flow must point from previous to translated current frame: dx=" + dx);
        check(Math.abs(dy - shiftY) <= 1f, "flow vertical direction mismatch: dy=" + dy);
        check(flow.confidenceAt(7, 5) > 0.10f, "textured translation should not be fully ambiguous");
    }

    private static void subpixelTranslationIsRefined() {
        int width = 128;
        int height = 96;
        byte[] before = smoothTexture(width, height);
        byte[] after = translateSubpixel(before, width, height, 3.25f, -1.5f);
        ReferenceMotionSolver.FlowField flow = ReferenceMotionSolver.solve(
                before, after, width, height, width, 8, 4, 10);
        float dx = flow.dxAt(7, 5);
        float dy = flow.dyAt(7, 5);
        check(dx > 2.8f && dx < 3.7f, "subpixel x refinement should recover fractional motion: dx=" + dx);
        check(dy > -2.0f && dy < -1.0f, "subpixel y refinement should recover fractional motion: dy=" + dy);
    }

    private static void flatFrameHasLowConfidence() {
        byte[] frame = new byte[64 * 64];
        for (int i = 0; i < frame.length; i++) frame[i] = (byte) 127;
        ReferenceMotionSolver.FlowField flow = ReferenceMotionSolver.solve(
                frame, frame, 64, 64, 64, 8, 3, 8);
        check(flow.confidenceAt(3, 3) < 0.01f, "uniform images must not report confident motion");
    }

    private static void searchStaysInsideConfiguredBound() {
        int width = 96;
        int height = 80;
        byte[] before = texture(width, height);
        byte[] after = translate(before, width, height, 10, 0);
        ReferenceMotionSolver.FlowField flow = ReferenceMotionSolver.solve(
                before, after, width, height, width, 8, 3, 3);
        check(Math.abs(flow.dxAt(4, 4)) <= 3f, "solver exceeded max displacement bound");
        check(Math.abs(flow.dyAt(4, 4)) <= 3f, "solver exceeded vertical displacement bound");
    }

    private static void paddedStrideIsSupported() {
        int width = 64;
        int height = 64;
        int stride = 72;
        byte[] compact = texture(width, height);
        byte[] padded = new byte[(height - 1) * stride + width];
        for (int y = 0; y < height; y++) {
            System.arraycopy(compact, y * width, padded, y * stride, width);
        }
        ReferenceMotionSolver.FlowField flow = ReferenceMotionSolver.solve(
                padded, padded, width, height, stride, 8, 2, 4);
        check(flow.validTiles > 0, "padded-stride image should be accepted");
        check(flow.meanBestCost < 0.02f, "padded-stride copy should match itself");
    }

    private static void invalidBuffersAreRejected() {
        boolean rejected = false;
        try {
            ReferenceMotionSolver.solve(new byte[4], new byte[4], 64, 64,
                    64, 8, 2, 4);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected, "undersized frame buffers must be rejected");
    }

    private static byte[] texture(int width, int height) {
        byte[] frame = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int cellX = x / 2;
                int cellY = y / 2;
                int value = (cellX * 73 + cellY * 151 + cellX * cellY * 19
                        + (cellX ^ (cellY * 3)) * 29) & 0xff;
                frame[y * width + x] = (byte) value;
            }
        }
        return frame;
    }

    private static byte[] smoothTexture(int width, int height) {
        byte[] frame = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double value = 128.0 + 42.0 * Math.sin(x * 0.12 + y * 0.04)
                        + 35.0 * Math.cos(y * 0.16 - x * 0.025)
                        + 20.0 * Math.sin((x + y) * 0.08);
                frame[y * width + x] = (byte) Math.max(0, Math.min(255, (int) Math.round(value)));
            }
        }
        return frame;
    }

    private static byte[] translateSubpixel(byte[] source, int width, int height,
            float shiftX, float shiftY) {
        byte[] target = new byte[source.length];
        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                float sx = x - shiftX;
                float sy = y - shiftY;
                int x0 = (int) Math.floor(sx);
                int y0 = (int) Math.floor(sy);
                int x1 = x0 + 1;
                int y1 = y0 + 1;
                if (x0 < 0 || y0 < 0 || x1 >= width || y1 >= height) continue;
                float fx = sx - x0;
                float fy = sy - y0;
                float a = source[y0 * width + x0] & 0xff;
                float b = source[y0 * width + x1] & 0xff;
                float c = source[y1 * width + x0] & 0xff;
                float d = source[y1 * width + x1] & 0xff;
                float top = a + (b - a) * fx;
                float bottom = c + (d - c) * fx;
                target[y * width + x] = (byte) Math.round(top + (bottom - top) * fy);
            }
        }
        return target;
    }

    private static byte[] translate(byte[] source, int width, int height,
            int shiftX, int shiftY) {
        byte[] target = new byte[source.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int sourceX = x - shiftX;
                int sourceY = y - shiftY;
                if (sourceX >= 0 && sourceX < width && sourceY >= 0 && sourceY < height) {
                    target[y * width + x] = source[sourceY * width + sourceX];
                }
            }
        }
        return target;
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
