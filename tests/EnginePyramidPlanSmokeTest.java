package dev.lsiwo.motionfg;

public final class EnginePyramidPlanSmokeTest {
    public static void main(String[] args) {
        oddDimensionsRoundUp();
        pixelAndByteBudgetsAreRespected();
        tinySourceStopsNaturally();
        invalidInputsAreRejected();
        System.out.println("EnginePyramidPlan tests passed.");
    }

    private static void oddDimensionsRoundUp() {
        EnginePyramidPlan plan = EnginePyramidPlan.create(1919, 1079, 4,
                4096, 4_000_000L, 4_000_000L);
        check(plan.levelCount() == 4, "four pyramid levels should be allocated");
        check(plan.level(0).width == 960 && plan.level(0).height == 540,
                "odd source dimensions must round up at level one");
        check(plan.level(1).width == 480 && plan.level(1).height == 270,
                "level two dimensions mismatch");
        check(plan.level(2).width == 240 && plan.level(2).height == 135,
                "level three dimensions mismatch");
        check(plan.level(3).width == 120 && plan.level(3).height == 68,
                "odd height must round up at level four");
    }

    private static void pixelAndByteBudgetsAreRespected() {
        EnginePyramidPlan plan = EnginePyramidPlan.create(1920, 1080, 6,
                4096, 600_000L, 600_000L);
        check(plan.levelCount() == 1, "budget should stop before a second level");
        check(plan.totalPixels <= 600_000L, "pixel budget exceeded");
        check(plan.totalBytes <= 600_000L, "byte budget exceeded");
    }

    private static void tinySourceStopsNaturally() {
        EnginePyramidPlan plan = EnginePyramidPlan.create(1, 1, 6,
                64, 1024L, 1024L);
        check(plan.levelCount() == 0, "1x1 source cannot be downsampled further");
    }

    private static void invalidInputsAreRejected() {
        expectInvalid(() -> EnginePyramidPlan.create(0, 32, 2, 64, 4096L, 4096L));
        expectInvalid(() -> EnginePyramidPlan.create(32, 32, 0, 64, 4096L, 4096L));
        expectInvalid(() -> EnginePyramidPlan.create(32, 32, 2, 16, 4096L, 4096L));
        expectInvalid(() -> EnginePyramidPlan.create(32, 32, 2, 64, -1L, 4096L));
    }

    private static void expectInvalid(Runnable action) {
        boolean rejected = false;
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected, "invalid pyramid request must be rejected");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
