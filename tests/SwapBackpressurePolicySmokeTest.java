package dev.lsiwo.motionfg;

/** Host-side tests for swap backpressure detection and hysteretic recovery. */
public final class SwapBackpressurePolicySmokeTest {
    private static final long DISPLAY_60_HZ_NS = 16_666_667L;

    public static void main(String[] args) {
        SwapBackpressurePolicy policy = new SwapBackpressurePolicy();
        check(!policy.requiresStaging(), "starts in direct mode");

        // One isolated hitch must not change presentation mode.
        policy.observe(40_000_000L, DISPLAY_60_HZ_NS, 100L);
        check(!policy.requiresStaging(), "single hitch is ignored");

        // Sustained BufferQueue blocking triggers staged, display-paced output.
        policy.observe(40_000_000L, DISPLAY_60_HZ_NS, 120L);
        policy.observe(40_000_000L, DISPLAY_60_HZ_NS, 140L);
        policy.observe(40_000_000L, DISPLAY_60_HZ_NS, 160L);
        check(policy.requiresStaging(), "sustained swap stalls enable staging");

        // Fast swaps cannot immediately switch back: both sample count and dwell apply.
        for (int i = 0; i < 89; i++) {
            policy.observe(1_000_000L, DISPLAY_60_HZ_NS, 200L + i * 17L);
        }
        check(policy.requiresStaging(), "recovery requires the full sample window");
        for (int i = 0; i < 5; i++) {
            policy.observe(1_000_000L, DISPLAY_60_HZ_NS, 1_800L + i * 17L);
        }
        policy.observe(1_000_000L, DISPLAY_60_HZ_NS, 3_300L);
        check(!policy.requiresStaging(), "stable recovery returns to direct mode");

        // Invalid samples neither enable nor disable staging.
        policy.observe(0L, DISPLAY_60_HZ_NS, 3_400L);
        check(!policy.requiresStaging(), "zero-duration sample is ignored");
        policy.reset();
        check(!policy.requiresStaging(), "reset clears the staging state");

        System.out.println("Swap backpressure policy smoke test passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
