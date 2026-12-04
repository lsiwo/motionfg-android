package dev.lsiwo.motionfg;

/** Correctness tests for rolling, disjoint-safe GPU stage-cost estimation. */
final class EngineGpuStageCostModelTest {
    public static void main(String[] args) {
        modelMustWarmUpBeforeAllowingSyntheticWork();
        estimatesUseP95PlusHeadroom();
        optionalStagesMayRemainUnavailable();
        aggregateCalibrationIsAvailableWithoutPerPassTimers();
        rollingWindowMustReplaceOldSamples();
        disjointSamplesMustResetEveryStage();
        configurationAndContextChangesMustReset();
        invalidMeasurementsMustNotPoisonTheModel();
        oversizedGpuStallMustInvalidateAllStageEstimates();
        estimateObjectMustBeReused();
        estimateMustRecomputeOnlyAfterNewSamples();
        System.out.println("EngineGpuStageCostModel tests passed.");
    }

    private static void modelMustWarmUpBeforeAllowingSyntheticWork() {
        EngineGpuStageCostModel model = configured();
        recordMandatory(model, 1_000_000L, EngineGpuStageCostModel.MIN_SAMPLES - 1);
        EngineGpuStageCostModel.Estimate estimate = model.estimate();
        check(estimate.status() == EngineGpuStageCostModel.Status.WARMING_UP && !estimate.ready(),
                "fewer than the minimum samples must not authorize synthetic output");
        recordMandatory(model, 1_000_000L, 1);
        check(model.estimate().ready(), "all mandatory stages become ready after warmup");
    }

    private static void estimatesUseP95PlusHeadroom() {
        EngineGpuStageCostModel model = configured();
        for (int i = 1; i <= EngineGpuStageCostModel.WINDOW_SIZE; i++) {
            model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, i * 1_000_000L, false);
            model.recordGpuDurationNanos(EngineGpuStageCostModel.CONSISTENCY, 2_000_000L, false);
            model.recordGpuDurationNanos(EngineGpuStageCostModel.RECONSTRUCTION, 4_000_000L, false);
        }
        EngineGpuStageCostModel.Estimate estimate = model.estimate();
        check(estimate.ready(), "mandatory windows are warm");
        check(estimate.flowNanos() == 37_500_000L, "P95 30 ms must include 25 percent headroom");
        check(estimate.consistencyNanos() == 2_500_000L, "2 ms receives 25 percent headroom");
        check(estimate.reconstructionNanos() == 5_000_000L, "4 ms receives 25 percent headroom");
    }

    private static void optionalStagesMayRemainUnavailable() {
        EngineGpuStageCostModel model = configured();
        recordMandatory(model, 1_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        EngineGpuStageCostModel.Estimate estimate = model.estimate();
        check(estimate.ready(), "optional stages must not block mandatory readiness");
        check(estimate.fineNanos() == 0L && estimate.holeFillNanos() == 0L,
                "unmeasured optional passes must be disabled, not guessed");
        for (int i = 0; i < EngineGpuStageCostModel.MIN_SAMPLES; i++)
            model.recordGpuDurationNanos(EngineGpuStageCostModel.FINE_REFINEMENT, 3_000_000L, false);
        estimate = model.estimate();
        check(estimate.fineNanos() > 0L && estimate.holeFillNanos() == 0L,
                "only a warmed optional stage receives a nonzero estimate");
    }

    private static void aggregateCalibrationIsAvailableWithoutPerPassTimers() {
        EngineGpuStageCostModel model = configured();
        for (int i = 0; i < EngineGpuStageCostModel.MIN_SAMPLES; i++) {
            model.recordAggregatePipelineDurationNanos(2_000_000L);
        }
        EngineGpuStageCostModel.Estimate estimate = model.estimate();
        check(estimate.ready() && estimate.aggregateFallback(),
                "aggregate warm-up should authorize only the complete measured pipeline");
        check(estimate.aggregateSamples() == EngineGpuStageCostModel.MIN_SAMPLES,
                "aggregate readiness must report its own sample count");
        check(estimate.aggregatePipelineNanos() == 2_500_000L,
                "aggregate p95 must include 25 percent headroom");
        check(estimate.flowNanos() == 0L && estimate.consistencyNanos() == 0L
                        && estimate.reconstructionNanos() == 0L,
                "aggregate calibration must not masquerade as per-pass measurements");

        recordMandatory(model, 1_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        estimate = model.estimate();
        check(estimate.ready() && !estimate.aggregateFallback(),
                "complete per-pass timing windows must take precedence over aggregate fallback");

        EngineGpuStageCostModel oversized = configured();
        oversized.recordAggregatePipelineDurationNanos(
                EngineGpuStageCostModel.MAX_SAMPLE_NANOS + 1L);
        check(!oversized.estimate().ready(),
                "an over-range aggregate measurement must not produce an optimistic estimate");
    }

    private static void rollingWindowMustReplaceOldSamples() {
        EngineGpuStageCostModel model = configured();
        for (int i = 0; i < EngineGpuStageCostModel.WINDOW_SIZE; i++)
            model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, 1_000_000L, false);
        for (int i = 0; i < EngineGpuStageCostModel.MIN_SAMPLES; i++)
            model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, 4_000_000L, false);
        recordStage(model, EngineGpuStageCostModel.CONSISTENCY, 1_000_000L);
        recordStage(model, EngineGpuStageCostModel.RECONSTRUCTION, 1_000_000L);
        check(model.estimate().flowNanos() == 5_000_000L,
                "rolling p95 must include recent high costs and exclude replaced old samples");
    }

    private static void disjointSamplesMustResetEveryStage() {
        EngineGpuStageCostModel model = configured();
        recordMandatory(model, 2_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        check(model.estimate().ready(), "model should be ready before a disjoint interval");
        model.recordGpuDurationNanos(EngineGpuStageCostModel.CONSISTENCY, 3_000_000L, true);
        check(model.estimate().status() == EngineGpuStageCostModel.Status.WARMING_UP,
                "disjoint timer state must invalidate the full timing window");
    }

    private static void configurationAndContextChangesMustReset() {
        EngineGpuStageCostModel model = configured();
        recordMandatory(model, 1_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        check(model.estimate().ready(), "model should be ready before reconfiguration");
        model.configure(1280, 720, 0, 1L);
        check(model.estimate().status() == EngineGpuStageCostModel.Status.WARMING_UP,
                "resolution change must invalidate old cost samples");
        recordMandatory(model, 1_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        model.configure(1280, 720, 0, 2L);
        check(model.estimate().status() == EngineGpuStageCostModel.Status.WARMING_UP,
                "EGL context generation change must invalidate old cost samples");
        expectFailure(() -> model.configure(0, 720, 0, 2L));
    }

    private static void invalidMeasurementsMustNotPoisonTheModel() {
        EngineGpuStageCostModel model = configured();
        model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, 0L, false);
        model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, -1L, false);
        recordMandatory(model, 1_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        check(model.estimate().ready(), "valid measurements must warm the model after zero/negative samples");
        expectFailure(() -> model.recordGpuDurationNanos(99, 1L, false));
    }


    private static void oversizedGpuStallMustInvalidateAllStageEstimates() {
        EngineGpuStageCostModel model = configured();
        recordMandatory(model, 2_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        check(model.estimate().ready(), "model should be ready before a severe GPU stall");

        model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW,
                EngineGpuStageCostModel.MAX_SAMPLE_NANOS + 1L, false);
        EngineGpuStageCostModel.Estimate estimate = model.estimate();
        check(estimate.status() == EngineGpuStageCostModel.Status.WARMING_UP && !estimate.ready(),
                "an over-range GPU duration must invalidate stale low estimates");
        check(estimate.flowSamples() == 0 && estimate.consistencySamples() == 0
                        && estimate.reconstructionSamples() == 0,
                "a severe stall must reset every mandatory stage window");
    }

    private static void estimateObjectMustBeReused() {
        EngineGpuStageCostModel model = configured();
        EngineGpuStageCostModel.Estimate first = model.estimate();
        check(first == model.estimate(), "estimate snapshot must not allocate per frame");
        model.invalidate();
        check(model.estimate().status() == EngineGpuStageCostModel.Status.UNCONFIGURED,
                "invalidated model must require a fresh configuration");
    }

    private static void estimateMustRecomputeOnlyAfterNewSamples() {
        EngineGpuStageCostModel model = configured();
        recordMandatory(model, 1_000_000L, EngineGpuStageCostModel.MIN_SAMPLES);
        EngineGpuStageCostModel.Estimate estimate = model.estimate();
        long firstFlowEstimate = estimate.flowNanos();
        check(estimate.ready() && firstFlowEstimate == 1_250_000L,
                "initial cached estimate must retain the conservative P95 headroom");

        for (int i = 0; i < 128; i++) {
            check(model.estimate() == estimate,
                    "unchanged timing windows must return the same cached estimate object");
            check(estimate.flowNanos() == firstFlowEstimate,
                    "repeated reads must not alter a cached estimate");
        }

        model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW,
                10_000_000L, false);
        check(model.estimate() == estimate,
                "new measurements must update the reusable estimate rather than allocate a snapshot");
        check(estimate.flowNanos() == 12_500_000L,
                "a newly completed high-cost sample must refresh the conservative estimate");

        model.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, 0L, false);
        check(model.estimate() == estimate && estimate.flowNanos() == 12_500_000L,
                "ignored zero-duration samples must not invalidate a valid cached estimate");

        model.recordGpuDurationNanos(EngineGpuStageCostModel.CONSISTENCY, 2_000_000L, true);
        check(model.estimate() == estimate
                        && estimate.status() == EngineGpuStageCostModel.Status.WARMING_UP
                        && estimate.flowNanos() == 0L,
                "a disjoint event must invalidate the cache and all measured stages");
    }

    private static EngineGpuStageCostModel configured() {
        EngineGpuStageCostModel model = new EngineGpuStageCostModel();
        model.configure(1920, 1080, 0, 1L);
        return model;
    }

    private static void recordMandatory(EngineGpuStageCostModel model, long duration, int count) {
        recordStage(model, EngineGpuStageCostModel.BIDIRECTIONAL_FLOW, duration, count);
        recordStage(model, EngineGpuStageCostModel.CONSISTENCY, duration, count);
        recordStage(model, EngineGpuStageCostModel.RECONSTRUCTION, duration, count);
    }

    private static void recordStage(EngineGpuStageCostModel model, int stage, long duration) {
        recordStage(model, stage, duration, EngineGpuStageCostModel.MIN_SAMPLES);
    }

    private static void recordStage(EngineGpuStageCostModel model, int stage, long duration, int count) {
        for (int i = 0; i < count; i++) model.recordGpuDurationNanos(stage, duration, false);
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Invalid cost-model input must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
