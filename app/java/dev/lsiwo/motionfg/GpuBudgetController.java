package dev.lsiwo.motionfg;

/**
 * Hysteretic controller for motion-analysis density. It combines GPU fence
 * completion latency with missed output deadlines and replaced source frames.
 */
final class GpuBudgetController {
    static final int NO_CHANGE = -1;
    static final int MAX_TIER = DeviceRenderBudget.TIER_EXTREME;

    private static final float EMA_WEIGHT = 0.25f;
    private static final float OVERLOAD_RATIO = 0.74f;
    private static final float SEVERE_RATIO = 0.90f;
    private static final float RECOVERY_RATIO = 0.38f;
    private static final int OVERLOAD_SAMPLES = 5;
    private static final int SEVERE_SAMPLES = 2;
    private static final long MIN_TIER_DWELL_MS = 1_800L;
    private static final long RECOVERY_HOLD_MS = 8_000L;

    private int tier;
    private int floorTier;
    private int overloadSamples;
    private int severeSamples;
    private long lastTierChangeMs = Long.MIN_VALUE;
    private long recoverySinceMs = -1L;
    private float averageCompletionLatencyMs;
    private boolean hasAverage;

    int tier() { return tier; }
    float averageCompletionLatencyMs() { return hasAverage ? averageCompletionLatencyMs : 0f; }

    int observe(float completionLatencyMs, float frameBudgetMs, long nowMs) {
        return observe(completionLatencyMs, frameBudgetMs, 0L, 0L, nowMs);
    }

    /** Returns the changed tier, or NO_CHANGE. A negative latency means no new fence sample. */
    int observe(float completionLatencyMs, float frameBudgetMs, long missedDeadlines,
            long replacedSourceFrames, long nowMs) {
        if (!Float.isFinite(frameBudgetMs) || frameBudgetMs <= 0f || nowMs < 0L
                || missedDeadlines < 0L || replacedSourceFrames < 0L) return NO_CHANGE;
        boolean latencySample = Float.isFinite(completionLatencyMs) && completionLatencyMs > 0f;
        boolean deadlinePressure = missedDeadlines > 0L || replacedSourceFrames > 0L;
        if (!latencySample && !deadlinePressure) return NO_CHANGE;

        if (latencySample) {
            if (!hasAverage) {
                averageCompletionLatencyMs = completionLatencyMs;
                hasAverage = true;
            } else {
                averageCompletionLatencyMs += EMA_WEIGHT * (completionLatencyMs - averageCompletionLatencyMs);
            }
        }

        boolean latencyOverloaded = hasAverage && averageCompletionLatencyMs > frameBudgetMs * OVERLOAD_RATIO;
        boolean latencySevere = hasAverage && averageCompletionLatencyMs > frameBudgetMs * SEVERE_RATIO;
        boolean overloaded = latencyOverloaded || deadlinePressure;
        boolean severe = latencySevere || missedDeadlines >= 2L || replacedSourceFrames >= 2L;
        if (overloaded) {
            overloadSamples++;
            severeSamples = severe ? severeSamples + 1 : 0;
            recoverySinceMs = -1L;
        } else {
            overloadSamples = 0;
            severeSamples = 0;
            if (hasAverage && averageCompletionLatencyMs < frameBudgetMs * RECOVERY_RATIO) {
                if (recoverySinceMs < 0L) recoverySinceMs = nowMs;
            } else {
                recoverySinceMs = -1L;
            }
        }

        boolean dwellElapsed = lastTierChangeMs == Long.MIN_VALUE
                || nowMs - lastTierChangeMs >= MIN_TIER_DWELL_MS;
        if (tier < MAX_TIER && dwellElapsed
                && (overloadSamples >= OVERLOAD_SAMPLES || severeSamples >= SEVERE_SAMPLES)) {
            tier++;
            lastTierChangeMs = nowMs;
            overloadSamples = severeSamples = 0;
            recoverySinceMs = -1L;
            return tier;
        }

        if (tier > floorTier && dwellElapsed && recoverySinceMs >= 0L
                && nowMs - recoverySinceMs >= RECOVERY_HOLD_MS) {
            tier--;
            lastTierChangeMs = nowMs;
            overloadSamples = severeSamples = 0;
            recoverySinceMs = -1L;
            return tier;
        }
        return NO_CHANGE;
    }

    void reset() { resetToFloor(0); }

    void resetToFloor(int floor) {
        floorTier = Math.max(0, Math.min(MAX_TIER, floor));
        tier = floorTier;
        overloadSamples = severeSamples = 0;
        lastTierChangeMs = Long.MIN_VALUE;
        recoverySinceMs = -1L;
        averageCompletionLatencyMs = 0f;
        hasAverage = false;
    }
}
