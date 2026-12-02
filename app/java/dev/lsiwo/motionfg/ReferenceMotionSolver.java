package dev.lsiwo.motionfg;

/**
 * Deterministic CPU reference implementation of the 1.4.0 coarse-to-fine
 * block-motion stage. This is a correctness baseline, not the production
 * real-time backend. Displacement points from the previous frame to the
 * matching location in the current frame and is expressed in base-image pixels.
 */
final class ReferenceMotionSolver {
    private static final int MAX_PYRAMID_LEVELS = 4;
    private static final int MAX_DIMENSION = 8192;
    private static final long MAX_PIXELS = 16_777_216L;
    private static final int MAX_DISPLACEMENT = 64;
    private static final float INVALID_COST = Float.POSITIVE_INFINITY;

    static final class FlowField {
        final int columns;
        final int rows;
        final int tileSize;
        private final float[] dx;
        private final float[] dy;
        private final float[] confidence;
        private final float[] bestCost;
        private final float[] secondBestCost;
        final float meanConfidence;
        final float meanBestCost;
        final int validTiles;

        FlowField(int columns, int rows, int tileSize, float[] dx, float[] dy,
                float[] confidence, float[] bestCost, float[] secondBestCost,
                float meanConfidence, float meanBestCost, int validTiles) {
            this.columns = columns;
            this.rows = rows;
            this.tileSize = tileSize;
            this.dx = dx;
            this.dy = dy;
            this.confidence = confidence;
            this.bestCost = bestCost;
            this.secondBestCost = secondBestCost;
            this.meanConfidence = meanConfidence;
            this.meanBestCost = meanBestCost;
            this.validTiles = validTiles;
        }

        int size() { return dx.length; }
        float dxAt(int column, int row) { return dx[index(column, row)]; }
        float dyAt(int column, int row) { return dy[index(column, row)]; }
        float confidenceAt(int column, int row) { return confidence[index(column, row)]; }
        float bestCostAt(int column, int row) { return bestCost[index(column, row)]; }
        float secondBestCostAt(int column, int row) { return secondBestCost[index(column, row)]; }

        private int index(int column, int row) {
            if (column < 0 || column >= columns || row < 0 || row >= rows) {
                throw new IndexOutOfBoundsException("tile outside flow field");
            }
            return row * columns + column;
        }
    }

    private static final class Level {
        final int width;
        final int height;
        final byte[] pixels;

        Level(int width, int height, byte[] pixels) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
        }
    }

    private static final class Match {
        int dx;
        int dy;
        float subpixelX;
        float subpixelY;
        float best = INVALID_COST;
        float second = INVALID_COST;
        boolean valid;
    }

    private ReferenceMotionSolver() { }

    /**
     * Solve a bounded integer-pixel motion field between two grayscale frames.
     * Input pixels are unsigned 8-bit luma; stride may exceed width.
     */
    static FlowField solve(byte[] previous, byte[] current, int width, int height,
            int stride, int tileSize, int patchRadius, int maxDisplacement) {
        validate(previous, current, width, height, stride, tileSize,
                patchRadius, maxDisplacement);

        Level[] pyramidA = buildPyramid(previous, width, height, stride);
        Level[] pyramidB = buildPyramid(current, width, height, stride);
        int columns = (width + tileSize - 1) / tileSize;
        int rows = (height + tileSize - 1) / tileSize;
        int count = columns * rows;
        float[] outputDx = new float[count];
        float[] outputDy = new float[count];
        float[] confidence = new float[count];
        float[] bestCosts = new float[count];
        float[] secondCosts = new float[count];
        double confidenceSum = 0.0;
        double bestCostSum = 0.0;
        int validTiles = 0;

        int levels = pyramidA.length;
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                int outputIndex = row * columns + column;
                int sourceX = Math.min(width - 1, column * tileSize + tileSize / 2);
                int sourceY = Math.min(height - 1, row * tileSize + tileSize / 2);
                int flowX = 0;
                int flowY = 0;
                Match finalMatch = null;

                for (int levelIndex = levels - 1; levelIndex >= 0; levelIndex--) {
                    Level a = pyramidA[levelIndex];
                    Level b = pyramidB[levelIndex];
                    int scale = 1 << levelIndex;
                    int x = Math.min(a.width - 1, sourceX / scale);
                    int y = Math.min(a.height - 1, sourceY / scale);
                    int radius = Math.max(1, (patchRadius + scale - 1) / scale);
                    int bound = (maxDisplacement + scale - 1) / scale;
                    int predictedX = levelIndex == levels - 1 ? 0 : flowX * 2;
                    int predictedY = levelIndex == levels - 1 ? 0 : flowY * 2;
                    int search = levelIndex == levels - 1 ? bound : 2;
                    Match match = search(a, b, x, y, radius, predictedX,
                            predictedY, search, bound);
                    if (levelIndex == 0 && match.valid) {
                        refineSubpixel(a, b, x, y, radius, bound, match);
                    }
                    if (!match.valid) {
                        finalMatch = null;
                        break;
                    }
                    flowX = match.dx;
                    flowY = match.dy;
                    finalMatch = match;
                }

                if (finalMatch == null) {
                    bestCosts[outputIndex] = 1f;
                    secondCosts[outputIndex] = 1f;
                    continue;
                }

                float texture = textureFactor(pyramidA[0], sourceX, sourceY, patchRadius);
                float separation = finalMatch.second >= INVALID_COST
                        ? 0f
                        : clamp01((finalMatch.second - finalMatch.best)
                                / Math.max(finalMatch.second, 0.015f));
                float tileConfidence = clamp01(texture * separation);

                outputDx[outputIndex] = flowX + finalMatch.subpixelX;
                outputDy[outputIndex] = flowY + finalMatch.subpixelY;
                confidence[outputIndex] = tileConfidence;
                bestCosts[outputIndex] = finalMatch.best;
                secondCosts[outputIndex] = finalMatch.second >= INVALID_COST
                        ? 1f : finalMatch.second;
                confidenceSum += tileConfidence;
                bestCostSum += finalMatch.best;
                validTiles++;
            }
        }

        float meanConfidence = validTiles == 0 ? 0f : (float) (confidenceSum / validTiles);
        float meanBestCost = validTiles == 0 ? 1f : (float) (bestCostSum / validTiles);
        return new FlowField(columns, rows, tileSize, outputDx, outputDy,
                confidence, bestCosts, secondCosts, meanConfidence,
                meanBestCost, validTiles);
    }

    private static Match search(Level previous, Level current, int x, int y,
            int patchRadius, int predictedX, int predictedY, int searchRadius,
            int displacementBound) {
        Match result = new Match();
        int minX = Math.max(-displacementBound, predictedX - searchRadius);
        int maxX = Math.min(displacementBound, predictedX + searchRadius);
        int minY = Math.max(-displacementBound, predictedY - searchRadius);
        int maxY = Math.min(displacementBound, predictedY + searchRadius);

        for (int dy = minY; dy <= maxY; dy++) {
            for (int dx = minX; dx <= maxX; dx++) {
                float cost = patchCost(previous, current, x, y, dx, dy, patchRadius);
                if (cost < result.best) {
                    result.second = result.best;
                    result.best = cost;
                    result.dx = dx;
                    result.dy = dy;
                    result.valid = true;
                } else if (cost < result.second) {
                    result.second = cost;
                }
            }
        }
        return result;
    }

    private static void refineSubpixel(Level previous, Level current, int x, int y,
            int radius, int displacementBound, Match match) {
        if (match.dx <= -displacementBound || match.dx >= displacementBound
                || match.dy <= -displacementBound || match.dy >= displacementBound) {
            return;
        }
        float left = patchCost(previous, current, x, y, match.dx - 1, match.dy, radius);
        float right = patchCost(previous, current, x, y, match.dx + 1, match.dy, radius);
        float up = patchCost(previous, current, x, y, match.dx, match.dy - 1, radius);
        float down = patchCost(previous, current, x, y, match.dx, match.dy + 1, radius);
        match.subpixelX = parabolaOffset(left, match.best, right);
        match.subpixelY = parabolaOffset(up, match.best, down);
    }

    private static float parabolaOffset(float left, float center, float right) {
        if (!Float.isFinite(left) || !Float.isFinite(center) || !Float.isFinite(right)
                || left < center || right < center) return 0f;
        float curvature = left + right - 2f * center;
        if (curvature < 0.002f) return 0f;
        float offset = 0.5f * (left - right) / curvature;
        return Math.max(-0.5f, Math.min(0.5f, offset));
    }

    private static float patchCost(Level previous, Level current, int centerX,
            int centerY, int dx, int dy, int radius) {
        long difference = 0L;
        int samples = 0;
        int minY = Math.max(-radius, -centerY);
        int maxY = Math.min(radius, previous.height - 1 - centerY);
        int minX = Math.max(-radius, -centerX);
        int maxX = Math.min(radius, previous.width - 1 - centerX);
        for (int oy = minY; oy <= maxY; oy++) {
            int sourceRow = (centerY + oy) * previous.width;
            int targetY = centerY + dy + oy;
            if (targetY < 0 || targetY >= current.height) return INVALID_COST;
            int targetRow = targetY * current.width;
            for (int ox = minX; ox <= maxX; ox++) {
                int targetX = centerX + dx + ox;
                if (targetX < 0 || targetX >= current.width) return INVALID_COST;
                int a = previous.pixels[sourceRow + centerX + ox] & 0xff;
                int b = current.pixels[targetRow + targetX] & 0xff;
                difference += Math.abs(a - b);
                samples++;
            }
        }
        if (samples < 4) return INVALID_COST;
        return (float) difference / (samples * 255f);
    }

    private static float textureFactor(Level frame, int centerX, int centerY, int radius) {
        long sum = 0L;
        long sumSquares = 0L;
        int samples = 0;
        for (int oy = -radius; oy <= radius; oy++) {
            int y = centerY + oy;
            if (y < 0 || y >= frame.height) continue;
            for (int ox = -radius; ox <= radius; ox++) {
                int x = centerX + ox;
                if (x < 0 || x >= frame.width) continue;
                int value = frame.pixels[y * frame.width + x] & 0xff;
                sum += value;
                sumSquares += (long) value * value;
                samples++;
            }
        }
        if (samples < 2) return 0f;
        double mean = (double) sum / samples;
        double variance = Math.max(0.0, (double) sumSquares / samples - mean * mean);
        return clamp01((float) (variance / 900.0));
    }

    private static Level[] buildPyramid(byte[] input, int width, int height, int stride) {
        Level[] levels = new Level[MAX_PYRAMID_LEVELS];
        int count = 1;
        levels[0] = new Level(width, height, compact(input, width, height, stride));
        while (count < MAX_PYRAMID_LEVELS) {
            Level source = levels[count - 1];
            if (Math.min(source.width, source.height) < 32) break;
            int nextWidth = (source.width + 1) / 2;
            int nextHeight = (source.height + 1) / 2;
            byte[] downsampled = new byte[nextWidth * nextHeight];
            for (int y = 0; y < nextHeight; y++) {
                int y0 = y * 2;
                int y1 = Math.min(source.height - 1, y0 + 1);
                for (int x = 0; x < nextWidth; x++) {
                    int x0 = x * 2;
                    int x1 = Math.min(source.width - 1, x0 + 1);
                    int sum = (source.pixels[y0 * source.width + x0] & 0xff)
                            + (source.pixels[y0 * source.width + x1] & 0xff)
                            + (source.pixels[y1 * source.width + x0] & 0xff)
                            + (source.pixels[y1 * source.width + x1] & 0xff);
                    downsampled[y * nextWidth + x] = (byte) ((sum + 2) / 4);
                }
            }
            levels[count++] = new Level(nextWidth, nextHeight, downsampled);
        }
        Level[] result = new Level[count];
        System.arraycopy(levels, 0, result, 0, count);
        return result;
    }

    private static byte[] compact(byte[] source, int width, int height, int stride) {
        if (stride == width) return source;
        byte[] result = new byte[width * height];
        for (int y = 0; y < height; y++) {
            System.arraycopy(source, y * stride, result, y * width, width);
        }
        return result;
    }

    private static void validate(byte[] previous, byte[] current, int width,
            int height, int stride, int tileSize, int patchRadius,
            int maxDisplacement) {
        if (previous == null || current == null) throw new IllegalArgumentException("frames must not be null");
        if (width < 8 || height < 8 || width > MAX_DIMENSION || height > MAX_DIMENSION
                || (long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException("unsupported frame dimensions");
        }
        if (stride < width || (long) (height - 1) * stride + width > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("invalid frame stride");
        }
        int required = (int) ((long) (height - 1) * stride + width);
        if (previous.length < required || current.length < required) {
            throw new IllegalArgumentException("frame buffer is smaller than its dimensions and stride");
        }
        if (tileSize < 4 || tileSize > 64) throw new IllegalArgumentException("tileSize must be in [4, 64]");
        if (patchRadius < 1 || patchRadius > 8) throw new IllegalArgumentException("patchRadius must be in [1, 8]");
        if (maxDisplacement < 0 || maxDisplacement > MAX_DISPLACEMENT) {
            throw new IllegalArgumentException("maxDisplacement must be in [0, 64]");
        }
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
