package dev.lsiwo.motionfg;

/** Verifies the absolute deadline is anchored to the scheduled output tick. */
final class FrameDeadlinePolicyTest {
    private static final long TICK = 20_000_000_000L;
    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args) {
        sixtyHertzDeadlineUsesScheduledTick();
        higherRefreshDeadlineUsesTargetPeriod();
        lowTargetsUseSafeMinimumPeriod();
        workStartedLaterDoesNotMoveTheDeadline();
        additionSaturatesInsteadOfWrapping();
        invalidFrameStartIsRejected();
        System.out.println("Frame deadline policy tests passed.");
    }

    private static void sixtyHertzDeadlineUsesScheduledTick() {
        check(FrameDeadlinePolicy.nextPresentationDeadline(TICK, 60)
                        == TICK + SECOND / 60L,
                "60 Hz deadline must be one target period after the tick");
    }

    private static void higherRefreshDeadlineUsesTargetPeriod() {
        check(FrameDeadlinePolicy.nextPresentationDeadline(TICK, 120)
                        == TICK + SECOND / 120L,
                "120 Hz deadline must use the selected output cadence");
    }

    private static void lowTargetsUseSafeMinimumPeriod() {
        check(FrameDeadlinePolicy.nextPresentationDeadline(TICK, 0)
                        == TICK + SECOND / 15L,
                "invalid or very low target rates must use the conservative minimum");
    }

    private static void workStartedLaterDoesNotMoveTheDeadline() {
        long deadline = FrameDeadlinePolicy.nextPresentationDeadline(TICK, 60);
        long lateWorkStart = TICK + 6_000_000L;
        check(deadline == TICK + 16_666_666L,
                "deadline must remain tied to the original output tick");
        check(deadline < FrameDeadlinePolicy.nextPresentationDeadline(lateWorkStart, 60),
                "a later work-start timestamp must not be substituted for the tick timestamp");
    }

    private static void additionSaturatesInsteadOfWrapping() {
        check(FrameDeadlinePolicy.nextPresentationDeadline(Long.MAX_VALUE - 1L, 60)
                        == Long.MAX_VALUE,
                "deadline overflow must saturate");
    }

    private static void invalidFrameStartIsRejected() {
        try {
            FrameDeadlinePolicy.nextPresentationDeadline(0L, 60);
            throw new AssertionError("zero frame-start timestamp must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
