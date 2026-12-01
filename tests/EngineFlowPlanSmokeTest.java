package dev.lsiwo.motionfg;

/** Deterministic checks for bounded RGBA16F flow-grid planning. */
final class EngineFlowPlanSmokeTest {
    public static void main(String[] args) {
        EnginePyramidPlan pyramid = EnginePyramidPlan.create(
                1919, 1079, 3, 4096, 4_000_000L, 4_000_000L);
        EngineFlowPlan plan = EngineFlowPlan.create(
                pyramid, 16, 4096, 20_000L, 200_000L);
        check(plan.levelCount() == 4, "source and pyramid levels must be planned");
        check(plan.level(0).gridWidth == 120 && plan.level(0).gridHeight == 68,
                "odd source dimensions must round flow grids upward");
        check(plan.level(1).imageWidth == 960 && plan.level(1).imageHeight == 540,
                "flow levels must follow the luma pyramid");
        check(plan.level(1).gridWidth == 60 && plan.level(1).gridHeight == 34,
                "coarse flow grid dimensions are incorrect");
        check(plan.level(3).levelScale == 8, "level scale must double per pyramid level");
        check(plan.totalCells == 10845L, "total flow cells must be exact");
        check(plan.totalBytes == 86760L, "RGBA16F must account for eight bytes per cell");

        EnginePyramidPlan tiny = EnginePyramidPlan.create(1, 1, 1, 64, 16L, 16L);
        EngineFlowPlan tinyFlow = EngineFlowPlan.create(tiny, 8, 64, 2L, 16L);
        check(tinyFlow.levelCount() == 1, "1x1 source must not create empty levels");
        check(tinyFlow.level(0).gridWidth == 1 && tinyFlow.level(0).gridHeight == 1,
                "tiny flow grid must remain one cell");

        expectFailure(() -> EngineFlowPlan.create(pyramid, 12, 4096, 20_000L, 200_000L),
                "non-power-of-two tile size must be rejected");
        expectFailure(() -> EngineFlowPlan.create(pyramid, 16, 4096, 100L, 200_000L),
                "cell budget overflow must be rejected");
        expectFailure(() -> EngineFlowPlan.create(pyramid, 16, 8, 20_000L, 200_000L),
                "grid texture-size overflow must be rejected");
        expectFailure(() -> EngineFlowPlan.create(null, 16, 4096, 20_000L, 200_000L),
                "null pyramid must be rejected");
        System.out.println("EngineFlowPlan smoke tests passed.");
    }

    private static void expectFailure(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError(message);
        } catch (IllegalArgumentException expected) {
            // Expected bounded-input rejection.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
