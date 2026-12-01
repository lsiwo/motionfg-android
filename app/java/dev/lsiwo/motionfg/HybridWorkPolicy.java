package dev.lsiwo.motionfg;

/**
 * Deterministic work-budget policy for the experimental Hybrid Engine.
 *
 * This class selects bounded algorithm work only; it does not perform optical
 * flow or change the legacy renderer. The GPU deadline remains authoritative.
 */
final class HybridWorkPolicy {
    static final int THERMAL_NONE = 0;
    static final int THERMAL_SEVERE = 4;

    static final class Plan {
        final int pyramidLevels;
        final int searchRadius;
        final boolean edgeRefinement;
        final boolean conservativeOcclusionFallback;
        final boolean shedOptionalPasses;

        Plan(int pyramidLevels, int searchRadius, boolean edgeRefinement,
                boolean conservativeOcclusionFallback, boolean shedOptionalPasses) {
            this.pyramidLevels = pyramidLevels;
            this.searchRadius = searchRadius;
            this.edgeRefinement = edgeRefinement;
            this.conservativeOcclusionFallback = conservativeOcclusionFallback;
            this.shedOptionalPasses = shedOptionalPasses;
        }
    }

    private HybridWorkPolicy() { }

    static Plan create(int sourceFps, float remainingBudgetMs, int thermalStatus) {
        int fps = Math.max(1, Math.min(240, sourceFps));
        float budget = Float.isFinite(remainingBudgetMs)
                ? Math.max(0f, Math.min(100f, remainingBudgetMs)) : 0f;
        int thermal = Math.max(THERMAL_NONE, Math.min(THERMAL_SEVERE + 2, thermalStatus));

        int levels;
        int radius;
        if (fps < 20) {
            levels = 2;
            radius = 3;
        } else if (fps <= 30) {
            levels = 3;
            radius = 5;
        } else {
            levels = 4;
            radius = 7;
        }

        boolean severeThermal = thermal >= THERMAL_SEVERE;
        boolean shed = budget < 5f || severeThermal;
        boolean refine = !shed && budget >= 10f && thermal <= 2 && fps >= 20;
        boolean conservative = fps < 20 || severeThermal || budget < 8f;

        if (shed) {
            levels = Math.min(levels, 2);
            radius = Math.min(radius, 3);
        } else if (conservative) {
            radius = Math.min(radius, 4);
        }

        return new Plan(levels, radius, refine, conservative, shed);
    }
}
