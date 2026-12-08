package dev.lsiwo.motionfg;

/**
 * Bounded rolling cost model for completed, per-pass GPU timer-query samples.
 *
 * Samples must be supplied only after a non-blocking query poll reports a valid
 * result and the timer-query disjoint flag is false. This class never polls GL,
 * waits for the GPU, or infers per-pass GPU time from CPU submission duration or
 * aggregate submit-to-fence latency. A configuration/context change invalidates
 * the window so stale timings cannot be reused at another resolution or context.
 * The instance is render-thread confined and reuses one Estimate object.
 */
final class EngineGpuStageCostModel {
    static final int BIDIRECTIONAL_FLOW = 0, CONSISTENCY = 1, RECONSTRUCTION = 2;
    static final int FINE_REFINEMENT = 3, HOLE_FILL = 4, PREPARED_RECONSTRUCTION = 5, STAGE_COUNT = 6;
    static final int WINDOW_SIZE = 31, MIN_SAMPLES = 8;
    static final long MAX_SAMPLE_NANOS = 500_000_000L;
    static final int HEADROOM_NUMERATOR = 5, HEADROOM_DENOMINATOR = 4;

    enum Status { UNCONFIGURED, WARMING_UP, READY }

    static final class Estimate {
        private Status status = Status.UNCONFIGURED;
        private boolean aggregateFallback;
        private long aggregatePipelineNanos;
        private int aggregateSamples;
        private long flowNanos, consistencyNanos, reconstructionNanos, fineNanos, holeFillNanos;
        private int flowSamples, consistencySamples, reconstructionSamples, fineSamples, holeFillSamples;
        private long preparedReconstructionNanos;
        private int preparedReconstructionSamples;
        Status status() { return status; }
        boolean ready() { return status == Status.READY; }
        boolean aggregateFallback() { return aggregateFallback; }
        long aggregatePipelineNanos() { return aggregatePipelineNanos; }
        int aggregateSamples() { return aggregateSamples; }
        long flowNanos() { return flowNanos; }
        long consistencyNanos() { return consistencyNanos; }
        long reconstructionNanos() { return reconstructionNanos; }
        long fineNanos() { return fineNanos; }
        long holeFillNanos() { return holeFillNanos; }
        int flowSamples() { return flowSamples; }
        int consistencySamples() { return consistencySamples; }
        int reconstructionSamples() { return reconstructionSamples; }
        int fineSamples() { return fineSamples; }
        int holeFillSamples() { return holeFillSamples; }
        long preparedReconstructionNanos() { return preparedReconstructionNanos; }
        int preparedReconstructionSamples() { return preparedReconstructionSamples; }
    }

    private final long[][] windows = new long[STAGE_COUNT][WINDOW_SIZE];
    private final int[] counts = new int[STAGE_COUNT], cursors = new int[STAGE_COUNT];
    private final long[] sortScratch = new long[WINDOW_SIZE];
    private final long[] aggregateWindow = new long[WINDOW_SIZE];
    private int aggregateCount, aggregateCursor;
    private final Estimate estimate = new Estimate();
    private boolean configured;
    private int width, height, formatKey;
    private long contextGeneration;

    /** Resets accumulated measurements whenever the GPU workload identity changes. */
    void configure(int nextWidth, int nextHeight, int nextFormatKey, long nextContextGeneration) {
        if (nextWidth <= 0 || nextHeight <= 0 || nextFormatKey < 0 || nextContextGeneration < 0L) {
            throw new IllegalArgumentException("Invalid GPU cost-model configuration");
        }
        if (!configured || width != nextWidth || height != nextHeight
                || formatKey != nextFormatKey || contextGeneration != nextContextGeneration) clearSamples();
        width = nextWidth;
        height = nextHeight;
        formatKey = nextFormatKey;
        contextGeneration = nextContextGeneration;
        configured = true;
        clearEstimate(Status.WARMING_UP);
    }

    /** Invalidates every sample after EGL context loss or an explicit backend reset. */
    void invalidate() {
        configured = false;
        width = height = formatKey = 0;
        contextGeneration = 0L;
        clearSamples();
        clearEstimate(Status.UNCONFIGURED);
    }

    /**
     * Records one already-completed GPU duration. A disjoint interval invalidates
     * the entire rolling window because its timer values are not trustworthy.
     * Zero/negative durations are ignored. A duration above the safe timer range
     * invalidates every stage window so an old low estimate cannot survive a
     * severe GPU stall and incorrectly admit another synthetic frame.
     */
    void recordGpuDurationNanos(int stage, long durationNanos, boolean disjoint) {
        if (stage < 0 || stage >= STAGE_COUNT) throw new IllegalArgumentException("Unknown GPU stage");
        if (!configured) return;
        if (disjoint) {
            clearSamples();
            clearEstimate(Status.WARMING_UP);
            return;
        }
        if (durationNanos <= 0L) return;
        if (durationNanos > MAX_SAMPLE_NANOS) {
            clearSamples();
            clearEstimate(Status.WARMING_UP);
            return;
        }
        windows[stage][cursors[stage]] = durationNanos;
        cursors[stage] = (cursors[stage] + 1) % WINDOW_SIZE;
        if (counts[stage] < WINDOW_SIZE) counts[stage]++;
    }

    /**
     * Records a completed aggregate calibration from the controlled warm-up path.
     * The duration covers the complete flow + consistency + reconstruction chain
     * through GPU completion. It is never treated as an individual stage duration.
     */
    void recordAggregatePipelineDurationNanos(long durationNanos) {
        if (!configured || durationNanos <= 0L) return;
        if (durationNanos > MAX_SAMPLE_NANOS) {
            clearSamples();
            clearEstimate(Status.WARMING_UP);
            return;
        }
        aggregateWindow[aggregateCursor] = durationNanos;
        aggregateCursor = (aggregateCursor + 1) % WINDOW_SIZE;
        if (aggregateCount < WINDOW_SIZE) aggregateCount++;
    }

    /** Returns the same mutable object on every call; optional stages may be unmeasured. */
    Estimate estimate() {
        clearEstimate(configured ? Status.WARMING_UP : Status.UNCONFIGURED);
        if (!configured) return estimate;
        estimate.flowSamples = counts[BIDIRECTIONAL_FLOW];
        estimate.consistencySamples = counts[CONSISTENCY];
        estimate.reconstructionSamples = counts[RECONSTRUCTION];
        estimate.fineSamples = counts[FINE_REFINEMENT];
        estimate.holeFillSamples = counts[HOLE_FILL];
        estimate.preparedReconstructionSamples = counts[PREPARED_RECONSTRUCTION];
        if (counts[BIDIRECTIONAL_FLOW] < MIN_SAMPLES
                || counts[CONSISTENCY] < MIN_SAMPLES
                || counts[RECONSTRUCTION] < MIN_SAMPLES) {
            if (aggregateCount >= MIN_SAMPLES) {
                estimate.aggregateFallback = true;
                estimate.aggregatePipelineNanos = conservativeP95(aggregateWindow, aggregateCount);
                estimate.aggregateSamples = aggregateCount;
                estimate.status = Status.READY;
            }
            return estimate;
        }

        estimate.flowNanos = conservativeP95(BIDIRECTIONAL_FLOW);
        estimate.consistencyNanos = conservativeP95(CONSISTENCY);
        estimate.reconstructionNanos = conservativeP95(RECONSTRUCTION);
        if (counts[PREPARED_RECONSTRUCTION] >= MIN_SAMPLES) {
            // Do not infer this cost from the complete-chain reconstruction window.
            estimate.preparedReconstructionNanos = conservativeP95(PREPARED_RECONSTRUCTION);
        }
        if (counts[FINE_REFINEMENT] >= MIN_SAMPLES) estimate.fineNanos = conservativeP95(FINE_REFINEMENT);
        if (counts[HOLE_FILL] >= MIN_SAMPLES) estimate.holeFillNanos = conservativeP95(HOLE_FILL);
        estimate.status = Status.READY;
        return estimate;
    }

    private long conservativeP95(int stage) {
        return conservativeP95(windows[stage], counts[stage]);
    }

    private long conservativeP95(long[] samples, int count) {
        System.arraycopy(samples, 0, sortScratch, 0, count);
        // Bounded insertion sort: at most 31 samples, no per-frame allocation.
        for (int i = 1; i < count; i++) {
            long value = sortScratch[i];
            int j = i - 1;
            while (j >= 0 && sortScratch[j] > value) {
                sortScratch[j + 1] = sortScratch[j];
                j--;
            }
            sortScratch[j + 1] = value;
        }
        int rank = Math.max(0, (int) Math.ceil(count * 0.95d) - 1);
        // Samples are capped at 500 ms, so the numerator multiplication is safe.
        return (sortScratch[rank] * HEADROOM_NUMERATOR + HEADROOM_DENOMINATOR - 1L)
                / HEADROOM_DENOMINATOR;
    }

    private void clearSamples() {
        for (int stage = 0; stage < STAGE_COUNT; stage++) {
            java.util.Arrays.fill(windows[stage], 0L);
            counts[stage] = 0;
            cursors[stage] = 0;
        }
        java.util.Arrays.fill(aggregateWindow, 0L);
        aggregateCount = 0;
        aggregateCursor = 0;
    }

    private void clearEstimate(Status status) {
        estimate.status = status;
        estimate.aggregateFallback = false;
        estimate.aggregatePipelineNanos = 0L;
        estimate.aggregateSamples = 0;
        estimate.flowNanos = estimate.consistencyNanos = estimate.reconstructionNanos = 0L;
        estimate.fineNanos = estimate.holeFillNanos = 0L;
        estimate.flowSamples = estimate.consistencySamples = estimate.reconstructionSamples = 0;
        estimate.fineSamples = estimate.holeFillSamples = 0;
        estimate.preparedReconstructionNanos = 0L;
        estimate.preparedReconstructionSamples = 0;
    }
}
