package dev.lsiwo.motionfg;

public final class HybridWorkPolicySmokeTest {
    public static void main(String[] args) {
        HybridWorkPolicy.Plan low = HybridWorkPolicy.create(15, 12f, 0);
        check(low.pyramidLevels == 2, "sub-20 FPS uses bounded two-level pyramid");
        check(low.searchRadius <= 3, "sub-20 FPS limits search radius");
        check(low.conservativeOcclusionFallback, "sub-20 FPS prefers conservative fallback");
        check(!low.edgeRefinement, "sub-20 FPS skips optional edge refinement");

        HybridWorkPolicy.Plan normalLow = HybridWorkPolicy.create(25, 12f, 0);
        check(normalLow.pyramidLevels == 3, "20-30 FPS uses three-level pyramid");
        check(normalLow.edgeRefinement, "adequate budget permits edge refinement");

        HybridWorkPolicy.Plan deadline = HybridWorkPolicy.create(25, 3f, 0);
        check(deadline.shedOptionalPasses, "tight deadline sheds optional passes");
        check(deadline.pyramidLevels == 2, "tight deadline reduces pyramid depth");
        check(!deadline.edgeRefinement, "tight deadline disables refinement");

        HybridWorkPolicy.Plan hot = HybridWorkPolicy.create(25, 12f, 4);
        check(hot.shedOptionalPasses, "severe thermal status sheds optional work");
        check(hot.conservativeOcclusionFallback, "thermal pressure selects conservative fallback");

        HybridWorkPolicy.Plan invalid = HybridWorkPolicy.create(25, Float.NaN, -10);
        check(invalid.shedOptionalPasses, "invalid budget fails safe");
        check(invalid.pyramidLevels == 2, "invalid budget uses minimum bounded work");

        System.out.println("Hybrid work policy smoke test passed: low-FPS pyramid, bounded search, deadline shedding and thermal fallback.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
