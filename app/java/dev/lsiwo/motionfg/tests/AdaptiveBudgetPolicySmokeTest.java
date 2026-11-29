package dev.lsiwo.motionfg;

public final class AdaptiveBudgetPolicySmokeTest {
    public static void main(String[] args) {
        check(AdaptiveBudgetPolicy.hintFps(240, 120f) == 120, "hint capped to supported display maximum");
        check(AdaptiveBudgetPolicy.hintFps(144, 90f) == 90, "hint uses supported 90 Hz maximum");
        check(AdaptiveBudgetPolicy.activeTargetFps(120, 60f, 120f) == 60,
                "scheduler waits for the currently active 60 Hz mode");
        check(AdaptiveBudgetPolicy.activeTargetFps(120, 120f, 120f) == 120,
                "scheduler follows dynamic switch to 120 Hz");
        check(AdaptiveBudgetPolicy.activeTargetFps(240, 90f, 120f) == 90,
                "scheduler never exceeds current refresh");
        check(AdaptiveBudgetPolicy.activeTargetFps(240, Float.NaN, 90f) == 90,
                "invalid current refresh falls back to supported maximum");
        check(AdaptiveBudgetPolicy.hintFps(240, Float.NaN) == 120,
                "invalid maximum refresh uses conservative 120 Hz fallback");
        check(AdaptiveBudgetPolicy.budgetFps(true, 144, 60, 2, 90f, 120f) == 90,
                "adaptive budget follows panel presentation cadence");
        check(AdaptiveBudgetPolicy.budgetFps(false, 120, 60, 4, 120f, 144f) == 120,
                "fixed multiplier budget is capped to active presentation rate");
        check(Math.abs(AdaptiveBudgetPolicy.frameBudgetMs(120) - 8.333333f) < 0.001f,
                "frame budget conversion");
        System.out.println("Adaptive budget policy smoke test passed: supported-mode hint, active refresh cap and display-aware frame deadlines.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
