package dev.lsiwo.motionfg;

/** Bounded allocation plan for RGBA16F flow grids at every luma-pyramid level. */
final class EngineFlowPlan {
    static final int MIN_TILE_SIZE = 8;
    static final int MAX_TILE_SIZE = 64;
    static final int BYTES_PER_CELL = 8;
    static final int MAX_LEVELS = EnginePyramidPlan.MAX_LEVELS + 1;

    static final class Level {
        final int imageWidth, imageHeight, gridWidth, gridHeight, levelScale;
        final long cells, bytes;

        Level(int imageWidth, int imageHeight, int gridWidth, int gridHeight, int levelScale) {
            this.imageWidth = imageWidth;
            this.imageHeight = imageHeight;
            this.gridWidth = gridWidth;
            this.gridHeight = gridHeight;
            this.levelScale = levelScale;
            cells = (long) gridWidth * gridHeight;
            bytes = cells * BYTES_PER_CELL;
        }
    }

    final int tileSize;
    final Level[] levels;
    final long totalCells, totalBytes;

    private EngineFlowPlan(int tileSize, Level[] levels, long totalCells, long totalBytes) {
        this.tileSize = tileSize;
        this.levels = levels;
        this.totalCells = totalCells;
        this.totalBytes = totalBytes;
    }

    static EngineFlowPlan create(EnginePyramidPlan pyramid, int tileSize,
            int maxTextureSize, long maxCells, long maxBytes) {
        if (pyramid == null) throw new IllegalArgumentException("Pyramid plan is required");
        if (tileSize < MIN_TILE_SIZE || tileSize > MAX_TILE_SIZE
                || (tileSize & (tileSize - 1)) != 0) {
            throw new IllegalArgumentException("Tile size must be a power of two in [8, 64]");
        }
        if (maxTextureSize <= 0 || maxCells <= 0L || maxBytes <= 0L) {
            throw new IllegalArgumentException("Flow texture and memory budgets must be positive");
        }

        int count = pyramid.levelCount() + 1;
        if (count > MAX_LEVELS) throw new IllegalArgumentException("Too many flow levels");
        Level[] levels = new Level[count];
        long totalCells = 0L;
        long totalBytes = 0L;
        for (int index = 0; index < count; index++) {
            int width = index == 0 ? pyramid.sourceWidth : pyramid.level(index - 1).width;
            int height = index == 0 ? pyramid.sourceHeight : pyramid.level(index - 1).height;
            int gridWidth = ceilDiv(width, tileSize);
            int gridHeight = ceilDiv(height, tileSize);
            if (gridWidth > maxTextureSize || gridHeight > maxTextureSize) {
                throw new IllegalArgumentException("Flow grid exceeds the GPU texture-size limit");
            }
            long cells = (long) gridWidth * gridHeight;
            long bytes = cells * BYTES_PER_CELL;
            if (cells > maxCells - totalCells || bytes > maxBytes - totalBytes) {
                throw new IllegalArgumentException("Flow field exceeds its configured memory budget");
            }
            levels[index] = new Level(width, height, gridWidth, gridHeight, 1 << index);
            totalCells += cells;
            totalBytes += bytes;
        }
        return new EngineFlowPlan(tileSize, levels, totalCells, totalBytes);
    }

    int levelCount() { return levels.length; }

    Level level(int index) {
        if (index < 0 || index >= levels.length) {
            throw new IndexOutOfBoundsException("Flow level out of range: " + index);
        }
        return levels[index];
    }

    private static int ceilDiv(int value, int divisor) {
        return value / divisor + (value % divisor == 0 ? 0 : 1);
    }
}
