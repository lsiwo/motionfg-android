package dev.lsiwo.motionfg;

public final class ThermalBudgetControllerSmokeTest {
    public static void main(String[] args) {
        ThermalBudgetController controller = new ThermalBudgetController();
        check(controller.tier() == 0, "initial tier");
        check(controller.observeStatus(ThermalBudgetController.STATUS_NONE, 1) == -1, "none unchanged");
        check(controller.observeStatus(ThermalBudgetController.STATUS_LIGHT, 2) == -1, "light unchanged");
        check(controller.observeStatus(ThermalBudgetController.STATUS_MODERATE, 3) == 1, "moderate escalates immediately");
        check(controller.observeStatus(ThermalBudgetController.STATUS_SEVERE, 4) == 2, "severe escalates immediately");
        check(controller.observeStatus(ThermalBudgetController.STATUS_MODERATE, 5) == -1, "recovery starts, no early downgrade");
        check(controller.observeStatus(ThermalBudgetController.STATUS_MODERATE, 14_999) == -1, "recovery hold enforced");
        check(controller.observeStatus(ThermalBudgetController.STATUS_MODERATE, 15_005) == 1, "one tier recovers after hold");
        check(controller.observeStatus(ThermalBudgetController.STATUS_NONE, 15_006) == -1, "second recovery hold starts");
        check(controller.millisUntilNextRecovery(15_006) == 14_999L, "next recovery deadline exposed");
        check(controller.refresh(30_004) == -1, "second hold not yet elapsed");
        check(controller.refresh(30_005) == 0, "second tier recovers without another platform event");
        check(controller.observeStatus(-1, 31_000) == -1, "invalid status ignored");
        check(controller.observeStatus(ThermalBudgetController.STATUS_SEVERE, -1) == -1, "invalid clock ignored");
        check(controller.tier() == 0, "final tier");
        System.out.println("Thermal budget controller smoke test passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
