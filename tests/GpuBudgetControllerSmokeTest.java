package dev.lsiwo.motionfg;

public final class GpuBudgetControllerSmokeTest {
    public static void main(String[] args) {
        GpuBudgetController controller = new GpuBudgetController();
        check(controller.tier() == 0, "initial tier");

        int changed = GpuBudgetController.NO_CHANGE;
        for (int i = 0; i < 8; i++) {
            int result = controller.observe(13f, 16f, i * 100L);
            if (result != GpuBudgetController.NO_CHANGE) changed = result;
        }
        check(changed == 1 && controller.tier() == 1, "sustained overload lowers one tier");

        // A short burst during the dwell window must not immediately lower again.
        for (int i = 0; i < 8; i++) {
            changed = controller.observe(24f, 16f, 1_000L + i * 100L);
        }
        check(changed == GpuBudgetController.NO_CHANGE && controller.tier() == 1,
                "tier dwell rejects rapid oscillation");

        // Sustained severe load after the dwell window can lower one more tier.
        int secondTierChange = GpuBudgetController.NO_CHANGE;
        for (int i = 0; i < 5; i++) {
            int result = controller.observe(32f, 16f, 5_000L + i * 100L);
            if (result != GpuBudgetController.NO_CHANGE) secondTierChange = result;
        }
        check(secondTierChange == 2 && controller.tier() == 2, "severe overload lowers second tier");

        // Recovery is deliberately slower than degradation and requires sustained headroom.
        int recoveryChange = GpuBudgetController.NO_CHANGE;
        for (int i = 0; i <= 95; i++) {
            // Start the low-load period immediately after the severe burst so the
            // test measures recovery rather than continued overload escalation.
            int result = controller.observe(3f, 16f, 5_500L + i * 100L);
            if (result != GpuBudgetController.NO_CHANGE) recoveryChange = result;
        }
        check(recoveryChange == 1 && controller.tier() == 1, "sustained headroom restores one tier");

        check(controller.observe(Float.NaN, 16f, 30_000L) == GpuBudgetController.NO_CHANGE,
                "NaN sample ignored");
        check(controller.observe(4f, Float.POSITIVE_INFINITY, 30_000L) == GpuBudgetController.NO_CHANGE,
                "infinite budget ignored");
        check(controller.observe(0f, 16f, 30_000L) == GpuBudgetController.NO_CHANGE,
                "zero sample ignored");

        controller.reset();
        check(controller.tier() == 0 && controller.averageCompletionLatencyMs() == 0f, "reset restores baseline");

        // Missed deadlines and replaced pending frames are independent overload evidence.
        changed = GpuBudgetController.NO_CHANGE;
        for (int i = 0; i < 8; i++) {
            int result = controller.observe(-1f, 16f, 1L, 0L, 40_000L + i * 100L);
            if (result != GpuBudgetController.NO_CHANGE) changed = result;
        }
        check(changed == 1 && controller.tier() == 1, "sustained missed output deadlines lower one tier");

        // Repeated source replacement is severe enough to accelerate degradation.
        int severeChange = GpuBudgetController.NO_CHANGE;
        for (int i = 0; i < 3; i++) {
            int result = controller.observe(-1f, 16f, 0L, 2L, 45_000L + i * 100L);
            if (result != GpuBudgetController.NO_CHANGE) severeChange = result;
        }
        check(severeChange == 2 && controller.tier() == 2, "repeated source replacement lowers second tier");
        check(controller.observe(-1f, 16f, -1L, 0L, 50_000L) == GpuBudgetController.NO_CHANGE,
                "negative pressure counters ignored");
        System.out.println("GPU budget controller smoke test passed: hysteretic completion-latency load shedding, dwell, recovery and invalid-sample guards.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
