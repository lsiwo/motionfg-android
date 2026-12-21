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
        private boolean pairAnalysisReused;
        private int outputTexture;
        private int completedQueries;
        private EngineDeadlineScheduler.Reason reason;
        private long estimatedWorkNanos;
        private long slackNanos;

        boolean syntheticOutputReady() { return syntheticOutputReady; }
        boolean usesHalfFloatOutput() { return halfFloatOutput; }
        boolean pairAnalysisReused() { return syntheticOutputReady && pairAnalysisReused; }
        int outputTexture() { return syntheticOutputReady ? outputTexture : 0; }
        int completedQueries() { return completedQueries; }
        EngineDeadlineScheduler.Reason reason() { return reason; }
        long estimatedWorkNanos() { return estimatedWorkNanos; }
        long slackNanos() { return slackNanos; }

        private void clear(int completed, EngineDeadlineScheduler.Reason nextReason,
                long estimated, long slack) {
            syntheticOutputReady = false;
            halfFloatOutput = false;
            pairAnalysisReused = false;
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
    private boolean stagesSubmitted,learnedResearch;
    private long aggregateWarmupFence;
    private long aggregateWarmupStartedNs;
    // Single context-local entry; texture names alone do not identify captured content.
    private int preparedTextureA, preparedTextureB, preparedMode;
    private long preparedFrameA, preparedFrameB;
    private EngineQualityPolicy.Settings preparedQuality;
    private boolean lastPairAnalysisReused;

    /** Borrowed same-context texture handles valid only for immediate ordered
     * submission, never retained across another FG build or pipeline close. */
    static final class SrMotion {
        final int reverse,mask,encoding,tile,range;
        SrMotion(int reverse,int mask,int encoding,int tile,int range) {
            this.reverse=reverse;this.mask=mask;this.encoding=encoding;this.tile=tile;this.range=range;
        }
    }

    SrMotion spatialHistoryMotion(int a,int b,long idA,long idB) {
        ensureOpen();
        if(context.mode!=GlContext.SDR||preparedQuality==null||preparedMode!=context.mode
                ||idA<=0||idB<=idA||idB-idA!=1||a==b||preparedTextureA!=a||preparedTextureB!=b
                ||preparedFrameA!=idA||preparedFrameB!=idB)return null;
        return new SrMotion(bidirectionalFlow.backwardFlow().textureAt(0),consistency.reverseTextureAt(0),
                bidirectionalFlow.backwardFlowEncoding(),memoryPlan.tileSize,Math.max(1,preparedQuality.maxBaseDisplacement));
    }

    void resetSpatialHistoryMotion() {ensureOpen();clearPreparedPair();}

    /** Explicit pre-warmup research configuration; never reads an arbitrary
     * model from app storage and never alters an already calibrated session.
     * No production model or live UI caller is admitted here.
     */
    void configureLearnedMotionResearch(byte[] payload,byte[] expectedSha256) {
        ensureOpen();
        if(stagesSubmitted||learnedResearch||context.mode!=GlContext.SDR)
            throw new IllegalStateException("Fresh SDR research pipeline required");
        EngineNeuralFgFrameReference.LearnedMotion model=
                EngineNeuralFgFrameReference.LearnedMotion.loadResearch(payload,expectedSha256);
        bidirectionalFlow.configureLearnedResearch(model);
        clearPreparedPair();
        costModel.invalidate();
        learnedResearch=true;
    }

    private void clearPreparedPair() {
        preparedQuality = null;
        preparedFrameA = preparedFrameB = 0L;
        lastPairAnalysisReused = false;
    }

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

    /** Poll completed timings/fences without waiting before checking the rolling model. */
    boolean timingReady() {
        ensureOpen();
        timerQueries.poll();
        if (!timerQueries.isSupported()) pollAggregateWarmupFence();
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
            EngineQualityPolicy.Settings quality, float phase) {
        ensureOpen();
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        validateFrameInputs(frameA, frameB, quality, phase);
        clearPreparedPair(); // calibration always measures the complete chain
        timerQueries.poll();
        boolean submitted = false;
        if (timerQueries.isSupported()) {
            // Do not queue another full reconstruction while the previous
            // measurement is still on the GPU. Keep showing source frames.
            if (!timerQueries.hasPendingSamples()) {
                runMeasuredStages(frameA, frameB, quality, phase);
                submitted = true;
            }
        } else {
            pollAggregateWarmupFence();
            if (aggregateWarmupFence == 0L) {
                long calibrationStartedNs = System.nanoTime();
                runMeasuredStages(frameA, frameB, quality, phase);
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
                submitted = true;
            }
        }
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        return submitted;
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
            EngineQualityPolicy.Settings quality, float phase) {
        // Untagged callers have no immutable capture identity: never reuse analysis.
        return buildRealtime(nowNanos, presentationDeadlineNanos, sourceTimestampNanos,
                maxSourceAgeNanos, cpuSubmissionReserveNanos, presentationReserveNanos,
                frameA, frameB, 0L, 0L, quality, phase);
    }

    /** Tagged sources belong to this pipeline's context/lifetime. The caller must
     * assign new positive distinct IDs whenever either texture is overwritten. */
    Result buildRealtime(long nowNanos, long presentationDeadlineNanos,
            long sourceTimestampNanos, long maxSourceAgeNanos,
            long cpuSubmissionReserveNanos, long presentationReserveNanos,
            int frameA, int frameB, long frameIdA, long frameIdB,
            EngineQualityPolicy.Settings quality, float phase) {
        ensureOpen();
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        validateFrameInputs(frameA, frameB, quality, phase);

        int completed = timerQueries.poll();
        if (!timerQueries.isSupported()) pollAggregateWarmupFence();
        EngineGpuStageCostModel.Estimate estimate = costModel.estimate();
        // Non-blocking query polling still consumes CPU time. Admission must use
        // the remaining budget after that work, not the timestamp before polling.
        long admissionNowNanos = Math.max(nowNanos, System.nanoTime());
        EngineDeadlineScheduler.Decision decision = scheduler.planMeasured(
                admissionNowNanos, presentationDeadlineNanos, sourceTimestampNanos, maxSourceAgeNanos,
                estimate, cpuSubmissionReserveNanos, presentationReserveNanos);
        result.clear(completed, decision.reason(),
                decision.estimatedWorkNanos(), decision.slackNanos());
        // Keep full-chain admission cost even for a cached pair until a separate
        // reconstruction-only workload has independent timing qualification.
        if (!decision.syntheticAllowed()) { clearPreparedPair(); return result; }

        int output = runMeasuredStages(frameA, frameB, quality, phase, frameIdA, frameIdB);

        long completedAtNanos = System.nanoTime();
        if (completedAtNanos >= presentationDeadlineNanos
                || presentationDeadlineNanos - completedAtNanos < presentationReserveNanos) {
            clearPreparedPair();
            result.clear(completed, EngineDeadlineScheduler.Reason.DEADLINE_EXPIRED,
                    decision.estimatedWorkNanos(), 0L);
            return result;
        }
        if (sourceTimestampNanos > completedAtNanos
                || completedAtNanos - sourceTimestampNanos > maxSourceAgeNanos) {
            clearPreparedPair();
            result.clear(completed, EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD,
                    decision.estimatedWorkNanos(), 0L);
            return result;
        }

        result.ready(output, reconstruction.usesHalfFloatOutput());
        result.pairAnalysisReused = lastPairAnalysisReused;
        return result;
    }

    private int runMeasuredStages(int frameA, int frameB,
            EngineQualityPolicy.Settings quality, float phase) {
        return runMeasuredStages(frameA, frameB, quality, phase, 0L, 0L);
    }

    private int runMeasuredStages(int frameA, int frameB,
            EngineQualityPolicy.Settings quality, float phase, long frameIdA, long frameIdB) {
        if(learnedResearch&&context.mode!=GlContext.SDR)
            throw new IllegalStateException("Learned motion requires SDR research context");
        stagesSubmitted=true;
        boolean tagged = frameIdA > 0L && frameIdB > 0L
                && frameIdA != frameIdB && frameA != frameB;
        boolean reuse = tagged && preparedQuality == quality && preparedMode == context.mode
                && preparedTextureA == frameA && preparedTextureB == frameB
                && preparedFrameA == frameIdA && preparedFrameB == frameIdB;
        // Invalidate before any pass: exceptions must never leave a partially written
        // analysis marked valid. Same-context GLES command order protects reuse.
        clearPreparedPair();
        if (!reuse) {
            bidirectionalFlow.buildFromColor(frameA, frameB,
                    quality.coarseSearchRadius, quality.refineSearchRadius,
                    quality.patchRadius, quality.maxBaseDisplacement);

            consistency.buildLevelZeroMeasured(bidirectionalFlow.forwardFlowTextures(),
                    bidirectionalFlow.backwardFlowTextures(),
                    bidirectionalFlow.forwardFlowEncoding(), bidirectionalFlow.backwardFlowEncoding(),
                    quality.maxBaseDisplacement, quality.alpha, quality.beta,
                    quality.minimumConfidence, timerQueries);
        }

        int flowRangeAtFullResolution = Math.max(1, quality.maxBaseDisplacement);
        int output = reconstruction.buildMeasured(frameA, frameB,
                bidirectionalFlow.forwardFlow().textureAt(0),
                bidirectionalFlow.backwardFlow().textureAt(0),
                consistency.textureAt(0), consistency.reverseTextureAt(0),
                bidirectionalFlow.forwardFlowEncoding(), bidirectionalFlow.backwardFlowEncoding(),
                flowRangeAtFullResolution, flowRangeAtFullResolution, phase,
                context.mode != GlContext.SDR, timerQueries, reuse);
        if (tagged) {
            preparedTextureA = frameA;
            preparedTextureB = frameB;
            preparedFrameA = frameIdA;
            preparedFrameB = frameIdB;
            preparedMode = context.mode;
            preparedQuality = quality;
        }
        lastPairAnalysisReused = reuse;
        return output;
    }

    /**
     * Offscreen qualification only. The caller must own the context exclusively,
     * have observed a signalled fence covering all preceding commands, and issue
     * no intervening rendering commands. Never called by the live renderer.
     */
    Result buildPreparedForDiagnostic(long presentationDeadlineNanos,
            long sourceTimestampNanos, long maxSourceAgeNanos,
            long precedingGpuDebtBoundNanos, int frameA, int frameB,
            long frameIdA, long frameIdB, EngineQualityPolicy.Settings quality, float phase) {
        ensureOpen();
        validateFrameInputs(frameA, frameB, quality, phase);
        result.clear(0, EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP, 0L, 0L);
        if (!timerQueries.isSupported() || frameIdA <= 0L || frameIdB <= 0L
                || frameIdA == frameIdB || frameA == frameB
                || preparedQuality != quality || preparedMode != context.mode
                || preparedTextureA != frameA || preparedTextureB != frameB
                || preparedFrameA != frameIdA || preparedFrameB != frameIdB) return result;
        int completed = timerQueries.poll();
        EngineGpuStageCostModel.Estimate estimate = costModel.estimate();
        long now = System.nanoTime();
        long reserve = 1_000_000L;
        EngineDeadlineScheduler.Decision decision = scheduler.planPreparedMeasured(
                now, presentationDeadlineNanos, sourceTimestampNanos, maxSourceAgeNanos,
                estimate, reserve, reserve, precedingGpuDebtBoundNanos);
        result.clear(completed, decision.reason(), decision.estimatedWorkNanos(), decision.slackNanos());
        if (!decision.syntheticAllowed()) return result;
        int output = runMeasuredStages(frameA, frameB, quality, phase, frameIdA, frameIdB);
        long submitted = System.nanoTime();
        if (submitted >= presentationDeadlineNanos || presentationDeadlineNanos - submitted < reserve) {
            clearPreparedPair();
            result.clear(completed, EngineDeadlineScheduler.Reason.DEADLINE_EXPIRED,
                    decision.estimatedWorkNanos(), 0L);
        } else if (sourceTimestampNanos > submitted || submitted - sourceTimestampNanos > maxSourceAgeNanos) {
            clearPreparedPair();
            result.clear(completed, EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD,
                    decision.estimatedWorkNanos(), 0L);
        } else {
            result.ready(output, reconstruction.usesHalfFloatOutput());
            result.pairAnalysisReused = lastPairAnalysisReused;
        }
        return result;
    }

    boolean diagnosticPreparedTimersSupported() {
        ensureOpen();
        return timerQueries.isSupported();
    }

    /**
     * Abandon all owned GPU resources after EGL_CONTEXT_LOST. No GLES delete,
     * query polling or synchronization calls are allowed on this path.
     */
    void abandonContext() {
        if (closed) return;
        clearPreparedPair();
        timerQueries.abandonContext();
        aggregateWarmupFence = 0L;
        aggregateWarmupStartedNs = 0L;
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
        clearPreparedPair();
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
            EngineQualityPolicy.Settings quality, float phase) {
        if (frameA <= 0 || frameB <= 0) {
            throw new IllegalArgumentException("Color frame textures must be valid");
        }
        EngineQualityPolicy.validate(quality);
        if (!Float.isFinite(phase) || phase < 0.0f || phase > 1.0f) {
            throw new IllegalArgumentException("Reconstruction phase is invalid");
        }
    }
}
