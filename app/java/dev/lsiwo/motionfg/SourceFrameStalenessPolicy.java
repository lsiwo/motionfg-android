package dev.lsiwo.motionfg;

/**
 * Timebase-safe staleness policy for frames already received by the app.
 *
 * Arrival and evaluation times must both come from System.nanoTime() (or another
 * single monotonic clock). Producer timestamps are intentionally not accepted here:
 * SurfaceTexture timestamp zero points are source-dependent.
 */
final class SourceFrameStalenessPolicy {
    private SourceFrameStalenessPolicy() { }

    /**
     * Allow a short burst of scheduler jitter, but stop spending motion work on a
     * source pair whose pending endpoint has waited for too long. The output period
     * is the desired phase period; source period prevents an overly aggressive limit
     * when the input cadence itself is slow.
     */
    static long maxPendingAgeNanos(long outputPeriodNanos, long sourcePeriodNanos) {
        if (outputPeriodNanos <= 0L || sourcePeriodNanos <= 0L) {
            throw new IllegalArgumentException("Frame periods must be positive");
        }
        long outputWindow = outputPeriodNanos > Long.MAX_VALUE / 3L
                ? Long.MAX_VALUE : outputPeriodNanos * 3L;
        return Math.max(outputWindow, Math.max(1L, sourcePeriodNanos / 2L));
    }

    /**
     * Returns true only for a known, past local arrival timestamp that exceeded the
     * configured age. Unknown or future timestamps fail open; callers still retain
     * the normal source-frame fallback when motion reconstruction is unavailable.
     */
    static boolean isStale(long arrivalNanos, long nowNanos, long maxAgeNanos) {
        if (maxAgeNanos <= 0L) {
            throw new IllegalArgumentException("Maximum frame age must be positive");
        }
        return arrivalNanos > 0L && nowNanos > arrivalNanos
                && nowNanos - arrivalNanos > maxAgeNanos;
    }
}
