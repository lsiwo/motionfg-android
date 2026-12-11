package dev.lsiwo.motionfg;

/**
 * Bounded, allocation-free per-sample pipeline telemetry.
 *
 * All methods are called from MotionEngine's GPU HandlerThread. Durations are
 * CPU wall-time around a call/submission unless the stage is GPU_COMPLETION,
 * which is the existing submit-to-fence interval, and GPU_PENDING_AGE, the
 * observed age of the oldest outstanding render fence. This class never waits for
 * GL and never changes scheduling or quality policy.
 */
final class RenderPipelineProfiler {
    /** Allocation-free event counts, drained by the existing five-second heartbeat. */
    static final class Engine14Window {
        private static final EngineDeadlineScheduler.Reason[] REASONS =
                EngineDeadlineScheduler.Reason.values();
        private final long[] fallback = new long[REASONS.length];
        private long warmupSubmitted, warmupDeferred, syntheticDraws, reusedDraws, latePresent;

        void recordWarmup(boolean submitted) {
            if (submitted) warmupSubmitted = saturatingAdd(warmupSubmitted, 1L);
            else warmupDeferred = saturatingAdd(warmupDeferred, 1L);
        }

        void recordFallback(EngineDeadlineScheduler.Reason reason) {
            if (reason == null || reason == EngineDeadlineScheduler.Reason.READY) return;
            int index = reason.ordinal();
            fallback[index] = saturatingAdd(fallback[index], 1L);
        }

        void recordDraw(boolean reused) {
            syntheticDraws = saturatingAdd(syntheticDraws, 1L);
            if (reused) reusedDraws = saturatingAdd(reusedDraws, 1L);
        }

        void recordLatePresent() { latePresent = saturatingAdd(latePresent, 1L); }

        String drainSummary() {
            boolean hasEvents = warmupSubmitted != 0L || warmupDeferred != 0L
                    || syntheticDraws != 0L || latePresent != 0L;
            for (long count : fallback) hasEvents |= count != 0L;
            if (!hasEvents) return null;
            StringBuilder output = new StringBuilder("engine14Diag{warmSubmit=")
                    .append(warmupSubmitted).append(",warmDeferred=").append(warmupDeferred)
                    .append(",syntheticDraw=").append(syntheticDraws)
                    .append(",reuse=").append(reusedDraws).append(",latePresent=").append(latePresent);
            for (int i = 0; i < fallback.length; i++) {
                if (fallback[i] != 0L) {
                    output.append(',').append(REASONS[i].name()).append('=').append(fallback[i]);
                    fallback[i] = 0L;
                }
            }
            warmupSubmitted = warmupDeferred = syntheticDraws = reusedDraws = latePresent = 0L;
            return output.append('}').toString();
        }
    }

    static final int CAPTURE_LATCH = 0;
    static final int PROBE_SUBMIT = 1;
    static final int CAPTURE_SUBMIT = 2;
    static final int LUMA_PREFETCH = 3;
    static final int FLOW_ESTIMATE = 4;
    static final int RENDER_SUBMIT = 5;
    static final int STAGE_COPY_SUBMIT = 6;
    static final int SWAP_CALL = 7;
    static final int FENCE_POLL = 8;
    static final int DRAW_TICK = 9;
    static final int SCHEDULER_LATENESS = 10;
    static final int GPU_COMPLETION = 11;
    static final int FLOW_COARSE_SUBMIT = 12;
    static final int SCENE_CUT_SUBMIT = 13;
    static final int FLOW_FINE_SUBMIT = 14;
    static final int MOTION_VALIDATE_SUBMIT = 15;
    static final int WARP_SUBMIT = 16;
    static final int VSYNC_DISPATCH = 17;
    static final int VSYNC_PERIOD = 18;
    static final int PRESENT_INTERVAL = 19;
    static final int GPU_PENDING_AGE = 20;
    private static final int STAGE_COUNT = 21;

    private static final long[] BUCKET_LIMITS_NS = {
            250_000L, 500_000L, 1_000_000L, 2_000_000L,
            4_000_000L, 8_000_000L, 16_000_000L,
            32_000_000L, 64_000_000L, 128_000_000L, 256_000_000L, 512_000_000L
    };
    private static final String[] STAGE_NAMES = {
            "latch", "probe", "capture", "lumaPrefetch", "flowEstimate", "render",
            "stageCopy", "swap", "fencePoll", "tick", "late", "gpuComplete",
            "flowCoarse", "sceneCut", "flowFine", "motionValidate", "warpSubmit",
            "vsyncDispatch", "vsyncPeriod", "presentInterval", "gpuPendingAge"
    };
    private static final String[] P95_LIMITS = {
            "<=0.25", "<=0.5", "<=1", "<=2", "<=4", "<=8", "<=16", ">16"
    };

    private final long[] counts = new long[STAGE_COUNT];
    private final long[] totalNs = new long[STAGE_COUNT];
    private final long[] maxNs = new long[STAGE_COUNT];
    private final long[][] histogram = new long[STAGE_COUNT][BUCKET_LIMITS_NS.length + 1];
    private long missedDeadlines;
    private long replacedSourceFrames;
    private int maxPendingFences;
    static final int FRAME_SOURCE = 0, FRAME_EXPERIMENTAL = 1, FRAME_LEGACY = 2, FRAME_FALLBACK = 3;
    private final long[] frameSubmissions = new long[4], frameSwaps = new long[4];
    private long stageReplacements, stageDiscards, failedSwaps;
    private final long[] frameGpuSignalled = new long[4], frameGpuUncertain = new long[4];

    /** Exceptional finish fallback is deliberately not a trustworthy fence sample. */
    void recordFrameGpuCompletion(int kind, boolean signalled) {
        incrementFrameKind(signalled ? frameGpuSignalled : frameGpuUncertain, kind);
    }

    void recordFrameSubmission(int kind) { incrementFrameKind(frameSubmissions, kind); }
    void recordFrameSwap(int kind) { incrementFrameKind(frameSwaps, kind); }
    void recordStageReplacement() { stageReplacements = saturatingAdd(stageReplacements, 1L); }
    void recordStageDiscard() { stageDiscards = saturatingAdd(stageDiscards, 1L); }
    void recordSwapFailure() { failedSwaps = saturatingAdd(failedSwaps, 1L); }
    private static void incrementFrameKind(long[] counts, int kind) {
        if (kind >= 0 && kind < counts.length) counts[kind] = saturatingAdd(counts[kind], 1L);
    }

    /** Zero is an absent/invalid timestamp. Only positive monotonic deltas count.
     * Never treat an empty set of tracked fences as proof that the GPU is idle. */
    static long oldestPendingAgeNs(long nowNs, long firstNs, long secondNs) {
        if (nowNs <= 0L) return 0L;
        long first = firstNs > 0L && firstNs < nowNs ? nowNs - firstNs : 0L;
        long second = secondNs > 0L && secondNs < nowNs ? nowNs - secondNs : 0L;
        return Math.max(first, second);
    }

    /** Records a positive duration or observed age; invalid or zero values are ignored. */
    void recordNs(int stage, long durationNs) {
        if (stage < 0 || stage >= STAGE_COUNT || durationNs <= 0L) return;
        counts[stage] = saturatingAdd(counts[stage], 1L);
        totalNs[stage] = saturatingAdd(totalNs[stage], durationNs);
        if (durationNs > maxNs[stage]) maxNs[stage] = durationNs;
        int bucket = 0;
        while (bucket < BUCKET_LIMITS_NS.length && durationNs > BUCKET_LIMITS_NS[bucket]) bucket++;
        histogram[stage][bucket] = saturatingAdd(histogram[stage][bucket], 1L);
    }

    void recordMillis(int stage, float durationMs) {
        if (!Float.isFinite(durationMs) || durationMs <= 0f) return;
        double ns = durationMs * 1_000_000d;
        if (ns <= Long.MAX_VALUE) recordNs(stage, Math.round(ns));
    }

    void recordPressure(long missed, long replaced) {
        if (missed > 0L) missedDeadlines = saturatingAdd(missedDeadlines, missed);
        if (replaced > 0L) replacedSourceFrames = saturatingAdd(replacedSourceFrames, replaced);
    }

    void recordPendingFences(int pending) {
        if (pending > maxPendingFences) maxPendingFences = pending;
    }

    /** Builds one compact interval summary and resets the bounded counters. */
    String drainSummary() {
        StringBuilder out = new StringBuilder(320);
        boolean hasStage = false;
        for (int stage = 0; stage < STAGE_COUNT; stage++) {
            if (counts[stage] == 0L) continue;
            if (hasStage) out.append(' ');
            appendStage(out, stage);
            hasStage = true;
        }
        if (missedDeadlines != 0L || replacedSourceFrames != 0L || maxPendingFences != 0) {
            if (hasStage) out.append(' ');
            out.append("pressure{missed=").append(missedDeadlines)
                    .append(",replaced=").append(replacedSourceFrames)
                    .append(",fencesMax=").append(maxPendingFences).append('}');
            hasStage = true;
        }
        boolean hasFrames = stageReplacements != 0L || stageDiscards != 0L || failedSwaps != 0L;
        for (int i = 0; i < frameSubmissions.length; i++) {
            hasFrames |= frameSubmissions[i] != 0L || frameSwaps[i] != 0L;
        }
        if (hasFrames) {
            if (hasStage) out.append(' ');
            out.append("framePaths{sub=");
            appendFrameCounts(out, frameSubmissions);
            out.append(",swap=");
            appendFrameCounts(out, frameSwaps);
            out.append(",stageReplaced=").append(stageReplacements)
                    .append(",stageDiscarded=").append(stageDiscards)
                    .append(",swapFailed=").append(failedSwaps).append('}');
            hasStage = true;
        }
        boolean hasGpu = false;
        for (int i = 0; i < frameGpuSignalled.length; i++) {
            hasGpu |= frameGpuSignalled[i] != 0L || frameGpuUncertain[i] != 0L;
        }
        if (hasGpu) {
            if (hasStage) out.append(' ');
            out.append("frameGpu{signalled=");
            appendFrameCounts(out, frameGpuSignalled);
            out.append(",uncertain=");
            appendFrameCounts(out, frameGpuUncertain);
            out.append('}');
            hasStage = true;
        }
        reset();
        return hasStage ? out.toString() : null;
    }

    private static void appendFrameCounts(StringBuilder out, long[] values) {
        for (int i = 0; i < values.length; i++) {
            if (i != 0) out.append(':');
            out.append(values[i]);
        }
    }

    private void appendStage(StringBuilder out, int stage) {
        long count = counts[stage];
        out.append(STAGE_NAMES[stage]).append("{n=").append(count)
                .append(",avg=");
        appendMs(out, totalNs[stage] / count);
        out.append(",p95=").append(p95Limit(stage)).append("ms,max=");
        appendMs(out, maxNs[stage]);
        // Preserve the legacy coarse p95 field for historical comparisons.
        // Emit the bounded extended histogram only once per five-second window.
        out.append("ms,hist=");
        for (int i = 0; i < histogram[stage].length; i++) {
            if (i != 0) out.append(':');
            out.append(histogram[stage][i]);
        }
        out.append('}');
    }

    private String p95Limit(int stage) {
        long count = counts[stage];
        long target = count - count / 20L; // ceil(0.95 * count), without overflow
        long cumulative = 0L;
        for (int i = 0; i < histogram[stage].length; i++) {
            cumulative = saturatingAdd(cumulative, histogram[stage][i]);
            if (cumulative >= target) return P95_LIMITS[Math.min(i, P95_LIMITS.length - 1)];
        }
        return P95_LIMITS[P95_LIMITS.length - 1];
    }

    private static void appendMs(StringBuilder out, long ns) {
        long tenths = ns / 100_000L;
        out.append(tenths / 10L).append('.').append(tenths % 10L);
    }

    private void reset() {
        for (int i = 0; i < STAGE_COUNT; i++) {
            counts[i] = totalNs[i] = maxNs[i] = 0L;
            for (int bucket = 0; bucket < histogram[i].length; bucket++) histogram[i][bucket] = 0L;
        }
        missedDeadlines = replacedSourceFrames = 0L;
        maxPendingFences = 0;
        for (int i = 0; i < frameSubmissions.length; i++) frameSubmissions[i] = frameSwaps[i] = 0L;
        stageReplacements = stageDiscards = failedSwaps = 0L;
        for (int i = 0; i < frameGpuSignalled.length; i++) frameGpuSignalled[i] = frameGpuUncertain[i] = 0L;
    }

    private static long saturatingAdd(long a, long b) {
        if (b > 0L && a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        return a + b;
    }
}
