package dev.lsiwo.motionfg;

/**
 * Bounded per-frame compute plan for the experimental 1.4.0 engine.
 *
 * Pure policy: it performs no image processing and does not touch the legacy
 * renderer. A later GPU backend consumes this plan and must still enforce the
 * actual GPU deadline at runtime.
 */
final class EngineWorkPlan {
    static final class Plan {
        final int pyramidLevels;
        final int searchRadius;
        final int tileRefinementStride;
        final boolean forwardBackwardCheck;
        final boolean edgeAwareHoleFill;
        final boolean conservativeFallback;

        Plan(int pyramidLevels, int searchRadius, int tileRefinementStride,
                boolean forwardBackwardCheck, boolean edgeAwareHoleFill,
                boolean conservativeFallback) {
            this.pyramidLevels = pyramidLevels;
            this.searchRadius = searchRadius;
            this.tileRefinementStride = tileRefinementStride;
            this.forwardBackwardCheck = forwardBackwardCheck;
            this.edgeAwareHoleFill = edgeAwareHoleFill;
            this.conservativeFallback = conservativeFallback;
        }
    }

    private EngineWorkPlan() { }

    /**
     * @param sourceFps measured input cadence
     * @param budgetMs remaining compute budget for this frame
     * @param motionScore normalized scene motion in [0, 1]
     * @param thermalLevel Android thermal status (0..6)
     */
    static Plan create(int sourceFps, float budgetMs, float motionScore, int thermalLevel) {
        int fps = clamp(sourceFps, 1, 240);
        float budget = Float.isFinite(budgetMs) ? clamp(budgetMs, 0f, 100f) : 0f;
        float motion = Float.isFinite(motionScore) ? clamp(motionScore, 0f, 1f) : 1f;
        int thermal = clamp(thermalLevel, 0, 6);

        int levels = fps < 20 ? 2 : (fps <= 30 ? 3 : 4);
        int radius = fps < 20 ? 3 : (fps <= 30 ? 5 : 7);
        int refinementStride = motion > 0.65f ? 1 : 2;

        boolean deadlineTight = budget < 5f;
        boolean thermallyConstrained = thermal >= 4;
        boolean conservative = fps < 20 || motion > 0.8f
                || budget < 8f || thermallyConstrained;

        if (deadlineTight || thermallyConstrained) {
            levels = Math.min(levels, 2);
            radius = Math.min(radius, 3);
            refinementStride = Math.max(refinementStride, 3);
        } else if (budget < 10f) {
            radius = Math.min(radius, 4);
            refinementStride = Math.max(refinementStride, 2);
        }

        boolean consistency = budget >= 7f && !deadlineTight;
        boolean holeFill = budget >= 10f && !thermallyConstrained && fps >= 20;

        return new Plan(levels, radius, refinementStride, consistency,
                holeFill, conservative);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
