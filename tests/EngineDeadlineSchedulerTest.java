package dev.lsiwo.motionfg;

/** Deadline and quality-shedding tests for the experimental scheduler. */
final class EngineDeadlineSchedulerTest {
    private static final long NOW = 10_000_000_000L;
    private static final long FRAME_COPY_SUBMIT = NOW - 10_000_000L;
    private static final long MAX_AGE = 100_000_000L;

    public static void main(String[] args) {
        fullBudgetRunsAllPasses();
        optionalPassesAreShedBeforeMandatoryWork();
        mandatoryWorkMustFitExactly();
        missedDeadlinesUseTheRealFrame();
        staleAndInvalidCopySubmitTimesAreRejected();
        overflowMustFailClosed();
        invalidCostsAreRejectedAndDecisionIsReused();
        measuredPlanRequiresWarmGpuCostsAndSeparateReserves();
        aggregateCalibrationCanGateAWholePipelineWithoutTimerQueries();
        System.out.println("EngineDeadlineScheduler tests passed.");
    }

    private static void fullBudgetRunsAllPasses() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = plan(scheduler, NOW + 16_000_000L,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 1_000_000L, 2_000_000L);
        check(d.syntheticAllowed() && d.runConsistency()
                && d.runFineRefinement() && d.runHoleFill(),
                "all passes should fit when the frame budget is sufficient");
        check(d.workDeadlineNanos() == NOW + 14_000_000L,
                "work deadline must leave the requested presentation reserve");
        check(d.estimatedWorkNanos() == 10_000_000L && d.slackNanos() == 4_000_000L,
                "planned work and remaining slack must be accounted exactly");
    }

    private static void optionalPassesAreShedBeforeMandatoryWork() {
        EngineDeadlineScheduler fineFirst = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = plan(fineFirst, NOW + 11_000_000L,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 1_000_000L, 2_000_000L);
        check(d.syntheticAllowed() && d.runConsistency()
                && d.runFineRefinement() && !d.runHoleFill(),
                "fine refinement must retain priority over optional hole filling");

        EngineDeadlineScheduler holeFallback = new EngineDeadlineScheduler();
        d = plan(holeFallback, NOW + 10_000_000L,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 1_000_000L, 2_000_000L);
        check(d.syntheticAllowed() && d.runConsistency()
                && !d.runFineRefinement() && d.runHoleFill(),
                "scheduler may keep a smaller optional pass when fine refinement does not fit");
    }

    private static void mandatoryWorkMustFitExactly() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = plan(scheduler, NOW + 9_000_000L,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 0L, 2_000_000L);
        check(d.syntheticAllowed() && d.runConsistency()
                && !d.runFineRefinement() && !d.runHoleFill(),
                "exact mandatory-budget boundary should be accepted");
        check(d.slackNanos() == 0L, "exact-budget plan should leave no slack");
    }

    private static void missedDeadlinesUseTheRealFrame() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = plan(scheduler, NOW + 8_999_999L,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 1_000_000L, 2_000_000L);
        check(!d.syntheticAllowed() && !d.runConsistency()
                && !d.runFineRefinement() && !d.runHoleFill()
                && d.reason() == EngineDeadlineScheduler.Reason.MANDATORY_WORK_EXCEEDS_BUDGET,
                "insufficient mandatory budget must choose a real-frame fallback");

        d = plan(scheduler, NOW,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 0L, 2_000_000L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.DEADLINE_EXPIRED,
                "expired presentation deadline must not schedule synthetic output");
    }

    private static void staleAndInvalidCopySubmitTimesAreRejected() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = scheduler.plan(NOW, NOW + 20_000_000L,
                NOW - 101_000_000L, MAX_AGE,
                1L, 1L, 1L, 0L, 0L, 1L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.FRAME_COPY_SUBMIT_TOO_OLD,
                "frame with stale GL copy-submit time must not be used for synthetic output");

        d = scheduler.plan(NOW, NOW + 20_000_000L,
                NOW + 1L, MAX_AGE, 1L, 1L, 1L, 0L, 0L, 1L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.INVALID_FRAME_COPY_SUBMIT_TIME,
                "future GL copy-submit time must fail closed");

        d = scheduler.plan(NOW, NOW + 20_000_000L,
                0L, MAX_AGE, 1L, 1L, 1L, 0L, 0L, 1L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.INVALID_FRAME_COPY_SUBMIT_TIME,
                "missing GL copy-submit time must fail closed");
    }

    private static void overflowMustFailClosed() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = scheduler.plan(NOW, NOW + 16_000_000L,
                FRAME_COPY_SUBMIT, MAX_AGE, Long.MAX_VALUE / 2L,
                Long.MAX_VALUE / 2L, Long.MAX_VALUE / 2L,
                0L, 0L, 2_000_000L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.MANDATORY_WORK_EXCEEDS_BUDGET,
                "overflowing stage estimates must not wrap into a false budget fit");
    }

    private static void invalidCostsAreRejectedAndDecisionIsReused() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision first = plan(scheduler, NOW + 16_000_000L,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 1_000_000L, 2_000_000L);
        EngineDeadlineScheduler.Decision second = plan(scheduler, NOW + 16_000_000L,
                2_000_000L, 2_000_000L, 3_000_000L, 2_000_000L, 1_000_000L, 2_000_000L);
        check(first == second, "scheduler must reuse its decision object");

        expectFailure(() -> scheduler.plan(NOW, NOW + 10_000_000L,
                FRAME_COPY_SUBMIT, MAX_AGE, 0L, 1L, 1L, 0L, 0L, 1L));
        expectFailure(() -> scheduler.plan(NOW, NOW + 10_000_000L,
                FRAME_COPY_SUBMIT, MAX_AGE, 1L, 1L, 1L, -1L, 0L, 1L));
    }


    private static void measuredPlanRequiresWarmGpuCostsAndSeparateReserves() {
        EngineGpuStageCostModel model = new EngineGpuStageCostModel();
        model.configure(1920, 1080, 0, 1L);
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = scheduler.planMeasured(NOW, NOW + 10_000_000L,
                FRAME_COPY_SUBMIT, MAX_AGE, model.estimate(), 2_000_000L, 2_000_000L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP,
                "unwarmed GPU timing model must fail closed");

        record(model, EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, 2_000_000L);
        record(model, EngineGpuStageCostModel.CONSISTENCY, 1_000_000L);
        record(model, EngineGpuStageCostModel.RECONSTRUCTION, 1_000_000L);
        EngineGpuStageCostModel.Estimate costs = model.estimate();
        check(costs.ready(), "mandatory GPU pass measurements must warm the model");
        d = scheduler.planMeasured(NOW, NOW + 9_000_000L, FRAME_COPY_SUBMIT, MAX_AGE,
                costs, 2_000_000L, 2_000_000L);
        check(d.syntheticAllowed() && !d.runFineRefinement() && !d.runHoleFill(),
                "measured mandatory stages plus separate reserves should fit exactly");
        check(d.workDeadlineNanos() == NOW + 5_000_000L,
                "work deadline must reserve both CPU submission and presentation time");

        d = scheduler.planMeasured(NOW, NOW + 8_999_999L, FRAME_COPY_SUBMIT, MAX_AGE,
                costs, 2_000_000L, 2_000_000L);
        check(!d.syntheticAllowed(), "one nanosecond short must reject the measured plan");
        expectFailure(() -> scheduler.planMeasured(NOW, NOW + 10_000_000L, FRAME_COPY_SUBMIT, MAX_AGE,
                costs, 0L, 2_000_000L));
    }

    private static void aggregateCalibrationCanGateAWholePipelineWithoutTimerQueries() {
        EngineGpuStageCostModel model = new EngineGpuStageCostModel();
        model.configure(1920, 1080, 0, 1L);
        for (int i = 0; i < EngineGpuStageCostModel.MIN_SAMPLES; i++) {
            model.recordAggregatePipelineDurationNanos(2_000_000L);
        }
        EngineGpuStageCostModel.Estimate costs = model.estimate();
        check(costs.ready() && costs.aggregateFallback(),
                "aggregate calibration must warm devices without timer-query support");

        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision decision = scheduler.planMeasured(
                NOW, NOW + 6_500_002L, FRAME_COPY_SUBMIT, MAX_AGE, costs, 2_000_000L, 2_000_000L);
        check(decision.syntheticAllowed()
                        && decision.reason() == EngineDeadlineScheduler.Reason.READY,
                "aggregate cost plus both reserves should fit at the exact boundary");
        check(decision.estimatedWorkNanos() == 2_500_002L
                        && decision.slackNanos() == 0L,
                "aggregate pipeline duration must dominate the mandatory work estimate");

        decision = scheduler.planMeasured(
                NOW, NOW + 6_500_001L, FRAME_COPY_SUBMIT, MAX_AGE, costs, 2_000_000L, 2_000_000L);
        check(!decision.syntheticAllowed(),
                "aggregate plan must reject a deadline one nanosecond too early");
    }

    private static void record(EngineGpuStageCostModel model, int stage, long nanos) {
        for (int i = 0; i < EngineGpuStageCostModel.MIN_SAMPLES; i++) {
            model.recordGpuDurationNanos(stage, nanos, false);
        }
    }

    private static EngineDeadlineScheduler.Decision plan(EngineDeadlineScheduler scheduler,
            long deadline, long flow, long consistency, long reconstruction,
            long fine, long holeFill, long reserve) {
        return scheduler.plan(NOW, deadline, FRAME_COPY_SUBMIT, MAX_AGE, flow, consistency,
                reconstruction, fine, holeFill, reserve);
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Invalid deadline estimates must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
