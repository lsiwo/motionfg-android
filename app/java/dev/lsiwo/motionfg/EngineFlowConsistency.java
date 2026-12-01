package dev.lsiwo.motionfg;

/**
 * Deterministic CPU reference for forward/backward motion consistency.
 *
 * Flow vectors are stored per tile at tile-centre locations. Forward vectors
 * map previous-frame coordinates to current-frame coordinates; backward
 * vectors map current-frame coordinates back to previous-frame coordinates.
 * This class is a correctness oracle for the later GLES confidence/occlusion
 * pass, not the production high-throughput implementation.
 */
final class EngineFlowConsistency {
    static final int MIN_TILE_SIZE = 8;
    static final int MAX_TILE_SIZE = 64;
    static final float DEFAULT_ALPHA = 0.5f;
    static final float DEFAULT_BETA = 0.01f;
    static final float DEFAULT_MIN_CONFIDENCE = 0.15f;
    static final float MAX_VECTOR_COMPONENT = 64.0f;

    static final class Result {
        final int gridWidth;
        final int gridHeight;
        final float[] residual;
        final float[] reliability;
        final boolean[] rejected;

        Result(int gridWidth, int gridHeight, float[] residual,
                float[] reliability, boolean[] rejected) {
            this.gridWidth = gridWidth;
            this.gridHeight = gridHeight;
            this.residual = residual;
            this.reliability = reliability;
            this.rejected = rejected;
        }

        int tileCount() { return residual.length; }
    }

    private EngineFlowConsistency() {}

    static Result evaluate(int imageWidth, int imageHeight, int tileSize,
            float[] forwardX, float[] forwardY, float[] forwardConfidence,
            float[] backwardX, float[] backwardY, float[] backwardConfidence) {
        return evaluate(imageWidth, imageHeight, tileSize,
                forwardX, forwardY, forwardConfidence,
                backwardX, backwardY, backwardConfidence,
                DEFAULT_ALPHA, DEFAULT_BETA, DEFAULT_MIN_CONFIDENCE);
    }

    static Result evaluate(int imageWidth, int imageHeight, int tileSize,
            float[] forwardX, float[] forwardY, float[] forwardConfidence,
            float[] backwardX, float[] backwardY, float[] backwardConfidence,
            float alpha, float beta, float minimumConfidence) {
        if (imageWidth <= 0 || imageHeight <= 0) {
            throw new IllegalArgumentException("Image dimensions must be positive");
        }
        if (tileSize < MIN_TILE_SIZE || tileSize > MAX_TILE_SIZE
                || (tileSize & (tileSize - 1)) != 0) {
            throw new IllegalArgumentException("Tile size must be a power of two in [8, 64]");
        }
        if (!Float.isFinite(alpha) || alpha <= 0.0f
                || alpha > 64.0f
                || !Float.isFinite(beta) || beta < 0.0f || beta > 1.0f
                || !Float.isFinite(minimumConfidence)
                || minimumConfidence < 0.0f || minimumConfidence > 1.0f) {
            throw new IllegalArgumentException("Consistency thresholds are invalid");
        }

        int gridWidth = ceilDiv(imageWidth, tileSize);
        int gridHeight = ceilDiv(imageHeight, tileSize);
        long countLong = (long) gridWidth * gridHeight;
        if (countLong <= 0L || countLong > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Flow grid is too large");
        }
        int count = (int) countLong;
        validateField(forwardX, count, "forwardX");
        validateField(forwardY, count, "forwardY");
        validateConfidence(forwardConfidence, count, "forwardConfidence");
        validateField(backwardX, count, "backwardX");
        validateField(backwardY, count, "backwardY");
        validateConfidence(backwardConfidence, count, "backwardConfidence");

        float[] residual = new float[count];
        float[] reliability = new float[count];
        boolean[] rejected = new boolean[count];

        for (int tileY = 0; tileY < gridHeight; tileY++) {
            for (int tileX = 0; tileX < gridWidth; tileX++) {
                int index = tileY * gridWidth + tileX;
                float centerX = Math.min(tileX * (float) tileSize + tileSize * 0.5f,
                        imageWidth - 1.0f);
                float centerY = Math.min(tileY * (float) tileSize + tileSize * 0.5f,
                        imageHeight - 1.0f);
                float dx = forwardX[index];
                float dy = forwardY[index];
                float destinationX = centerX + dx;
                float destinationY = centerY + dy;

                if (destinationX < 0.0f || destinationY < 0.0f
                        || destinationX > imageWidth - 1.0f
                        || destinationY > imageHeight - 1.0f) {
                    residual[index] = Float.POSITIVE_INFINITY;
                    reliability[index] = 0.0f;
                    rejected[index] = true;
                    continue;
                }

                // Convert the projected image coordinate into the backward
                // flow grid's tile-centre coordinate system, then bilinearly sample.
                float sampleX = (destinationX - tileSize * 0.5f) / tileSize;
                float sampleY = (destinationY - tileSize * 0.5f) / tileSize;
                float reverseX = sample(backwardX, sampleX, sampleY, gridWidth, gridHeight);
                float reverseY = sample(backwardY, sampleX, sampleY, gridWidth, gridHeight);
                float reverseConfidence = sample(backwardConfidence,
                        sampleX, sampleY, gridWidth, gridHeight);

                float errorX = dx + reverseX;
                float errorY = dy + reverseY;
                float error = (float) Math.hypot(errorX, errorY);
                float motionMagnitude = (float) Math.hypot(dx, dy)
                        + (float) Math.hypot(reverseX, reverseY);
                float threshold = alpha + beta * motionMagnitude;
                float confidence = Math.min(forwardConfidence[index], reverseConfidence);
                float consistency = clamp01(1.0f - error / threshold);
                boolean invalid = confidence < minimumConfidence || error > threshold;

                residual[index] = error;
                rejected[index] = invalid;
                reliability[index] = invalid ? 0.0f : confidence * consistency;
            }
        }
        return new Result(gridWidth, gridHeight, residual, reliability, rejected);
    }

    private static float sample(float[] values, float x, float y,
            int width, int height) {
        float clampedX = clamp(x, 0.0f, width - 1.0f);
        float clampedY = clamp(y, 0.0f, height - 1.0f);
        int x0 = (int) Math.floor(clampedX);
        int y0 = (int) Math.floor(clampedY);
        int x1 = Math.min(x0 + 1, width - 1);
        int y1 = Math.min(y0 + 1, height - 1);
        float fx = clampedX - x0;
        float fy = clampedY - y0;
        float top = mix(values[y0 * width + x0], values[y0 * width + x1], fx);
        float bottom = mix(values[y1 * width + x0], values[y1 * width + x1], fx);
        return mix(top, bottom, fy);
    }

    private static void validateField(float[] values, int count, String name) {
        if (values == null || values.length != count) {
            throw new IllegalArgumentException(name + " must match the flow grid");
        }
        for (float value : values) {
            if (!Float.isFinite(value) || Math.abs(value) > MAX_VECTOR_COMPONENT) {
                throw new IllegalArgumentException(name + " contains a non-finite or out-of-range value");
            }
        }
    }

    private static void validateConfidence(float[] values, int count, String name) {
        validateField(values, count, name);
        for (float value : values) {
            if (value < 0.0f || value > 1.0f) {
                throw new IllegalArgumentException(name + " must be in [0, 1]");
            }
        }
    }

    private static int ceilDiv(int value, int divisor) {
        return value / divisor + (value % divisor == 0 ? 0 : 1);
    }

    private static float mix(float a, float b, float amount) {
        return a + (b - a) * amount;
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static float clamp01(float value) {
        return clamp(value, 0.0f, 1.0f);
    }
}
