package dev.lsiwo.motionfg;

/**
 * Hysteretic detector for a saturated EGL BufferQueue.
 *
 * The policy does not change the requested FPS. It only asks the renderer to
 * stage the newest completed image and submit it on Choreographer callbacks
 * when direct eglSwapBuffers calls repeatedly block longer than the display
 * budget. Recovery is deliberately slower to avoid mode oscillation.
 */
final class SwapBackpressurePolicy {
    private static final float EMA_WEIGHT = 0.25f;
    private static final float ENTER_PERIODS = 1.50f;
    private static final float EXIT_PERIODS = 0.65f;
    private static final long MIN_ENTER_NS = 8_000_000L;
    private static final long MIN_EXIT_NS = 2_000_000L;
    private static final long RECOVERY_DWELL_MS = 3_000L;
    private static final int ENTER_SAMPLES = 3;
    private static final int EXIT_SAMPLES = 90;

    private float averageSwapMs;
    private boolean hasAverage;
    private boolean staging;
    private int slowSamples;
    private int fastSamples;
    private long stagingSinceMs;

    boolean requiresStaging() { return staging; }

    /** Returns the current staging requirement. Invalid samples are ignored. */
    boolean observe(long swapDurationNs, long displayPeriodNs, long nowMs) {
        if (swapDurationNs <= 0L || displayPeriodNs <= 0L || nowMs < 0L
                || swapDurationNs > 500_000_000L) return staging;

        float sampleMs = swapDurationNs / 1_000_000f;
        if (!hasAverage) {
            averageSwapMs = sampleMs;
            hasAverage = true;
        } else {
            averageSwapMs += EMA_WEIGHT * (sampleMs - averageSwapMs);
        }

        float displayMs = displayPeriodNs / 1_000_000f;
        float enterThresholdMs = Math.max(MIN_ENTER_NS / 1_000_000f,
                displayMs * ENTER_PERIODS);
        float exitThresholdMs = Math.max(MIN_EXIT_NS / 1_000_000f,
                displayMs * EXIT_PERIODS);

        if (!staging) {
            fastSamples = 0;
            slowSamples = averageSwapMs > enterThresholdMs ? slowSamples + 1 : 0;
            if (slowSamples >= ENTER_SAMPLES) {
                staging = true;
                stagingSinceMs = nowMs;
                slowSamples = fastSamples = 0;
            }
        } else {
            slowSamples = 0;
            boolean recovered = averageSwapMs < exitThresholdMs;
            fastSamples = recovered ? fastSamples + 1 : 0;
            if (recovered && fastSamples >= EXIT_SAMPLES
                    && nowMs - stagingSinceMs >= RECOVERY_DWELL_MS) {
                staging = false;
                stagingSinceMs = 0L;
                slowSamples = fastSamples = 0;
            }
        }
        return staging;
    }

    void reset() {
        averageSwapMs = 0f;
        hasAverage = false;
        staging = false;
        slowSamples = fastSamples = 0;
        stagingSinceMs = 0L;
    }
}
