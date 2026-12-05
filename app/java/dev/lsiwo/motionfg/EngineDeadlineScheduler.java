package dev.lsiwo.motionfg;

/**
 * Deadline gate for the experimental 1.4.0 frame-generation pipeline.
 *
 * The scheduler performs no rendering, waiting, GL calls or queue operations.
 * Its frame-age input is the CPU time immediately after queuing the external-to-color copy draw,
 * not producer time or GPU copy completion.
 * It admits synthetic output only when the mandatory bidirectional coarse-flow, consistency,
 * reconstruction and presentation-reserve costs fit before the absolute deadline.
 * Fine refinement and hole filling are shed first. The instance is render-thread
 * confined and reuses one Decision object to avoid per-frame allocation.
 */
final class EngineDeadlineScheduler {
    enum Reason {
        READY,
        COST_MODEL_WARMING_UP,
        DEADLINE_EXPIRED,
        INVALID_FRAME_COPY_SUBMIT_TIME,
        FRAME_COPY_SUBMIT_TOO_OLD,
        MANDATORY_WORK_EXCEEDS_BUDGET
    }

    static final class Decision {
        private boolean syntheticAllowed;
        private boolean runConsistency;
        private boolean runFineRefinement;
        private boolean runHoleFill;
        private Reason reason;
        private long workDeadlineNanos;
        private long estimatedWorkNanos;
        private long slackNanos;

        boolean syntheticAllowed() { return syntheticAllowed; }
        boolean runConsistency() { return runConsistency; }
        boolean runFineRefinement() { return runFineRefinement; }
        boolean runHoleFill() { return runHoleFill; }
        Reason reason() { return reason; }
        long workDeadlineNanos() { return workDeadlineNanos; }
        long estimatedWorkNanos() { return estimatedWorkNanos; }
        long slackNanos() { return slackNanos; }
    }

    private final Decision decision = new Decision();

    /**
     * Plans from completed GPU timing estimates. CPU command-submission reserve
     * and presentation reserve are separate from GPU pass durations. The cost
     * model must be warmed up for every mandatory stage; otherwise fail closed.
     */
    Decision planMeasured(long nowNanos, long presentationDeadlineNanos,
            long frameCopySubmitNanos, long maxSourceAgeNanos,
            EngineGpuStageCostModel.Estimate costs,
            long cpuSubmissionReserveNanos, long presentationReserveNanos) {
        clearDecision();
        if (costs == null || !costs.ready()) {
            decision.reason = Reason.COST_MODEL_WARMING_UP;
            return decision;
        }
        if (cpuSubmissionReserveNanos <= 0L || presentationReserveNanos <= 0L) {
            throw new IllegalArgumentException("CPU submission and presentation reserves must be positive");
        }
        long reserve = saturatingAdd(cpuSubmissionReserveNanos, presentationReserveNanos);
        if (costs.aggregateFallback()) {
            // The aggregate sample covers the full flow + consistency + reconstruction
            // chain through completion. Positive one-nanosecond sentinels keep the
            // shared mandatory-stage validator conservative.
            return plan(nowNanos, presentationDeadlineNanos, frameCopySubmitNanos,
                    maxSourceAgeNanos, costs.aggregatePipelineNanos(), 1L, 1L,
                    0L, 0L, reserve);
        }
        return plan(nowNanos, presentationDeadlineNanos, frameCopySubmitNanos, maxSourceAgeNanos,
                costs.flowNanos(), costs.consistencyNanos(), costs.reconstructionNanos(),
                costs.fineNanos(), costs.holeFillNanos(), reserve);
    }

    /**
     * All times are in the same monotonic nanosecond clock domain.
     * Mandatory estimates must be positive; optional pass estimates may be zero
     * to express that the pass is unavailable or deliberately disabled.
     */
    Decision plan(long nowNanos, long presentationDeadlineNanos,
            long frameCopySubmitNanos, long maxSourceAgeNanos,
            long bidirectionalFlowEstimateNanos, long consistencyEstimateNanos,
            long reconstructionEstimateNanos, long fineEstimateNanos,
            long holeFillEstimateNanos, long presentationReserveNanos) {
        clearDecision();
        validate(nowNanos, maxSourceAgeNanos, bidirectionalFlowEstimateNanos,
                consistencyEstimateNanos, reconstructionEstimateNanos,
                fineEstimateNanos, holeFillEstimateNanos, presentationReserveNanos);

        if (frameCopySubmitNanos <= 0L || frameCopySubmitNanos > nowNanos) {
            decision.reason = Reason.INVALID_FRAME_COPY_SUBMIT_TIME;
            return decision;
        }
        if (presentationDeadlineNanos <= nowNanos) {
            decision.reason = Reason.DEADLINE_EXPIRED;
            return decision;
        }
        long copySubmitAge = nowNanos - frameCopySubmitNanos;
        if (copySubmitAge > maxSourceAgeNanos) {
            decision.reason = Reason.FRAME_COPY_SUBMIT_TOO_OLD;
            return decision;
        }

        long available = presentationDeadlineNanos - nowNanos;
        long mandatory = saturatingAdd(bidirectionalFlowEstimateNanos,
                saturatingAdd(consistencyEstimateNanos,
                        saturatingAdd(reconstructionEstimateNanos, presentationReserveNanos)));
        if (mandatory > available) {
            decision.reason = Reason.MANDATORY_WORK_EXCEEDS_BUDGET;
            return decision;
        }

        long remaining = available - mandatory;
        long work = bidirectionalFlowEstimateNanos + consistencyEstimateNanos + reconstructionEstimateNanos;
        decision.runConsistency = true;

        if (fineEstimateNanos > 0L && fineEstimateNanos <= remaining) {
            decision.runFineRefinement = true;
            remaining -= fineEstimateNanos;
            work += fineEstimateNanos;
        }
        if (holeFillEstimateNanos > 0L && holeFillEstimateNanos <= remaining) {
            decision.runHoleFill = true;
            remaining -= holeFillEstimateNanos;
            work += holeFillEstimateNanos;
        }

        decision.syntheticAllowed = true;
        decision.reason = Reason.READY;
        decision.workDeadlineNanos = presentationDeadlineNanos - presentationReserveNanos;
        decision.estimatedWorkNanos = work;
        decision.slackNanos = remaining;
        return decision;
    }

    private void clearDecision() {
        decision.syntheticAllowed = false;
        decision.runConsistency = false;
        decision.runFineRefinement = false;
        decision.runHoleFill = false;
        decision.reason = Reason.MANDATORY_WORK_EXCEEDS_BUDGET;
        decision.workDeadlineNanos = 0L;
        decision.estimatedWorkNanos = 0L;
        decision.slackNanos = 0L;
    }

    private static void validate(long nowNanos, long maxSourceAgeNanos,
            long bidirectionalFlowEstimateNanos, long consistencyEstimateNanos,
            long reconstructionEstimateNanos, long fineEstimateNanos,
            long holeFillEstimateNanos, long presentationReserveNanos) {
        if (nowNanos <= 0L || maxSourceAgeNanos <= 0L
                || bidirectionalFlowEstimateNanos <= 0L || consistencyEstimateNanos <= 0L
                || reconstructionEstimateNanos <= 0L || presentationReserveNanos <= 0L
                || fineEstimateNanos < 0L || holeFillEstimateNanos < 0L) {
            throw new IllegalArgumentException("Invalid deadline or stage-cost estimate");
        }
    }

    private static long saturatingAdd(long a, long b) {
        if (b > 0L && a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        return a + b;
    }
}
