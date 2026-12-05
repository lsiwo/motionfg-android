package dev.lsiwo.motionfg;

/** Numerical tests for conservative pre-allocation GPU memory planning. */
final class EngineGpuFrameMemoryPlanTest {
    public static void main(String[] args) {
        standardBudgetKeepsRequestedQuality();
        fiveLevelNativeQualityFitsStandardBudget();
        constrainedBudgetDegradesBeforeAllocation();
        oddDimensionsKeepMatchingPyramidAndFlowGeometry();
        outputAndLumaMemoryAreIncludedConservatively();
        preferredTileSizeIsNotReportedAsDegraded();
        insufficientBudgetFailsBeforeResourceCreation();
        invalidInputsAndOverflowAreRejected();
        System.out.println("EngineGpuFrameMemoryPlan tests passed.");
    }

    private static void standardBudgetKeepsRequestedQuality() {
        EngineGpuFrameMemoryPlan plan = EngineGpuFrameMemoryPlan.create(
                1920, 1080, 4, 8, 8192, 3_000_000L, 32_000_000L);
        check(plan.pyramidPlan.levelCount() == 4, "standard budget should keep all requested pyramid levels");
        check(plan.tileSize == 8, "standard budget should keep the preferred fine motion grid");
        check(!plan.degraded(), "standard configuration should not be degraded");
        check(plan.totalBytes <= plan.budgetBytes, "complete allocation must fit the hard budget");
        check(plan.remainingBytes() == plan.budgetBytes - plan.totalBytes,
                "remaining budget must exactly match the reserved bytes");
    }

    private static void fiveLevelNativeQualityFitsStandardBudget() {
        EngineGpuFrameMemoryPlan plan = EngineGpuFrameMemoryPlan.create(
                1920, 1080, 5, 16, 8192, 3_000_000L, 32_000_000L);
        check(plan.pyramidPlan.levelCount() == 5,
                "the five-level Native pyramid must survive the 32 MB preflight");
        check(plan.tileSize == 16,
                "the Native 16-pixel motion grid must survive the 32 MB preflight");
        check(!plan.degraded(),
                "maximum Native quality must not silently degrade on the reference budget");
        check(plan.flowPlan.levelCount() == 6,
                "five pyramid levels must produce a base grid plus five coarse flow levels");
        check(plan.totalBytes <= plan.budgetBytes,
                "the complete five-level Native allocation must fit the hard budget");
    }

    private static void constrainedBudgetDegradesBeforeAllocation() {
        EngineGpuFrameMemoryPlan plan = EngineGpuFrameMemoryPlan.create(
                1920, 1080, 4, 8, 8192, 3_000_000L, 22_000_000L);
        check(plan.degraded(), "constrained budget must reduce quality before allocation");
        check(plan.pyramidPlan.levelCount() < 4 || plan.tileSize > 8,
                "constrained plan must use fewer levels or a coarser grid");
        check(plan.tileSize <= EngineFlowPlan.MAX_TILE_SIZE,
                "planner must stay within the shader's maximum tile size");
        check(plan.totalBytes <= 22_000_000L, "degraded configuration must fit the exact hard budget");
    }

    private static void oddDimensionsKeepMatchingPyramidAndFlowGeometry() {
        EngineGpuFrameMemoryPlan plan = EngineGpuFrameMemoryPlan.create(
                1919, 1079, 4, 8, 8192, 3_000_000L, 32_000_000L);
        check(plan.flowPlan.levelCount() == plan.pyramidPlan.levelCount() + 1,
                "flow plan must include the full-resolution grid plus every pyramid level");
        EngineFlowPlan.Level base = plan.flowPlan.level(0);
        check(base.imageWidth == 1919 && base.imageHeight == 1079,
                "base flow grid must retain the exact odd capture geometry");
        for (int i = 1; i < plan.flowPlan.levelCount(); i++) {
            EnginePyramidPlan.Level pyramid = plan.pyramidPlan.level(i - 1);
            EngineFlowPlan.Level flow = plan.flowPlan.level(i);
            check(flow.imageWidth == pyramid.width && flow.imageHeight == pyramid.height,
                    "every flow level must match its corresponding luma pyramid");
        }
    }

    private static void outputAndLumaMemoryAreIncludedConservatively() {
        EngineGpuFrameMemoryPlan plan = EngineGpuFrameMemoryPlan.create(
                1280, 720, 3, 16, 4096, 1_500_000L, 24_000_000L);
        long pixels = 1280L * 720L;
        check(plan.sourcePixels == pixels, "source pixel count must be exact");
        check(plan.sourceLumaBytes == pixels * 2L,
                "two full-resolution R8 luma sources must be budgeted");
        check(plan.reconstructionBytes == pixels * 8L,
                "output must reserve RGBA16F even when a later driver probe might choose RGBA8");
        check(plan.pyramidBytes == plan.pyramidPlan.totalBytes * 2L,
                "both independent source pyramids must be counted");
        check(plan.flowAndConsistencyBytes == plan.consistencyPlan.totalBytes,
                "both flow directions and both consistency masks must be counted");
        check(plan.totalBytes == plan.sourceLumaBytes + plan.pyramidBytes
                        + plan.flowAndConsistencyBytes + plan.reconstructionBytes,
                "total must equal the sum of every engine-owned texture allocation");
    }

    private static void preferredTileSizeIsNotReportedAsDegraded() {
        EngineGpuFrameMemoryPlan plan = EngineGpuFrameMemoryPlan.create(
                1280, 720, 3, 16, 4096, 1_500_000L, 24_000_000L);
        check(plan.preferredTileSize == 16,
                "planner must retain the caller's preferred tile size");
        check(plan.tileSize == 16,
                "ample memory must preserve the preferred 16-pixel motion grid");
        check(!plan.degraded(),
                "a 16-pixel grid is not degraded when 16 was requested");
    }

    private static void insufficientBudgetFailsBeforeResourceCreation() {
        expectFailure(() -> EngineGpuFrameMemoryPlan.create(
                1920, 1080, 4, 8, 8192, 3_000_000L, 20_736_000L));
        expectFailure(() -> EngineGpuFrameMemoryPlan.create(
                1920, 1080, 4, 8, 8192, 1_000_000L, 32_000_000L));
    }

    private static void invalidInputsAndOverflowAreRejected() {
        expectFailure(() -> EngineGpuFrameMemoryPlan.create(
                1920, 1080, 4, 12, 8192, 3_000_000L, 32_000_000L));
        expectFailure(() -> EngineGpuFrameMemoryPlan.create(
                9000, 1080, 4, 8, 8192, 10_000_000L, 64_000_000L));
        expectFailure(() -> EngineGpuFrameMemoryPlan.create(
                100, 100, 0, 8, 1024, 20_000L, 1_000_000L));
        expectFailure(() -> EngineGpuFrameMemoryPlan.create(
                Integer.MAX_VALUE, Integer.MAX_VALUE, 1, 8,
                Integer.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Invalid memory-plan input must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
