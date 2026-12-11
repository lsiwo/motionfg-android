package dev.lsiwo.motionfg;

/**
 * Deadline gate for the experimental 1.4.0 frame-generation pipeline.
 *
 * The scheduler performs no rendering, waiting, GL calls or queue operations.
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
        INVALID_SOURCE_TIMESTAMP,
        SOURCE_TOO_OLD,
        MANDATORY_WORK_EXCEEDS_BUDGET,
        QUEUE_DEBT_UNKNOWN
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

    /** Final CPU-side admission immediately before drawing a synthetic texture.
     * Preparation and framebuffer binding may consume the remaining reserve
     * after pipeline admission. This is not a GPU-completion/scanout guarantee.
     * Reject invalid clock domains before subtraction, including future sources.
     */
    static boolean presentationStillAdmissible(long nowNanos, long presentationDeadlineNanos,
            long oldestSourceTimestampNanos, long maxSourceAgeNanos, long presentationReserveNanos) {
        return nowNanos > 0L && oldestSourceTimestampNanos > 0L
                && oldestSourceTimestampNanos <= nowNanos && maxSourceAgeNanos > 0L
                && presentationReserveNanos > 0L && presentationDeadlineNanos > nowNanos
                && nowNanos - oldestSourceTimestampNanos <= maxSourceAgeNanos
                && presentationDeadlineNanos - nowNanos >= presentationReserveNanos;
    }

    /**
     * Plans from completed GPU timing estimates. CPU command-submission reserve
     * and presentation reserve are separate from GPU pass durations. The cost
     * model must be warmed up for every mandatory stage; otherwise fail closed.
     */
    Decision planMeasured(long nowNanos, long presentationDeadlineNanos,
            long sourceTimestampNanos, long maxSourceAgeNanos,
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
            return plan(nowNanos, presentationDeadlineNanos, sourceTimestampNanos,
                    maxSourceAgeNanos, costs.aggregatePipelineNanos(), 1L, 1L,
                    0L, 0L, reserve);
        }
        return plan(nowNanos, presentationDeadlineNanos, sourceTimestampNanos, maxSourceAgeNanos,
                costs.flowNanos(), costs.consistencyNanos(), costs.reconstructionNanos(),
                costs.fineNanos(), costs.holeFillNanos(), reserve);
    }

    /**
     * Separate admission policy for an already verified retained pair. This is
     * not yet used by live rendering: the caller must additionally prove that
     * the pair is current, the timing configuration matches and preceding GPU
     * work is bounded by the supplied queue-debt estimate. A negative bound is
     * unknown; zero is allowed only with affirmative completion evidence, not
     * merely empty render-fence slots. Aggregate-only drivers retain the
     * complete-chain policy; no guessed reconstruction duration is admitted.
     */
    Decision planPreparedMeasured(long nowNanos, long presentationDeadlineNanos,
            long sourceTimestampNanos, long maxSourceAgeNanos,
            EngineGpuStageCostModel.Estimate costs,
            long cpuSubmissionReserveNanos, long presentationReserveNanos,
            long precedingGpuDebtBoundNanos) {
        clearDecision();
        if (costs == null || !costs.ready() || costs.aggregateFallback()
                || costs.preparedReconstructionNanos() <= 0L) {
            decision.reason = Reason.COST_MODEL_WARMING_UP;
            return decision;
        }
        if (nowNanos <= 0L || maxSourceAgeNanos <= 0L
                || cpuSubmissionReserveNanos <= 0L || presentationReserveNanos <= 0L) {
            throw new IllegalArgumentException("Invalid prepared-pair timing or reserve");
        }
        if (sourceTimestampNanos <= 0L || sourceTimestampNanos > nowNanos) {
            decision.reason = Reason.INVALID_SOURCE_TIMESTAMP;
            return decision;
        }
        if (presentationDeadlineNanos <= nowNanos) {
            decision.reason = Reason.DEADLINE_EXPIRED;
            return decision;
        }
        if (nowNanos - sourceTimestampNanos > maxSourceAgeNanos) {
            decision.reason = Reason.SOURCE_TOO_OLD;
            return decision;
        }
        if (precedingGpuDebtBoundNanos < 0L) {
            decision.reason = Reason.QUEUE_DEBT_UNKNOWN;
            return decision;
        }
        long remaining = presentationDeadlineNanos - nowNanos;
        if (precedingGpuDebtBoundNanos > remaining) return decision;
        remaining -= precedingGpuDebtBoundNanos;
        if (cpuSubmissionReserveNanos > remaining) return decision;
        remaining -= cpuSubmissionReserveNanos;
        if (presentationReserveNanos > remaining) return decision;
        remaining -= presentationReserveNanos;
        long work = costs.preparedReconstructionNanos();
        if (work > remaining) return decision;
        decision.syntheticAllowed = true;
        decision.reason = Reason.READY;
        decision.workDeadlineNanos = presentationDeadlineNanos
                - presentationReserveNanos - cpuSubmissionReserveNanos;
        decision.estimatedWorkNanos = work;
        decision.slackNanos = remaining - work;
        return decision;
    }

    /**
     * All times are in the same monotonic nanosecond clock domain.
     * Mandatory estimates must be positive; optional pass estimates may be zero
     * to express that the pass is unavailable or deliberately disabled.
     */
    Decision plan(long nowNanos, long presentationDeadlineNanos,
            long sourceTimestampNanos, long maxSourceAgeNanos,
            long bidirectionalFlowEstimateNanos, long consistencyEstimateNanos,
            long reconstructionEstimateNanos, long fineEstimateNanos,
            long holeFillEstimateNanos, long presentationReserveNanos) {
        clearDecision();
        validate(nowNanos, maxSourceAgeNanos, bidirectionalFlowEstimateNanos,
                consistencyEstimateNanos, reconstructionEstimateNanos,
                fineEstimateNanos, holeFillEstimateNanos, presentationReserveNanos);

        if (sourceTimestampNanos <= 0L || sourceTimestampNanos > nowNanos) {
            decision.reason = Reason.INVALID_SOURCE_TIMESTAMP;
            return decision;
        }
        if (presentationDeadlineNanos <= nowNanos) {
            decision.reason = Reason.DEADLINE_EXPIRED;
            return decision;
        }
        long sourceAge = nowNanos - sourceTimestampNanos;
        if (sourceAge > maxSourceAgeNanos) {
            decision.reason = Reason.SOURCE_TOO_OLD;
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
