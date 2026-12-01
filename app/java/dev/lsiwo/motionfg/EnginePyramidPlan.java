package dev.lsiwo.motionfg;

/**
 * Bounded allocation plan for the experimental 1.4.0 luminance pyramid.
 * Each entry is one successively downsampled R8 level; the source image is
 * owned by the capture pipeline and is not included in this allocation plan.
 */
final class EnginePyramidPlan {
    static final int MAX_LEVELS = 6;
    static final int BYTES_PER_PIXEL = 1;

    static final class Level {
        final int width;
        final int height;
        final long pixels;
        final long bytes;

        Level(int width, int height) {
            this.width = width;
            this.height = height;
            this.pixels = (long) width * height;
            this.bytes = pixels * BYTES_PER_PIXEL;
        }
    }

    final int sourceWidth;
    final int sourceHeight;
    final Level[] levels;
    final long totalPixels;
    final long totalBytes;

    private EnginePyramidPlan(int sourceWidth, int sourceHeight, Level[] levels,
            long totalPixels, long totalBytes) {
        this.sourceWidth = sourceWidth;
        this.sourceHeight = sourceHeight;
        this.levels = levels;
        this.totalPixels = totalPixels;
        this.totalBytes = totalBytes;
    }

    static EnginePyramidPlan create(int sourceWidth, int sourceHeight,
            int requestedLevels, int maxTextureSize, long maxPixels, long maxBytes) {
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            throw new IllegalArgumentException("Source dimensions must be positive");
        }
        if (requestedLevels < 1 || requestedLevels > MAX_LEVELS) {
            throw new IllegalArgumentException("Requested pyramid levels must be in [1, "
                    + MAX_LEVELS + "]");
        }
        if (maxTextureSize <= 0 || maxPixels < 0L || maxBytes < 0L) {
            throw new IllegalArgumentException("Texture and memory budgets must be non-negative");
        }
        if (sourceWidth > maxTextureSize || sourceHeight > maxTextureSize) {
            throw new IllegalArgumentException("Source exceeds the GPU texture-size limit");
        }

        Level[] selected = new Level[requestedLevels];
        int count = 0;
        int width = sourceWidth;
        int height = sourceHeight;
        long pixels = 0L;
        long bytes = 0L;
        while (count < requestedLevels && (width > 1 || height > 1)) {
            width = width / 2 + width % 2;
            height = height / 2 + height % 2;
            long nextPixels = (long) width * height;
            long nextBytes = nextPixels * BYTES_PER_PIXEL;
            if (nextPixels > maxPixels - pixels || nextBytes > maxBytes - bytes) {
                break;
            }
            selected[count++] = new Level(width, height);
            pixels += nextPixels;
            bytes += nextBytes;
        }
        Level[] levels = new Level[count];
        System.arraycopy(selected, 0, levels, 0, count);
        return new EnginePyramidPlan(sourceWidth, sourceHeight, levels, pixels, bytes);
    }

    int levelCount() {
        return levels.length;
    }

    Level level(int index) {
        return levels[index];
    }
}
