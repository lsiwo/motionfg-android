package dev.lsiwo.motionfg;

/** Worker-side admission for optional inference. No GL calls, waiting or queue.
 * Approval and measured costs must come from the caller, not from the model.
 * All timestamps share a monotonic clock domain. */
final class EngineInferenceGate {
    enum Reason { READY, UNAPPROVED, UNAVAILABLE, INVALID, STALE, DEADLINE, BUDGET, BAD_OUTPUT, LOW_CONFIDENCE }
    private EngineInferenceGate() {}

    static Reason before(boolean approved, boolean available, long generation, long sequence,
            long currentGeneration, long currentSequence, long source, long now, long deadline,
            long maxAge, long preprocess, long inference, long postprocess, long reserve) {
        if (!approved) return Reason.UNAPPROVED;
        if (!available) return Reason.UNAVAILABLE;
        if (generation < 0 || sequence < 0 || currentGeneration < 0 || currentSequence < 0
                || source < 0 || now < source || maxAge <= 0 || preprocess <= 0
                || inference <= 0 || postprocess <= 0 || reserve <= 0) return Reason.INVALID;
        if (generation != currentGeneration || sequence != currentSequence || now-source > maxAge)
            return Reason.STALE;
        if (deadline <= now) return Reason.DEADLINE;
        long left = deadline-now;
        // Subtract only checked positive costs; no temporary array and no sum overflow.
        if (preprocess > left) return Reason.BUDGET;
        left -= preprocess;
        if (inference > left) return Reason.BUDGET;
        left -= inference;
        if (postprocess > left) return Reason.BUDGET;
        left -= postprocess;
        if (reserve > left) return Reason.BUDGET;
        return Reason.READY;
    }

    /** Check again at completion AND immediately before presentation. A successful
     * inference is not permission to display a stale or malformed result. */
    static Reason after(long generation, long sequence, long currentGeneration, long currentSequence,
            long source, long started, long now, long deadline, long maxAge, long reserve,
            boolean outputValid) {
        if (generation < 0 || sequence < 0 || currentGeneration < 0 || currentSequence < 0
                || source < 0 || started < source || now < started || maxAge <= 0 || reserve <= 0)
            return Reason.INVALID;
        if (generation != currentGeneration || sequence != currentSequence || now-source > maxAge)
            return Reason.STALE;
        if (deadline <= now || reserve > deadline-now) return Reason.DEADLINE;
        return outputValid ? Reason.READY : Reason.BAD_OUTPUT;
    }
}
