package dev.lsiwo.motionfg;

/** Deadline and quality-shedding tests for the experimental scheduler. */
final class EngineDeadlineSchedulerTest {
    private static final long NOW = 10_000_000_000L;
    private static final long SOURCE = NOW - 10_000_000L;
    private static final long MAX_AGE = 100_000_000L;

    public static void main(String[] args) {
        fullBudgetRunsAllPasses();
        optionalPassesAreShedBeforeMandatoryWork();
        mandatoryWorkMustFitExactly();
        missedDeadlinesUseTheRealFrame();
        staleAndInvalidSourceTimestampsAreRejected();
        overflowMustFailClosed();
        invalidCostsAreRejectedAndDecisionIsReused();
        measuredPlanRequiresWarmGpuCostsAndSeparateReserves();
        aggregateCalibrationCanGateAWholePipelineWithoutTimerQueries();
        preparedPolicyRequiresSeparateMeasuredCosts();
        finalPresentationRechecksFreshnessAndReserve();
        fixedMultipliersNeverReplayExpiredPhases();
        blockedSwapAndGeometryRestartCannotReplaySynthetic();
        System.out.println("EngineDeadlineScheduler tests passed.");
    }

    /** Exercises the real Java pacer and budget policy with controlled capture timestamps.
     * This tests admission and diagnostics, not GPU completion or physical output. */
    private static void fixedMultipliersNeverReplayExpiredPhases() {
        final long capturePeriod = 40_000_000L; // 25 FPS, the primary ToR input range.
        final long reserve = 1_000_000L;
        for (int factor = 2; factor <= 4; factor++) {
            FramePacer pacer = new FramePacer(25);
            pacer.setLowLatency(true);
            pacer.submit(0, NOW, NOW);
            check(pacer.advanceFree(NOW, factor) && pacer.time == 1f, "initial genuine frame");
            pacer.presented();

            long arrival = NOW + capturePeriod;
            long slot = capturePeriod / factor;
            pacer.submit(1, arrival, arrival);
            EngineDeadlineScheduler gate = new EngineDeadlineScheduler();
            for (int phase = 1; phase <= factor; phase++) {
                long tick = arrival + (phase - 1L) * slot;
                check(pacer.advanceFree(tick, factor), "missing phase " + phase + "/" + factor);
                check(Math.abs(pacer.time - (float) phase / factor) < 1e-6f,
                        "phase out of order " + phase + "/" + factor);
                if (phase < factor) {
                    var ready = gate.plan(tick, tick + slot, arrival, MAX_AGE,
                            2L, 2L, 3L, 0L, 0L, reserve);
                    check(ready.syntheticAllowed()
                            && ready.reason() == EngineDeadlineScheduler.Reason.READY,
                            "phase with a near-term deadline must be admitted");
                    var missed = gate.plan(tick, tick + reserve + 6L, arrival, MAX_AGE,
                            2L, 2L, 3L, 0L, 0L, reserve);
                    check(!missed.syntheticAllowed() && missed.reason()
                            == EngineDeadlineScheduler.Reason.MANDATORY_WORK_EXCEEDS_BUDGET,
                            "phase without budget must report original fallback");
                    check(!EngineDeadlineScheduler.presentationStillAdmissible(
                            tick + slot - reserve + 1L, tick + slot, arrival, MAX_AGE, reserve),
                            "a phase that became late during preparation must fail final admission");
                }
                pacer.presented();
            }
            check(pacer.front == 1, "final genuine endpoint must be promoted");

            arrival += capturePeriod;
            pacer.submit(2, arrival, arrival);
            check(pacer.advanceFree(arrival, factor) && pacer.time < 1f, "next pair starts");
            pacer.presented();
            check(pacer.advanceFree(arrival + capturePeriod, factor)
                    && pacer.holdFrame && pacer.target == 2 && pacer.time == 1f,
                    "late wake must output only the genuine endpoint, never a forecast phase");
            check(pacer.front == 1 && pacer.hasActivePair(),
                    "late endpoint is not committed before output acceptance");
            pacer.presented();
            check(pacer.front == 2 && !pacer.hasWork(),
                    "accepted genuine endpoint commits and retires the pair");
            check(pacer.takeMissedOutputDeadlines() == factor - 2,
                    "only unresolved synthetic phases count as missed");
        }
    }

    /** CPU-pacer/clock contract of a staged phase; actual EGL isn't run here. */
    private static void blockedSwapAndGeometryRestartCannotReplaySynthetic() {
        for (int factor = 2; factor <= 4; factor++) {
            FramePacer pacer = new FramePacer(25);
            pacer.setLowLatency(true);
            long interval = 40_000_000L;
            long stage = NOW + interval;
            long expiry = stage + interval / factor;
            pacer.submit(0, NOW, NOW);
            check(pacer.advanceFree(NOW, factor) && pacer.time == 1f, "first original");
            pacer.presented();
            pacer.submit(1, stage, stage);
            check(pacer.advanceFree(stage, factor) && pacer.time < 1f, "synthetic staged");
            check(EngineDeadlineScheduler.presentationStillAdmissible(expiry - 1L, expiry,
                    NOW, MAX_AGE, 1L), "stage within deadline");
            check(!EngineDeadlineScheduler.presentationStillAdmissible(expiry, expiry,
                    NOW, MAX_AGE, 1L), "stage invalid at swap deadline");
            check(!EngineDeadlineScheduler.presentationStillAdmissible(NOW + MAX_AGE + 1L,
                    NOW + 2 * MAX_AGE, NOW, MAX_AGE, 1L), "old endpoint invalidates delayed stage");
            pacer.presented();
            int newest = pacer.captureSlot(3);
            check(newest == 2, "third original slot");
            pacer.submit(newest, stage + interval, stage + interval);
            check(pacer.newestSourceSlot() == newest, "fallback selects latest retained original");
            // Resize/context-recovery restartStream resets this same pacer.
            pacer.reset();
            check(pacer.newestSourceSlot() == FramePacer.NONE && !pacer.hasWork(),
                    "no pre-reset pair, queued work or original is reusable");
            long firstAfterReset = stage + 2 * interval;
            int first = pacer.captureSlot(3);
            pacer.submit(first, firstAfterReset, firstAfterReset);
            check(pacer.advanceFree(firstAfterReset, factor) && pacer.time == 1f
                    && pacer.target == first && pacer.newestSourceSlot() == first,
                    "first after reset must be real");
        }
    }

    private static void finalPresentationRechecksFreshnessAndReserve() {
        long reserve = 1_500_000L;
        long deadline = NOW + reserve;
        check(EngineDeadlineScheduler.presentationStillAdmissible(NOW, deadline,
                SOURCE, MAX_AGE, reserve), "exact presentation reserve is admissible");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(NOW + 1L, deadline,
                SOURCE, MAX_AGE, reserve), "preparation consumed the presentation reserve");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(deadline, deadline,
                SOURCE, MAX_AGE, reserve), "expired presentation deadline");
        check(EngineDeadlineScheduler.presentationStillAdmissible(NOW, deadline,
                NOW - MAX_AGE, MAX_AGE, reserve), "exact maximum source age is admissible");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(NOW, deadline,
                NOW - MAX_AGE - 1L, MAX_AGE, reserve), "older source expired during preparation");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(NOW, deadline,
                NOW + 1L, MAX_AGE, reserve), "future source timestamp");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(NOW, deadline,
                0L, MAX_AGE, reserve), "missing capture timestamp");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(NOW, deadline,
                SOURCE, MAX_AGE, 0L), "invalid reserve");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(NOW, deadline,
                SOURCE, 0L, reserve), "invalid source-age limit");
        check(!EngineDeadlineScheduler.presentationStillAdmissible(Long.MIN_VALUE, Long.MAX_VALUE,
                SOURCE, MAX_AGE, reserve), "invalid clock value must fail before subtraction");
        check(EngineDeadlineScheduler.presentationStillAdmissible(Long.MAX_VALUE - reserve,
                Long.MAX_VALUE, Long.MAX_VALUE - reserve, MAX_AGE, reserve),
                "positive near-limit timestamps do not overflow");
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

    private static void staleAndInvalidSourceTimestampsAreRejected() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = scheduler.plan(NOW, NOW + 20_000_000L,
                NOW - 101_000_000L, MAX_AGE,
                1L, 1L, 1L, 0L, 0L, 1L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD,
                "stale source frame must not be used for synthetic output");

        d = scheduler.plan(NOW, NOW + 20_000_000L,
                NOW + 1L, MAX_AGE, 1L, 1L, 1L, 0L, 0L, 1L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.INVALID_SOURCE_TIMESTAMP,
                "future source timestamp must fail closed");

        d = scheduler.plan(NOW, NOW + 20_000_000L,
                0L, MAX_AGE, 1L, 1L, 1L, 0L, 0L, 1L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.INVALID_SOURCE_TIMESTAMP,
                "missing source timestamp must fail closed");
    }

    private static void overflowMustFailClosed() {
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = scheduler.plan(NOW, NOW + 16_000_000L,
                SOURCE, MAX_AGE, Long.MAX_VALUE / 2L,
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
                SOURCE, MAX_AGE, 0L, 1L, 1L, 0L, 0L, 1L));
        expectFailure(() -> scheduler.plan(NOW, NOW + 10_000_000L,
                SOURCE, MAX_AGE, 1L, 1L, 1L, -1L, 0L, 1L));
    }


    private static void measuredPlanRequiresWarmGpuCostsAndSeparateReserves() {
        EngineGpuStageCostModel model = new EngineGpuStageCostModel();
        model.configure(1920, 1080, 0, 1L);
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        EngineDeadlineScheduler.Decision d = scheduler.planMeasured(NOW, NOW + 10_000_000L,
                SOURCE, MAX_AGE, model.estimate(), 2_000_000L, 2_000_000L);
        check(!d.syntheticAllowed()
                && d.reason() == EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP,
                "unwarmed GPU timing model must fail closed");

        record(model, EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, 2_000_000L);
        record(model, EngineGpuStageCostModel.CONSISTENCY, 1_000_000L);
        record(model, EngineGpuStageCostModel.RECONSTRUCTION, 1_000_000L);
        EngineGpuStageCostModel.Estimate costs = model.estimate();
        check(costs.ready(), "mandatory GPU pass measurements must warm the model");
        d = scheduler.planMeasured(NOW, NOW + 9_000_000L, SOURCE, MAX_AGE,
                costs, 2_000_000L, 2_000_000L);
        check(d.syntheticAllowed() && !d.runFineRefinement() && !d.runHoleFill(),
                "measured mandatory stages plus separate reserves should fit exactly");
        check(d.workDeadlineNanos() == NOW + 5_000_000L,
                "work deadline must reserve both CPU submission and presentation time");

        d = scheduler.planMeasured(NOW, NOW + 8_999_999L, SOURCE, MAX_AGE,
                costs, 2_000_000L, 2_000_000L);
        check(!d.syntheticAllowed(), "one nanosecond short must reject the measured plan");
        expectFailure(() -> scheduler.planMeasured(NOW, NOW + 10_000_000L, SOURCE, MAX_AGE,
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
                NOW, NOW + 6_500_002L, SOURCE, MAX_AGE, costs, 2_000_000L, 2_000_000L);
        check(decision.syntheticAllowed()
                        && decision.reason() == EngineDeadlineScheduler.Reason.READY,
                "aggregate cost plus both reserves should fit at the exact boundary");
        check(decision.estimatedWorkNanos() == 2_500_002L
                        && decision.slackNanos() == 0L,
                "aggregate pipeline duration must dominate the mandatory work estimate");

        decision = scheduler.planMeasured(
                NOW, NOW + 6_500_001L, SOURCE, MAX_AGE, costs, 2_000_000L, 2_000_000L);
        check(!decision.syntheticAllowed(),
                "aggregate plan must reject a deadline one nanosecond too early");
    }

    private static void preparedPolicyRequiresSeparateMeasuredCosts() {
        EngineGpuStageCostModel model = new EngineGpuStageCostModel();
        model.configure(1920, 1080, 0, 1L);
        EngineDeadlineScheduler scheduler = new EngineDeadlineScheduler();
        record(model, EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, 8_000_000L);
        record(model, EngineGpuStageCostModel.CONSISTENCY, 2_000_000L);
        record(model, EngineGpuStageCostModel.RECONSTRUCTION, 4_000_000L);
        EngineDeadlineScheduler.Decision d = scheduler.planPreparedMeasured(NOW, NOW + 30_000_000L,
                SOURCE, MAX_AGE, model.estimate(), 1_000_000L, 1_000_000L, 0L);
        check(!d.syntheticAllowed() && d.reason() == EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP,
                "full-pair measurements cannot authorize the prepared policy");
        record(model, EngineGpuStageCostModel.PREPARED_RECONSTRUCTION, 2_000_000L);
        d = scheduler.planPreparedMeasured(NOW, NOW + 4_500_000L,
                SOURCE, MAX_AGE, model.estimate(), 1_000_000L, 1_000_000L, 0L);
        check(d.syntheticAllowed() && !d.runConsistency() && !d.runFineRefinement()
                        && !d.runHoleFill() && d.estimatedWorkNanos() == 2_500_000L
                        && d.workDeadlineNanos() == NOW + 2_500_000L && d.slackNanos() == 0L,
                "exact prepared-work deadline and two reserves");
        d = scheduler.planPreparedMeasured(NOW, NOW + 4_499_999L,
                SOURCE, MAX_AGE, model.estimate(), 1_000_000L, 1_000_000L, 0L);
        check(!d.syntheticAllowed() && d.reason() == EngineDeadlineScheduler.Reason.MANDATORY_WORK_EXCEEDS_BUDGET,
                "one nanosecond short rejects prepared work");
        d = scheduler.planPreparedMeasured(NOW, NOW + 30_000_000L,
                NOW-MAX_AGE-1L, MAX_AGE, model.estimate(), 1L, 1L, 0L);
        check(!d.syntheticAllowed() && d.reason() == EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD,
                "prepared state does not exempt stale sources");
        d = scheduler.planPreparedMeasured(NOW, NOW, SOURCE, MAX_AGE, model.estimate(), 1L, 1L, 0L);
        check(!d.syntheticAllowed() && d.reason() == EngineDeadlineScheduler.Reason.DEADLINE_EXPIRED,
                "prepared state does not exempt expired deadlines");
        d = scheduler.planPreparedMeasured(NOW, Long.MAX_VALUE, SOURCE, MAX_AGE,
                model.estimate(), Long.MAX_VALUE, Long.MAX_VALUE, 0L);
        check(!d.syntheticAllowed(), "prepared reserves cannot overflow into admission");
        d = scheduler.planPreparedMeasured(NOW, NOW + 30_000_000L,
                SOURCE, MAX_AGE, model.estimate(), 1L, 1L, -1L);
        check(!d.syntheticAllowed() && d.reason() == EngineDeadlineScheduler.Reason.QUEUE_DEBT_UNKNOWN,
                "unknown predecessor queue debt fails closed");
        d = scheduler.planPreparedMeasured(NOW, NOW + 7_500_000L,
                SOURCE, MAX_AGE, model.estimate(), 1_000_000L, 1_000_000L, 3_000_000L);
        check(d.syntheticAllowed() && d.slackNanos() == 0L,
                "exact budget includes preceding GPU queue debt");
        d = scheduler.planPreparedMeasured(NOW, NOW + 7_499_999L,
                SOURCE, MAX_AGE, model.estimate(), 1_000_000L, 1_000_000L, 3_000_000L);
        check(!d.syntheticAllowed(), "queue debt one nanosecond over budget rejects");
        d = scheduler.planPreparedMeasured(NOW, Long.MAX_VALUE,
                SOURCE, MAX_AGE, model.estimate(), 1L, 1L, Long.MAX_VALUE);
        check(!d.syntheticAllowed(), "queue debt cannot overflow into admission");
        model.recordGpuDurationNanos(EngineGpuStageCostModel.PREPARED_RECONSTRUCTION, 0L, true);
        d = scheduler.planPreparedMeasured(NOW, NOW+30_000_000L, SOURCE, MAX_AGE,
                model.estimate(), 1L, 1L, 0L);
        check(!d.syntheticAllowed(), "disjoint invalidates prepared readiness");
        for (int i=0;i<EngineGpuStageCostModel.MIN_SAMPLES;i++)
            model.recordAggregatePipelineDurationNanos(2_000_000L);
        d = scheduler.planPreparedMeasured(NOW, NOW+30_000_000L, SOURCE, MAX_AGE,
                model.estimate(), 1L, 1L, 0L);
        check(!d.syntheticAllowed(), "aggregate fallback cannot guess prepared reconstruction cost");
    }

    private static void record(EngineGpuStageCostModel model, int stage, long nanos) {
        for (int i = 0; i < EngineGpuStageCostModel.MIN_SAMPLES; i++) {
            model.recordGpuDurationNanos(stage, nanos, false);
        }
    }

    private static EngineDeadlineScheduler.Decision plan(EngineDeadlineScheduler scheduler,
            long deadline, long flow, long consistency, long reconstruction,
            long fine, long holeFill, long reserve) {
        return scheduler.plan(NOW, deadline, SOURCE, MAX_AGE, flow, consistency,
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
