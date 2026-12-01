package dev.lsiwo.motionfg;

/**
 * Builds both luma pyramids and both directions of a flow pair as one measured stage.
 * The timer encloses A->B and B->A together; measuring only one direction would
 * under-estimate the full motion stage. All level arrays are allocated once here.
 * GPU resources remain owned by the caller and must share this GL thread/context.
 * Poll timer-query completions once per source pair before calling build().
 */
final class EngineGpuBidirectionalFlow {
    private final EnginePyramidPlan pyramidPlan;
    private final EngineFlowPlan flowPlan;
    private final EngineGpuPyramid pyramidA, pyramidB;
    private final EngineGpuFlow forwardFlow, backwardFlow;
    private final EngineGlesTimerQueryAdapter timerQueries;
    private final int[] lumaA, lumaB;
    private final int[] forwardTextures, backwardTextures;

    EngineGpuBidirectionalFlow(EnginePyramidPlan pyramidPlan, EngineFlowPlan flowPlan,
            EngineGpuPyramid pyramidA, EngineGpuPyramid pyramidB,
            EngineGpuFlow forwardFlow, EngineGpuFlow backwardFlow,
            EngineGlesTimerQueryAdapter timerQueries) {
        if (pyramidPlan == null || flowPlan == null || pyramidA == null || pyramidB == null
                || forwardFlow == null || backwardFlow == null) {
            throw new IllegalArgumentException("Bidirectional flow plans and GPU owners are required");
        }
        if (pyramidA == pyramidB || forwardFlow == backwardFlow) {
            throw new IllegalArgumentException("A/B pyramids and forward/backward flow owners must be distinct");
        }
        if (!pyramidA.isConfiguredFor(pyramidPlan) || !pyramidB.isConfiguredFor(pyramidPlan)) {
            throw new IllegalArgumentException("Both luma pyramids must use the supplied pyramid plan");
        }
        if (!forwardFlow.isConfiguredFor(flowPlan) || !backwardFlow.isConfiguredFor(flowPlan)) {
            throw new IllegalArgumentException("Both flow owners must use the supplied flow plan");
        }
        validatePlans(pyramidPlan, flowPlan);
        this.pyramidPlan = pyramidPlan;
        this.flowPlan = flowPlan;
        this.pyramidA = pyramidA;
        this.pyramidB = pyramidB;
        this.forwardFlow = forwardFlow;
        this.backwardFlow = backwardFlow;
        this.timerQueries = timerQueries;
        lumaA = new int[flowPlan.levelCount()];
        lumaB = new int[flowPlan.levelCount()];
        forwardTextures = new int[flowPlan.levelCount()];
        backwardTextures = new int[flowPlan.levelCount()];
        refreshFlowTextures();
    }

    /** Source textures are full-resolution R8 luma; search settings are symmetric. */
    void build(int sourceLumaA, int sourceLumaB, int coarseSearchRadius,
            int refineSearchRadius, int patchRadius, int maxBaseDisplacement) {
        if (sourceLumaA <= 0 || sourceLumaB <= 0) {
            throw new IllegalArgumentException("Both source luma textures must be valid");
        }
        boolean measured = timerQueries != null
                && timerQueries.begin(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW);
        try {
            pyramidA.build(sourceLumaA);
            pyramidB.build(sourceLumaB);
            fillLumaLevels(sourceLumaA, pyramidA, lumaA);
            fillLumaLevels(sourceLumaB, pyramidB, lumaB);
            forwardFlow.build(lumaA, lumaB, coarseSearchRadius,
                    refineSearchRadius, patchRadius, maxBaseDisplacement);
            backwardFlow.build(lumaB, lumaA, coarseSearchRadius,
                    refineSearchRadius, patchRadius, maxBaseDisplacement);
            refreshFlowTextures();
        } finally {
            if (measured) timerQueries.end();
        }
    }

    EngineGpuFlow forwardFlow() { return forwardFlow; }
    EngineGpuFlow backwardFlow() { return backwardFlow; }

    /** Reused texture-handle arrays for EngineGpuConsistency; callers must not mutate them. */
    int[] forwardFlowTextures() { return forwardTextures; }
    int[] backwardFlowTextures() { return backwardTextures; }
    int forwardFlowEncoding() { return forwardFlow.usesEncodedFlow() ? 1 : 0; }
    int backwardFlowEncoding() { return backwardFlow.usesEncodedFlow() ? 1 : 0; }

    int levelCount() { return flowPlan.levelCount(); }
    int tileSize() { return flowPlan.tileSize; }
    int sourceWidth() { return pyramidPlan.sourceWidth; }
    int sourceHeight() { return pyramidPlan.sourceHeight; }
    EngineFlowPlan flowPlan() { return flowPlan; }
    boolean usesTimerQueries(EngineGlesTimerQueryAdapter expected) {
        return timerQueries != null && timerQueries == expected;
    }

    private void refreshFlowTextures() {
        for (int level = 0; level < flowPlan.levelCount(); level++) {
            forwardTextures[level] = forwardFlow.textureAt(level);
            backwardTextures[level] = backwardFlow.textureAt(level);
        }
    }

    private void fillLumaLevels(int sourceTexture, EngineGpuPyramid pyramid, int[] destination) {
        destination[0] = sourceTexture;
        for (int level = 0; level < pyramidPlan.levelCount(); level++) {
            destination[level + 1] = pyramid.textureAt(level);
        }
    }

    private static void validatePlans(EnginePyramidPlan pyramidPlan, EngineFlowPlan flowPlan) {
        if (pyramidPlan.levelCount() <= 0
                || flowPlan.levelCount() != pyramidPlan.levelCount() + 1) {
            throw new IllegalArgumentException("Flow plan must contain the full-resolution grid plus every pyramid level");
        }
        for (int i = 0; i < flowPlan.levelCount(); i++) {
            int imageWidth = i == 0 ? pyramidPlan.sourceWidth : pyramidPlan.level(i - 1).width;
            int imageHeight = i == 0 ? pyramidPlan.sourceHeight : pyramidPlan.level(i - 1).height;
            EngineFlowPlan.Level level = flowPlan.level(i);
            int gridWidth = ceilDiv(imageWidth, flowPlan.tileSize);
            int gridHeight = ceilDiv(imageHeight, flowPlan.tileSize);
            if (level.imageWidth != imageWidth || level.imageHeight != imageHeight
                    || level.gridWidth != gridWidth || level.gridHeight != gridHeight
                    || level.levelScale != (1 << i)) {
                throw new IllegalArgumentException("Flow level " + i + " does not match the supplied luma pyramid");
            }
        }
    }

    private static int ceilDiv(int value, int divisor) {
        return value / divisor + (value % divisor == 0 ? 0 : 1);
    }
}
