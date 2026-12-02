package dev.lsiwo.motionfg;

public final class EngineWorkPlanSmokeTest {
    public static void main(String[] args) {
        EngineWorkPlan.Plan low = EngineWorkPlan.create(15, 12f, 0.4f, 0);
        check(low.pyramidLevels == 2, "10-20 FPS uses two pyramid levels");
        check(low.searchRadius <= 3, "low FPS bounds motion search");
        check(low.conservativeFallback, "low FPS enables conservative fallback");

        EngineWorkPlan.Plan target = EngineWorkPlan.create(25, 14f, 0.5f, 0);
        check(target.pyramidLevels == 3, "20-30 FPS uses three pyramid levels");
        check(target.forwardBackwardCheck, "normal budget enables consistency check");
        check(target.edgeAwareHoleFill, "normal budget permits edge-aware hole fill");

        EngineWorkPlan.Plan deadline = EngineWorkPlan.create(25, 2f, 0.5f, 0);
        check(deadline.pyramidLevels == 2, "tight deadline reduces pyramid depth");
        check(deadline.searchRadius <= 3, "tight deadline bounds search radius");
        check(!deadline.edgeAwareHoleFill, "tight deadline sheds hole-fill pass");

        EngineWorkPlan.Plan thermal = EngineWorkPlan.create(30, 20f, 0.3f, 4);
        check(thermal.conservativeFallback, "thermal pressure selects conservative fallback");
        check(!thermal.edgeAwareHoleFill, "thermal pressure sheds optional hole-fill");

        EngineWorkPlan.Plan motion = EngineWorkPlan.create(30, 20f, 0.95f, 0);
        check(motion.conservativeFallback, "extreme motion selects conservative fallback");
        check(motion.tileRefinementStride == 1, "high motion requests dense tile refinement");

        EngineWorkPlan.Plan invalid = EngineWorkPlan.create(25, Float.NaN, Float.NaN, -1);
        check(invalid.conservativeFallback, "invalid telemetry fails safe");
        check(!invalid.edgeAwareHoleFill, "invalid budget disables optional work");

        System.out.println("EngineWorkPlan smoke test passed.");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
