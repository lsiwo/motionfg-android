package dev.lsiwo.motionfg;

/** Boundary and overflow tests for local-monotonic pending-frame age decisions. */
public final class SourceFrameStalenessPolicyTest {
    public static void main(String[] args) {
        verifyOutputPeriodDominates();
        verifySourcePeriodDominates();
        verifyStrictBoundary();
        verifyUnknownAndFutureArrivalFailOpen();
        verifyOverflowSaturates();
        verifyInvalidInputs();
        System.out.println("SourceFrameStalenessPolicy tests passed");
    }

    private static void verifyOutputPeriodDominates() {
        long age = SourceFrameStalenessPolicy.maxPendingAgeNanos(10_000_000L, 40_000_000L);
        if (age != 30_000_000L) throw new AssertionError("Expected three output periods, got " + age);
    }

    private static void verifySourcePeriodDominates() {
        long age = SourceFrameStalenessPolicy.maxPendingAgeNanos(5_000_000L, 80_000_000L);
        if (age != 40_000_000L) throw new AssertionError("Expected half source period, got " + age);
    }

    private static void verifyStrictBoundary() {
        long arrival = 1_000_000_000L;
        long age = SourceFrameStalenessPolicy.maxPendingAgeNanos(10_000_000L, 40_000_000L);
        if (SourceFrameStalenessPolicy.isStale(arrival, arrival + age, age)) {
            throw new AssertionError("A frame exactly at the age boundary must remain eligible");
        }
        if (!SourceFrameStalenessPolicy.isStale(arrival, arrival + age + 1L, age)) {
            throw new AssertionError("A frame beyond the age boundary must be stale");
        }
    }

    private static void verifyUnknownAndFutureArrivalFailOpen() {
        if (SourceFrameStalenessPolicy.isStale(0L, 10_000_000L, 1_000_000L)) {
            throw new AssertionError("Unknown arrival time must not be classified as stale");
        }
        if (SourceFrameStalenessPolicy.isStale(20_000_000L, 10_000_000L, 1_000_000L)) {
            throw new AssertionError("A future arrival time must not be classified as stale");
        }
    }

    private static void verifyOverflowSaturates() {
        long age = SourceFrameStalenessPolicy.maxPendingAgeNanos(Long.MAX_VALUE / 2L, 1L);
        if (age != Long.MAX_VALUE) throw new AssertionError("Age threshold overflow did not saturate");
    }

    private static void verifyInvalidInputs() {
        expectIllegalArgument(() -> SourceFrameStalenessPolicy.maxPendingAgeNanos(0L, 1L));
        expectIllegalArgument(() -> SourceFrameStalenessPolicy.isStale(1L, 2L, 0L));
    }

    private static void expectIllegalArgument(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Invalid policy input was accepted");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }
}
