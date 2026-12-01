package dev.lsiwo.motionfg;

/** Memory-budget checks for the two flow fields and two directional RGBA8 reliability maps. */
final class EngineConsistencyPlanSmokeTest {
    public static void main(String[] args) {
        EnginePyramidPlan pyramid = EnginePyramidPlan.create(
                1919, 1079, 3, 4096, 4_000_000L, 4_000_000L);
        EngineFlowPlan flow = EngineFlowPlan.create(
                pyramid, 16, 4096, 20_000L, 200_000L);
        EngineConsistencyPlan plan = EngineConsistencyPlan.create(flow, 260_280L);
        check(plan.maskBytes == 86_760L, "RGBA8 mask must use four bytes per flow cell");
        check(plan.totalBytes == 260_280L, "pair budget must include two flow fields and the mask");
        check(plan.flowPlan == flow, "consistency plan must retain the exact flow plan");
        expectFailure(() -> EngineConsistencyPlan.create(flow, 260_279L), "undersized budget must fail");
        expectFailure(() -> EngineConsistencyPlan.create(flow, 0L), "zero budget must fail");
        expectFailure(() -> EngineConsistencyPlan.create(null, 1L), "null flow plan must fail");

        EnginePyramidPlan tinyPyramid = EnginePyramidPlan.create(1, 1, 1, 64, 16L, 16L);
        EngineFlowPlan tinyFlow = EngineFlowPlan.create(tinyPyramid, 8, 64, 2L, 16L);
        EngineConsistencyPlan tiny = EngineConsistencyPlan.create(tinyFlow, 20L);
        check(tiny.maskBytes == 8L && tiny.totalBytes == 24L, "single-cell budget must be exact");
        System.out.println("EngineConsistencyPlan smoke tests passed.");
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
