package dev.lsiwo.motionfg;

/**
 * Separates a requested output cadence from the cadence the current display can
 * actually present. The frame-rate hint may request a supported higher mode,
 * while the scheduler follows the mode currently reported by the display.
 */
final class AdaptiveBudgetPolicy {
    // The scheduler accepts any target in this range; generation is driven by the
    // measured source cadence, so even a very slow source can be lifted to the target.
    static final int MIN_FPS = 15;
    static final int MAX_FPS = 240;
    static final int FALLBACK_DISPLAY_MAX_FPS = 120;

    private AdaptiveBudgetPolicy() { }

    /** Requested Surface frame-rate hint, bounded by the display's supported maximum. */
    static int hintFps(int requestedFps, float maxRefreshRate) {
        int requested = clamp(requestedFps, MIN_FPS, MAX_FPS);
        int maximum = validRate(maxRefreshRate) ? Math.round(maxRefreshRate) : FALLBACK_DISPLAY_MAX_FPS;
        return clamp(Math.min(requested, maximum), MIN_FPS, MAX_FPS);
    }

    /** Actual scheduler cadence, bounded by both the current and supported display modes. */
    static int activeTargetFps(int requestedFps, float currentRefreshRate, float maxRefreshRate) {
        int hint = hintFps(requestedFps, maxRefreshRate);
        int current = validRate(currentRefreshRate) ? Math.round(currentRefreshRate)
                : (validRate(maxRefreshRate) ? Math.round(maxRefreshRate) : FALLBACK_DISPLAY_MAX_FPS);
        int maximum = validRate(maxRefreshRate) ? Math.round(maxRefreshRate) : FALLBACK_DISPLAY_MAX_FPS;
        return clamp(Math.min(hint, Math.min(current, maximum)), MIN_FPS, MAX_FPS);
    }

    /**
     * Deadline for a generated frame that can be shown. In fixed-factor mode the
     * requested synthesis cadence is still considered, but never mistaken for a
     * faster physical presentation deadline than the active display mode.
     */
    static int budgetFps(boolean adaptive, int requestedFps, int sourceFps, int factor,
            float currentRefreshRate, float maxRefreshRate) {
        int desired = adaptive ? clamp(requestedFps, MIN_FPS, MAX_FPS)
                : clamp((int) Math.min(MAX_FPS, Math.max(1L, (long) Math.max(1, sourceFps)
                        * Math.max(1, factor))), MIN_FPS, MAX_FPS);
        int current = validRate(currentRefreshRate) ? Math.round(currentRefreshRate)
                : (validRate(maxRefreshRate) ? Math.round(maxRefreshRate) : FALLBACK_DISPLAY_MAX_FPS);
        int maximum = validRate(maxRefreshRate) ? Math.round(maxRefreshRate) : FALLBACK_DISPLAY_MAX_FPS;
        return clamp(Math.min(desired, Math.min(current, maximum)), MIN_FPS, MAX_FPS);
    }

    static float frameBudgetMs(int fps) {
        return 1_000f / clamp(fps, MIN_FPS, MAX_FPS);
    }

    private static boolean validRate(float rate) {
        return Float.isFinite(rate) && rate >= MIN_FPS && rate <= MAX_FPS;
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
