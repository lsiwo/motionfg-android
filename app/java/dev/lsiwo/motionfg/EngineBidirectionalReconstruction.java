package dev.lsiwo.motionfg;

/**
 * Deterministic CPU reference for phase-aware bidirectional frame reconstruction.
 *
 * Flow vectors are expressed in full-resolution image pixels and sampled from
 * a tile-centred grid. This reference is deliberately conservative: invalid
 * warps lose their vote, low-reliability samples are down-weighted, and a
 * source-frame fallback is used when neither direction can provide a sample.
 * It is not connected to the production renderer.
 */
final class EngineBidirectionalReconstruction {
    private static final float MAX_VECTOR = 64.0f;

    private EngineBidirectionalReconstruction() {}

    static float[] reconstruct(int width, int height, int tileSize, float phase,
            float[] frameA, float[] frameB,
            float[] forwardX, float[] forwardY, float[] forwardReliability,
            float[] backwardX, float[] backwardY, float[] backwardReliability) {
        if (width <= 0 || height <= 0 || tileSize < 8 || tileSize > 64
                || (tileSize & (tileSize - 1)) != 0
                || !Float.isFinite(phase) || phase <= 0.0f || phase >= 1.0f) {
            throw new IllegalArgumentException("Invalid reconstruction geometry or phase");
        }
        long pixelCount = (long) width * height;
        if (pixelCount > Integer.MAX_VALUE / 3) {
            throw new IllegalArgumentException("Image is too large");
        }
        int channels = (int) pixelCount * 3;
        requireLength(frameA, channels, "frame A");
        requireLength(frameB, channels, "frame B");

        int gridWidth = (width + tileSize - 1) / tileSize;
        int gridHeight = (height + tileSize - 1) / tileSize;
        long cellsLong = (long) gridWidth * gridHeight;
        if (cellsLong > Integer.MAX_VALUE) throw new IllegalArgumentException("Flow grid is too large");
        int cells = (int) cellsLong;
        requireLength(forwardX, cells, "forward X");
        requireLength(forwardY, cells, "forward Y");
        requireLength(forwardReliability, cells, "forward reliability");
        requireLength(backwardX, cells, "backward X");
        requireLength(backwardY, cells, "backward Y");
        requireLength(backwardReliability, cells, "backward reliability");
        validateFrame(frameA);
        validateFrame(frameB);
        validateFlow(forwardX, forwardY, forwardReliability);
        validateFlow(backwardX, backwardY, backwardReliability);

        float[] output = new float[channels];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float fx = sampleGrid(forwardX, gridWidth, gridHeight, tileSize, x, y);
                float fy = sampleGrid(forwardY, gridWidth, gridHeight, tileSize, x, y);
                float fr = sampleGrid(forwardReliability, gridWidth, gridHeight, tileSize, x, y);
                float bx = sampleGrid(backwardX, gridWidth, gridHeight, tileSize, x, y);
                float by = sampleGrid(backwardY, gridWidth, gridHeight, tileSize, x, y);
                float br = sampleGrid(backwardReliability, gridWidth, gridHeight, tileSize, x, y);

                float ax = x - phase * fx;
                float ay = y - phase * fy;
                float sourceBx = x - (1.0f - phase) * bx;
                float sourceBy = y - (1.0f - phase) * by;
                boolean validA = inside(ax, ay, width, height) && fr > 0.0f;
                boolean validB = inside(sourceBx, sourceBy, width, height) && br > 0.0f;
                int out = (y * width + x) * 3;

                if (validA && validB) {
                    float weightA = fr;
                    float weightB = br;
                    float total = weightA + weightB;
                    for (int c = 0; c < 3; c++) {
                        float a = sampleBilinear(frameA, width, height, ax, ay, c);
                        float b = sampleBilinear(frameB, width, height, sourceBx, sourceBy, c);
                        output[out + c] = (a * weightA + b * weightB) / total;
                    }
                } else if (validA) {
                    for (int c = 0; c < 3; c++) {
                        output[out + c] = sampleBilinear(frameA, width, height, ax, ay, c);
                    }
                } else if (validB) {
                    for (int c = 0; c < 3; c++) {
                        output[out + c] = sampleBilinear(frameB, width, height, sourceBx, sourceBy, c);
                    }
                } else {
                    float[] fallback = phase < 0.5f ? frameA : frameB;
                    for (int c = 0; c < 3; c++) output[out + c] = fallback[out + c];
                }
            }
        }
        return output;
    }

    private static float sampleGrid(float[] values, int gridWidth, int gridHeight,
            int tileSize, float x, float y) {
        float gx = clamp((x - 0.5f * tileSize) / tileSize, 0.0f, gridWidth - 1.0f);
        float gy = clamp((y - 0.5f * tileSize) / tileSize, 0.0f, gridHeight - 1.0f);
        int x0 = (int) Math.floor(gx), y0 = (int) Math.floor(gy);
        int x1 = Math.min(x0 + 1, gridWidth - 1), y1 = Math.min(y0 + 1, gridHeight - 1);
        float tx = gx - x0, ty = gy - y0;
        float top = mix(values[y0 * gridWidth + x0], values[y0 * gridWidth + x1], tx);
        float bottom = mix(values[y1 * gridWidth + x0], values[y1 * gridWidth + x1], tx);
        return mix(top, bottom, ty);
    }

    private static float sampleBilinear(float[] image, int width, int height,
            float x, float y, int channel) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        int x1 = Math.min(x0 + 1, width - 1), y1 = Math.min(y0 + 1, height - 1);
        float tx = x - x0, ty = y - y0;
        float top = mix(image[(y0 * width + x0) * 3 + channel],
                image[(y0 * width + x1) * 3 + channel], tx);
        float bottom = mix(image[(y1 * width + x0) * 3 + channel],
                image[(y1 * width + x1) * 3 + channel], tx);
        return mix(top, bottom, ty);
    }

    private static boolean inside(float x, float y, int width, int height) {
        return x >= 0.0f && y >= 0.0f && x <= width - 1.0f && y <= height - 1.0f;
    }

    private static void validateFlow(float[] x, float[] y, float[] reliability) {
        for (int i = 0; i < x.length; i++) {
            if (!Float.isFinite(x[i]) || !Float.isFinite(y[i])
                    || Math.abs(x[i]) > MAX_VECTOR || Math.abs(y[i]) > MAX_VECTOR
                    || !Float.isFinite(reliability[i])
                    || reliability[i] < 0.0f || reliability[i] > 1.0f) {
                throw new IllegalArgumentException("Flow vectors or reliability are out of range");
            }
        }
    }

    private static void validateFrame(float[] frame) {
        for (float value : frame) {
            if (!Float.isFinite(value) || value < 0.0f || value > 1.0f) {
                throw new IllegalArgumentException("Frame samples must be finite normalized RGB");
            }
        }
    }

    private static void requireLength(float[] values, int expected, String name) {
        if (values == null || values.length != expected) {
            throw new IllegalArgumentException(name + " buffer has an invalid size");
        }
    }

    private static float mix(float a, float b, float t) { return a + (b - a) * t; }
    private static float clamp(float value, float low, float high) {
        return Math.max(low, Math.min(high, value));
    }
}
