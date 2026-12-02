package dev.lsiwo.motionfg;

/**
 * Conservative pre-allocation memory plan for the isolated 1.4.0 GPU pipeline.
 *
 * The plan accounts for both full-resolution R8 luma sources, both R8 pyramids,
 * two RGBA16F flow fields plus both RGBA8 consistency maps, and one RGBA16F
 * reconstruction output. RGBA16F is budgeted even when a particular driver may
 * later fall back to RGBA8. Existing captured color frames are owned by GlVideo
 * and are deliberately not double-counted here.
 *
 * Candidate configurations preserve as many pyramid levels as possible, then
 * increase tile size to reduce flow-grid work. If the lowest-quality bounded
 * candidate still exceeds the caller's hard memory budget, planning fails before
 * any GL object is allocated.
 */
final class EngineGpuFrameMemoryPlan {
    static final int OUTPUT_BYTES_PER_PIXEL = 8;
    static final int SOURCE_LUMA_COUNT = 2;
    static final int PYRAMID_COUNT = 2;

    final EnginePyramidPlan pyramidPlan;
    final EngineFlowPlan flowPlan;
    final EngineConsistencyPlan consistencyPlan;
    final int tileSize;
    final int preferredTileSize;
    final int requestedPyramidLevels;
    final long sourcePixels;
    final long sourceLumaBytes;
    final long pyramidBytes;
    final long flowAndConsistencyBytes;
    final long reconstructionBytes;
    final long totalBytes;
    final long budgetBytes;

    private EngineGpuFrameMemoryPlan(EnginePyramidPlan pyramidPlan,
            EngineFlowPlan flowPlan, EngineConsistencyPlan consistencyPlan,
            int requestedPyramidLevels, int preferredTileSize,
            long sourcePixels, long sourceLumaBytes,
            long pyramidBytes, long reconstructionBytes, long totalBytes,
            long budgetBytes) {
        this.pyramidPlan = pyramidPlan;
        this.flowPlan = flowPlan;
        this.consistencyPlan = consistencyPlan;
        this.tileSize = flowPlan.tileSize;
        this.preferredTileSize = preferredTileSize;
        this.requestedPyramidLevels = requestedPyramidLevels;
        this.sourcePixels = sourcePixels;
        this.sourceLumaBytes = sourceLumaBytes;
        this.pyramidBytes = pyramidBytes;
        this.flowAndConsistencyBytes = consistencyPlan.totalBytes;
        this.reconstructionBytes = reconstructionBytes;
        this.totalBytes = totalBytes;
        this.budgetBytes = budgetBytes;
    }

    static EngineGpuFrameMemoryPlan create(int width, int height,
            int requestedPyramidLevels, int preferredTileSize,
            int maxTextureSize, long maxSourcePixels, long maxGpuBytes) {
        if (width <= 0 || height <= 0 || maxTextureSize <= 0
                || width > maxTextureSize || height > maxTextureSize) {
            throw new IllegalArgumentException("Capture dimensions exceed the GLES texture limit");
        }
        if (requestedPyramidLevels < 1 || requestedPyramidLevels > EnginePyramidPlan.MAX_LEVELS) {
            throw new IllegalArgumentException("Requested pyramid levels are outside the supported range");
        }
        if (preferredTileSize < EngineFlowPlan.MIN_TILE_SIZE
                || preferredTileSize > EngineFlowPlan.MAX_TILE_SIZE
                || (preferredTileSize & (preferredTileSize - 1)) != 0) {
            throw new IllegalArgumentException("Preferred tile size must be a power of two in [8, 64]");
        }
        if (maxSourcePixels <= 0L || maxGpuBytes <= 0L) {
            throw new IllegalArgumentException("Pixel and GPU memory budgets must be positive");
        }

        long pixels = checkedMultiply(width, height, "Source pixel count overflows");
        if (pixels > maxSourcePixels) {
            throw new IllegalArgumentException("Full-resolution luma sources exceed the pixel budget");
        }
        long lumaBytes = checkedMultiply(pixels, SOURCE_LUMA_COUNT,
                "Source luma memory size overflows");
        long reconstructionBytes = checkedMultiply(pixels, OUTPUT_BYTES_PER_PIXEL,
                "Reconstruction output memory size overflows");
        long fixedBytes = checkedAdd(lumaBytes, reconstructionBytes,
                "Fixed GPU memory estimate overflows");
        if (fixedBytes >= maxGpuBytes) {
            throw new IllegalArgumentException("Luma sources and reconstruction output exceed the GPU memory budget");
        }

        // Try the requested pyramid depth first. For each depth, progressively
        // coarsen the motion grid only when that is required by the hard budget.
        for (int levels = requestedPyramidLevels; levels >= 1; levels--) {
            EnginePyramidPlan pyramid;
            try {
                pyramid = EnginePyramidPlan.create(width, height, levels,
                        maxTextureSize, pixels, maxGpuBytes);
            } catch (IllegalArgumentException invalidPyramid) {
                continue;
            }
            if (pyramid.levelCount() == 0) continue;
            long bothPyramids = checkedMultiply(pyramid.totalBytes, PYRAMID_COUNT,
                    "Bidirectional pyramid memory estimate overflows");
            long baseBytes = checkedAdd(fixedBytes, bothPyramids,
                    "Base GPU memory estimate overflows");
            if (baseBytes >= maxGpuBytes) continue;
            long consistencyBudget = maxGpuBytes - baseBytes;
            long maxFlowCells = Math.max(1L,
                    consistencyBudget / EngineFlowPlan.BYTES_PER_CELL);

            for (int tile = preferredTileSize; tile <= EngineFlowPlan.MAX_TILE_SIZE; tile *= 2) {
                try {
                    EngineFlowPlan flow = EngineFlowPlan.create(pyramid, tile,
                            maxTextureSize, maxFlowCells, consistencyBudget);
                    EngineConsistencyPlan consistency = EngineConsistencyPlan.create(
                            flow, consistencyBudget);
                    long total = checkedAdd(baseBytes, consistency.totalBytes,
                            "Complete GPU memory estimate overflows");
                    if (total <= maxGpuBytes) {
                        return new EngineGpuFrameMemoryPlan(pyramid, flow, consistency,
                                requestedPyramidLevels, preferredTileSize,
                                pixels, lumaBytes, bothPyramids,
                                reconstructionBytes, total, maxGpuBytes);
                    }
                } catch (IllegalArgumentException candidateDoesNotFit) {
                    // Try a coarser tile or fewer pyramid levels; no GL allocation has occurred.
                }
            }
        }
        throw new IllegalArgumentException(
                "Even the minimum one-level, 64-pixel-tile pipeline exceeds the GPU memory budget");
    }

    boolean degraded() {
        return pyramidPlan.levelCount() < requestedPyramidLevels
                || tileSize > preferredTileSize;
    }

    long remainingBytes() {
        return budgetBytes - totalBytes;
    }

    private static long checkedMultiply(long a, long b, String message) {
        if (a < 0L || b < 0L || (a != 0L && b > Long.MAX_VALUE / a)) {
            throw new IllegalArgumentException(message);
        }
        return a * b;
    }

    private static long checkedAdd(long a, long b, String message) {
        if (a < 0L || b < 0L || a > Long.MAX_VALUE - b) {
            throw new IllegalArgumentException(message);
        }
        return a + b;
    }
}
