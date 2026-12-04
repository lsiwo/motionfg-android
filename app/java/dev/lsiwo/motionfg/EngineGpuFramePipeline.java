package dev.lsiwo.motionfg;

/**
 * Opt-in coordinator for the isolated 1.4.0 GPU frame-generation path.
 *
 * The caller supplies two full-resolution color/frame textures. Full-resolution
 * R8 luma extraction is owned by the measured bidirectional-flow stage and is
 * allocated from the supplied EngineGpuFrameMemoryPlan. Capture textures and shared
 * shader/state objects remain caller-owned. The coordinator owns the supplied GPU
 * resource owners plus a transient GLES 3.0 warm-up sync fence, and must run on the
 * same GL thread/context as those resources.
 *
 * Realtime mode fails closed until measured GPU costs are warm and the mandatory
 * stages plus CPU/presentation reserves fit before the deadline. Per-pass GPU
 * timer queries are preferred; drivers without the extension use a GLES 3.0 sync
 * fence polled with timeout=0 on later frame boundaries. Neither warm-up nor realtime
 * generation waits synchronously for GPU completion. All timestamps use the same
 * System.nanoTime() monotonic clock domain. The final completion timestamp is checked
 * again after GPU submission so an overrun never returns a presentable synthetic frame.
 * Warm-up executes the full pipeline to collect timing samples but deliberately does
 * not publish the synthetic output; genuine source frames remain visible until the
 * rolling cost model is ready.
 *
 * The Result object is reused. Read it before the next method call.
 */
final class EngineGpuFramePipeline implements AutoCloseable {
    static final class Result {
        private boolean syntheticOutputReady;
        private boolean halfFloatOutput;
        private int outputTexture;
        private int completedQueries;
        private EngineDeadlineScheduler.Reason reason;
        private long estimatedWorkNanos;
        private long slackNanos;

        boolean syntheticOutputReady() { return syntheticOutputReady; }
        boolean usesHalfFloatOutput() { return halfFloatOutput; }
        int outputTexture() { return syntheticOutputReady ? outputTexture : 0; }
        int completedQueries() { return completedQueries; }
        EngineDeadlineScheduler.Reason reason() { return reason; }
        long estimatedWorkNanos() { return estimatedWorkNanos; }
        long slackNanos() { return slackNanos; }

        private void clear(int completed, EngineDeadlineScheduler.Reason nextReason,
                long estimated, long slack) {
            syntheticOutputReady = false;
            halfFloatOutput = false;
            outputTexture = 0;
            completedQueries = completed;
            reason = nextReason;
            estimatedWorkNanos = estimated;
            slackNanos = slack;
        }

        private void ready(int texture, boolean halfFloat) {
            syntheticOutputReady = true;
            outputTexture = texture;
            halfFloatOutput = halfFloat;
            reason = EngineDeadlineScheduler.Reason.READY;
        }
    }

    private final GlContext context;
    private final EngineGpuFrameMemoryPlan memoryPlan;
    private final EngineGpuBidirectionalFlow bidirectionalFlow;
    private final EngineGpuConsistency consistency;
    private final EngineGpuReconstruction reconstruction;
    private final EngineGlesTimerQueryAdapter timerQueries;
    private final EngineGpuStageCostModel costModel;
    private final EngineDeadlineScheduler scheduler;
    private final Result result = new Result();
    private boolean closed;
    private long aggregateWarmupFence;
    private long aggregateWarmupStartedNs;
    // timingReady()/calibration poll before the next realtime call. Reuse that
    // result once instead of immediately querying the same GPU slots/fence again.
    private boolean completionPollPending;
    private int completedQueriesPendingRealtime;

    EngineGpuFramePipeline(GlContext context, EngineGpuFrameMemoryPlan memoryPlan,
            EngineGpuBidirectionalFlow bidirectionalFlow,
            EngineGpuConsistency consistency, EngineGpuReconstruction reconstruction,
            EngineGlesTimerQueryAdapter timerQueries, EngineGpuStageCostModel costModel,
            EngineDeadlineScheduler scheduler) {
        if (context == null || memoryPlan == null || bidirectionalFlow == null || consistency == null
                || reconstruction == null || timerQueries == null
                || costModel == null || scheduler == null) {
            throw new IllegalArgumentException("Frame memory plan, GPU owners and policies are required");
        }
        GlContext.ensureCurrent(context, "GPU frame-pipeline constructor");
        if (!bidirectionalFlow.usesMemoryPlan(memoryPlan)) {
            throw new IllegalArgumentException("Bidirectional flow must use the supplied preflight memory plan");
        }
        if (!bidirectionalFlow.usesTimerQueries(timerQueries)
                || !timerQueries.usesCostModel(costModel)) {
            throw new IllegalArgumentException("Flow owner, timer adapter and cost model must share one timer pipeline");
        }
        if (memoryPlan.consistencyPlan.flowPlan != memoryPlan.flowPlan
                || !consistency.isConfiguredFor(memoryPlan.flowPlan)) {
            throw new IllegalArgumentException("Consistency targets must use the supplied flow memory plan");
        }
        if (!reconstruction.isConfiguredFor(memoryPlan.pyramidPlan.sourceWidth,
                memoryPlan.pyramidPlan.sourceHeight, memoryPlan.flowPlan.tileSize)) {
            throw new IllegalArgumentException("Reconstruction output must match the preflight memory plan");
        }
        this.context = context;
        this.memoryPlan = memoryPlan;
        this.bidirectionalFlow = bidirectionalFlow;
        this.consistency = consistency;
        this.reconstruction = reconstruction;
        this.timerQueries = timerQueries;
        this.costModel = costModel;
        this.scheduler = scheduler;
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("GPU frame pipeline session is closed");
        GlContext.ensureCurrent(context, "GPU frame pipeline");
    }

    /**
     * GLES 3.0 sync objects provide a zero-timeout fallback when disjoint timer
     * queries are unavailable. Both paths collect warm-up samples without waiting.
     */
    boolean canWarmupWithoutBlocking() {
        ensureOpen();
        return true;
    }

    /**
     * Harvest completed timing work once before a source-pair calibration/readiness
     * check. buildRealtime() consumes this result so the same GL query/fence set is
     * not polled again a few instructions later in the same render tick.
     */
    private int pollCompletedTimingsAhead() {
        if (completionPollPending) return 0;
        int completed = timerQueries.poll();
        if (!timerQueries.isSupported()) pollAggregateWarmupFence();
        completionPollPending = true;
        completedQueriesPendingRealtime = completed;
        return completed;
    }

    /** Consume an earlier non-blocking poll, or perform the frame's normal poll. */
    private int pollCompletedTimingsForRealtime() {
        if (!completionPollPending) {
            int completed = timerQueries.poll();
            if (!timerQueries.isSupported()) pollAggregateWarmupFence();
            return completed;
        }
        completionPollPending = false;
        int completed = completedQueriesPendingRealtime;
        completedQueriesPendingRealtime = 0;
        return completed;
    }

    /**
     * Close the current draw-tick poll window. The next frame must perform a fresh
     * non-blocking poll even when this frame displayed only a genuine source image.
     */
    void finishTimingPollCycle() {
        completionPollPending = false;
        completedQueriesPendingRealtime = 0;
    }

    /** Poll completed timings/fences without waiting before checking the rolling model. */
    boolean timingReady() {
        ensureOpen();
        pollCompletedTimingsAhead();
        return costModel.estimate().ready();
    }

    /**
     * Complete a pending aggregate warm-up only after a zero-timeout fence poll.
     * GLES 3.0 sync objects are core functionality; timeout=0 never stalls the GPU thread.
     */
    private void pollAggregateWarmupFence() {
        if (aggregateWarmupFence == 0L) return;
        int waitResult = android.opengl.GLES30.glClientWaitSync(aggregateWarmupFence, 0, 0L);
        // A context loss can surface even when the sync result looks like a timeout.
        GlContext.checkGlError(android.opengl.GLES30.glGetError(),
                "aggregate GPU calibration fence poll");
        if (waitResult == android.opengl.GLES30.GL_TIMEOUT_EXPIRED) {
            if (System.nanoTime() - aggregateWarmupStartedNs > EngineGpuStageCostModel.MAX_SAMPLE_NANOS) {
                deleteAggregateWarmupFence("expired aggregate GPU calibration fence deletion");
                costModel.recordAggregatePipelineDurationNanos(
                        EngineGpuStageCostModel.MAX_SAMPLE_NANOS + 1L);
            }
            return;
        }
        if (waitResult == android.opengl.GLES30.GL_ALREADY_SIGNALED
                || waitResult == android.opengl.GLES30.GL_CONDITION_SATISFIED) {
            long durationNanos = System.nanoTime() - aggregateWarmupStartedNs;
            deleteAggregateWarmupFence("completed aggregate GPU calibration fence deletion");
            costModel.recordAggregatePipelineDurationNanos(durationNanos);
            return;
        }
        if (waitResult == android.opengl.GLES30.GL_WAIT_FAILED) {
            throw new IllegalStateException("Aggregate GPU calibration fence poll failed");
        }
        throw new IllegalStateException("Unexpected aggregate GPU calibration fence result: " + waitResult);
    }

    private void deleteAggregateWarmupFence(String operation) {
        if (aggregateWarmupFence == 0L) return;
        long fence = aggregateWarmupFence;
        aggregateWarmupFence = 0L;
        aggregateWarmupStartedNs = 0L;
        android.opengl.GLES30.glDeleteSync(fence);
        GlContext.checkGlError(android.opengl.GLES30.glGetError(), operation);
    }
    /**
     * Controlled pair calibration. Per-pass GPU timer queries are preferred. When
     * the extension is missing, submit one aggregate fence and harvest it later with
     * timeout=0 from subsequent frame boundaries. The synthetic output is discarded.
     */
    boolean calibratePairAndDiscardSynthetic(int frameA, int frameB,
            int maxBaseDisplacement,
            int coarseSearchRadius, int refineSearchRadius, int patchRadius,
            float alpha, float beta, float minimumConfidence, float phase) {
        ensureOpen();
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        validateFrameInputs(frameA, frameB, maxBaseDisplacement,
                coarseSearchRadius, refineSearchRadius, patchRadius,
                alpha, beta, minimumConfidence, phase);
        pollCompletedTimingsAhead();
        if (frameA == frameB) {
            result.clear(0, EngineDeadlineScheduler.Reason.IDENTICAL_SOURCE_FRAMES, 0L, 0L);
            return true;
        }
        if (timerQueries.isSupported()) {
            runMeasuredStages(frameA, frameB,
                    maxBaseDisplacement, coarseSearchRadius, refineSearchRadius,
                    patchRadius, alpha, beta, minimumConfidence, phase);
        } else {
            if (aggregateWarmupFence == 0L) {
                long calibrationStartedNs = System.nanoTime();
                runMeasuredStages(frameA, frameB,
                        maxBaseDisplacement, coarseSearchRadius, refineSearchRadius,
                        patchRadius, alpha, beta, minimumConfidence, phase);
                long fence = android.opengl.GLES30.glFenceSync(
                        android.opengl.GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
                if (fence == 0L) {
                    GlContext.throwIfContextLost(android.opengl.GLES30.glGetError(),
                            "aggregate GPU calibration fence creation");
                    costModel.recordAggregatePipelineDurationNanos(
                            EngineGpuStageCostModel.MAX_SAMPLE_NANOS + 1L);
                    throw new IllegalStateException("Could not create aggregate GPU calibration fence");
                }
                aggregateWarmupFence = fence;
                aggregateWarmupStartedNs = calibrationStartedNs;
                android.opengl.GLES30.glFlush();
            }
        }
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        return true;
    }
    /**
     * Deadline-gated realtime path. On a cold model, stale input, missed deadline
     * or insufficient budget it returns a source-frame fallback result without
     * submitting any new GPU generation stages. Exceptions from GL/resource owners
     * propagate to the caller so EGL context-loss recovery remains possible.
     */
    Result buildRealtime(long nowNanos, long presentationDeadlineNanos,
            long sourceTimestampNanos, long maxSourceAgeNanos,
            long cpuSubmissionReserveNanos, long presentationReserveNanos,
            int frameA, int frameB,
            int maxBaseDisplacement, int coarseSearchRadius, int refineSearchRadius,
            int patchRadius, float alpha, float beta, float minimumConfidence, float phase) {
        ensureOpen();
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        validateFrameInputs(frameA, frameB, maxBaseDisplacement,
                coarseSearchRadius, refineSearchRadius, patchRadius,
                alpha, beta, minimumConfidence, phase);

        int completed = pollCompletedTimingsForRealtime();
        if (frameA == frameB) {
            result.clear(completed, EngineDeadlineScheduler.Reason.IDENTICAL_SOURCE_FRAMES, 0L, 0L);
            return result;
        }
        EngineGpuStageCostModel.Estimate estimate = costModel.estimate();
        EngineDeadlineScheduler.Decision decision = scheduler.planMeasured(
                nowNanos, presentationDeadlineNanos, sourceTimestampNanos, maxSourceAgeNanos,
                estimate, cpuSubmissionReserveNanos, presentationReserveNanos);
        result.clear(completed, decision.reason(),
                decision.estimatedWorkNanos(), decision.slackNanos());
        if (!decision.syntheticAllowed()) return result;

        int output = runMeasuredStages(frameA, frameB,
                maxBaseDisplacement, coarseSearchRadius, refineSearchRadius,
                patchRadius, alpha, beta, minimumConfidence, phase);

        long completedAtNanos = System.nanoTime();
        if (completedAtNanos >= presentationDeadlineNanos) {
            result.clear(completed, EngineDeadlineScheduler.Reason.DEADLINE_EXPIRED,
                    decision.estimatedWorkNanos(), 0L);
            return result;
        }
        if (sourceTimestampNanos > completedAtNanos
                || completedAtNanos - sourceTimestampNanos > maxSourceAgeNanos) {
            result.clear(completed, EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD,
                    decision.estimatedWorkNanos(), 0L);
            return result;
        }

        result.ready(output, reconstruction.usesHalfFloatOutput());
        return result;
    }

    private int runMeasuredStages(int frameA, int frameB,
            int maxBaseDisplacement, int coarseSearchRadius, int refineSearchRadius,
            int patchRadius, float alpha, float beta, float minimumConfidence, float phase) {
        bidirectionalFlow.buildFromColor(frameA, frameB, coarseSearchRadius,
                refineSearchRadius, patchRadius, maxBaseDisplacement);

        consistency.buildMeasured(bidirectionalFlow.forwardFlowTextures(),
                bidirectionalFlow.backwardFlowTextures(),
                bidirectionalFlow.forwardFlowEncoding(), bidirectionalFlow.backwardFlowEncoding(),
                maxBaseDisplacement, alpha, beta, minimumConfidence, timerQueries);

        int flowRangeAtFullResolution = Math.max(1, maxBaseDisplacement);
        return reconstruction.buildMeasured(frameA, frameB,
                bidirectionalFlow.forwardFlow().textureAt(0),
                bidirectionalFlow.backwardFlow().textureAt(0),
                consistency.textureAt(0), consistency.reverseTextureAt(0),
                bidirectionalFlow.forwardFlowEncoding(), bidirectionalFlow.backwardFlowEncoding(),
                flowRangeAtFullResolution, flowRangeAtFullResolution, phase,
                context.mode != GlContext.SDR, timerQueries);
    }

    /**
     * Abandon all owned GPU resources after EGL_CONTEXT_LOST. No GLES delete,
     * query polling or synchronization calls are allowed on this path.
     */
    void abandonContext() {
        if (closed) return;
        timerQueries.abandonContext();
        aggregateWarmupFence = 0L;
        aggregateWarmupStartedNs = 0L;
        completionPollPending = false;
        completedQueriesPendingRealtime = 0;
        reconstruction.abandonContext();
        consistency.abandonContext();
        bidirectionalFlow.abandonContext();
        costModel.invalidate();
        closed = true;
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
    }

    /** Release resources in reverse construction order while the GL context is current. */
    @Override public void close() {
        if (closed) return;
        if (context.isContextLost()) {
            abandonContext();
            return;
        }
        try {
            GlContext.ensureCurrent(context, "GPU frame pipeline close");
        } catch (GlContext.EglException lostContext) {
            if (!lostContext.isContextLost()) throw lostContext;
            abandonContext();
            return;
        }
        completionPollPending = false;
        completedQueriesPendingRealtime = 0;
        RuntimeException failure = null;
        if (aggregateWarmupFence != 0L) {
            if (GlContext.isCurrentContextLost()) {
                abandonContext();
                return;
            }
            try {
                deleteAggregateWarmupFence("aggregate GPU warm-up fence cleanup");
            } catch (RuntimeException fenceCleanupFailure) {
                if (context.isContextLost() || GlContext.isCurrentContextLost()) {
                    abandonContext();
                    throw fenceCleanupFailure;
                }
                failure = fenceCleanupFailure;
            }
        }
        failure = closeOne(reconstruction, failure);
        failure = closeOne(consistency, failure);
        failure = closeOne(bidirectionalFlow, failure);
        failure = closeOne(timerQueries, failure);
        costModel.invalidate();
        closed = true;
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        if (failure != null) throw failure;
    }

    private static RuntimeException closeOne(AutoCloseable resource, RuntimeException failure) {
        try {
            resource.close();
        } catch (Exception error) {
            RuntimeException next = error instanceof RuntimeException
                    ? (RuntimeException) error
                    : new IllegalStateException("Could not close GPU pipeline resource", error);
            if (failure == null) return next;
            if (failure != next) failure.addSuppressed(next);
        }
        return failure;
    }

    private static void validateFrameInputs(int frameA, int frameB,
            int maxBaseDisplacement,
            int coarseSearchRadius, int refineSearchRadius, int patchRadius,
            float alpha, float beta, float minimumConfidence, float phase) {
        if (frameA <= 0 || frameB <= 0) {
            throw new IllegalArgumentException("Color frame textures must be valid");
        }
        if (maxBaseDisplacement < 0 || maxBaseDisplacement > 64
                || coarseSearchRadius < 1 || coarseSearchRadius > 8
                || refineSearchRadius < 1 || refineSearchRadius > 8
                || patchRadius < 1 || patchRadius > 2) {
            throw new IllegalArgumentException("Flow search radii must be [1, 8] and patch radius [1, 2]");
        }
        if (!Float.isFinite(alpha) || alpha <= 0.0f || alpha > 64.0f
                || !Float.isFinite(beta) || beta < 0.0f || beta > 1.0f
                || !Float.isFinite(minimumConfidence) || minimumConfidence < 0.0f
                || minimumConfidence > 1.0f || !Float.isFinite(phase)
                || phase < 0.0f || phase > 1.0f) {
            throw new IllegalArgumentException("Consistency thresholds or reconstruction phase are invalid");
        }
    }
}
