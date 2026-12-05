package dev.lsiwo.motionfg;

/**
 * Maps an output tick to the next output-period deadline.
 *
 * The anchor is the scheduled tick timestamp, not the later time at which the
 * renderer happens to begin submitting GPU work. This keeps input latching and
 * motion-estimation time inside the same frame budget.
 */
final class FrameDeadlinePolicy {
    private static final long SECOND = 1_000_000_000L;
    private static final int MIN_GENERATION_FPS = 15;

    private FrameDeadlinePolicy() { }

    static long nextPresentationDeadline(long frameStartNanos, int targetFps) {
        if (frameStartNanos <= 0L) {
            throw new IllegalArgumentException("Frame start timestamp must be positive");
        }
        long periodNanos = SECOND / Math.max(MIN_GENERATION_FPS, targetFps);
        if (frameStartNanos > Long.MAX_VALUE - periodNanos) return Long.MAX_VALUE;
        return frameStartNanos + periodNanos;
    }
}
