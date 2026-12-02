package dev.lsiwo.motionfg;

/**
 * Creates one fully configured, memory-preflighted experimental GPU pipeline.
 *
 * The supplied GlProgram instances and state caches remain owned by the caller
 * (normally GlVideo); this factory owns only the texture/framebuffer/query owners
 * that it creates and transfers their ownership to EngineGpuFramePipeline.
 *
 * Every resource is configured from the same EngineGpuFrameMemoryPlan before the
 * coordinator is returned. Any constructor/configuration failure closes all
 * resources created so far in reverse dependency order. A timer-query extension
 * is optional: unsupported drivers still receive a valid resource graph, but the
 * coordinator remains fail-closed and cannot publish synthetic output until its
 * mandatory timing model is ready.
 *
 * Call create() only with the intended EGL context current on its GL thread.
 */
final class EngineGpuFramePipelineFactory {
    private EngineGpuFramePipelineFactory() { }

    static EngineGpuFramePipeline create(GlContext context, EngineGpuFrameMemoryPlan memoryPlan,
            GlProgram lumaProgram, GlProgram pyramidProgram, GlProgram flowProgram,
            GlProgram consistencyProgram, GlProgram reconstructionProgram,
            GlTextureState textureState, GlFramebufferState framebufferState,
            int maxTextureSize, long contextGeneration) {
        if (context == null) throw new IllegalArgumentException("Owning EGL context is required");
        GlContext.ensureCurrent(context, "GPU frame-pipeline factory");
        if (memoryPlan == null) throw new IllegalArgumentException("Frame memory plan is required");
        if (textureState == null || framebufferState == null) {
            throw new IllegalArgumentException("Shared GL state caches are required");
        }
        if (maxTextureSize <= 0 || contextGeneration < 0L) {
            throw new IllegalArgumentException("GPU limits or EGL context generation are invalid");
        }
        int width = memoryPlan.pyramidPlan.sourceWidth;
        int height = memoryPlan.pyramidPlan.sourceHeight;
        if (width > maxTextureSize || height > maxTextureSize
                || memoryPlan.flowPlan.levelCount() != memoryPlan.pyramidPlan.levelCount() + 1
                || memoryPlan.consistencyPlan.flowPlan != memoryPlan.flowPlan
                || memoryPlan.totalBytes > memoryPlan.budgetBytes) {
            throw new IllegalArgumentException("GPU memory plan is internally inconsistent or exceeds current limits");
        }

        EngineGpuStageCostModel costModel = new EngineGpuStageCostModel();
        EngineGlesTimerQueryAdapter timerQueries = new EngineGlesTimerQueryAdapter(costModel);
        EngineGpuLumaPair lumaPair = null;
        EngineGpuPyramid pyramidA = null;
        EngineGpuPyramid pyramidB = null;
        EngineGpuFlow forwardFlow = null;
        EngineGpuFlow backwardFlow = null;
        EngineGpuConsistency consistency = null;
        EngineGpuReconstruction reconstruction = null;
        EngineGpuBidirectionalFlow bidirectionalFlow = null;

        try {
            lumaPair = new EngineGpuLumaPair(
                    lumaProgram, textureState, framebufferState, maxTextureSize,
                    context.mode == GlContext.PQ);
            lumaPair.configure(memoryPlan);

            pyramidA = new EngineGpuPyramid(
                    pyramidProgram, textureState, framebufferState, maxTextureSize);
            pyramidA.configure(memoryPlan.pyramidPlan);

            pyramidB = new EngineGpuPyramid(
                    pyramidProgram, textureState, framebufferState, maxTextureSize);
            pyramidB.configure(memoryPlan.pyramidPlan);

            forwardFlow = new EngineGpuFlow(
                    flowProgram, textureState, framebufferState, maxTextureSize);
            forwardFlow.configure(memoryPlan.flowPlan);

            backwardFlow = new EngineGpuFlow(
                    flowProgram, textureState, framebufferState, maxTextureSize);
            backwardFlow.configure(memoryPlan.flowPlan);

            consistency = new EngineGpuConsistency(
                    consistencyProgram, textureState, framebufferState, maxTextureSize);
            consistency.configure(memoryPlan.consistencyPlan);

            reconstruction = new EngineGpuReconstruction(
                    reconstructionProgram, textureState, framebufferState, maxTextureSize);
            reconstruction.configure(width, height, memoryPlan.flowPlan.tileSize);

            int formatKey = (forwardFlow.usesEncodedFlow() ? 1 : 0)
                    | (backwardFlow.usesEncodedFlow() ? 2 : 0)
                    | (reconstruction.usesHalfFloatOutput() ? 4 : 0);
            timerQueries.configure(width, height, formatKey, contextGeneration);

            bidirectionalFlow = new EngineGpuBidirectionalFlow(
                    memoryPlan, lumaPair, pyramidA, pyramidB,
                    forwardFlow, backwardFlow, timerQueries);

            return new EngineGpuFramePipeline(context, memoryPlan,
                    bidirectionalFlow, consistency, reconstruction,
                    timerQueries, costModel, new EngineDeadlineScheduler());
        } catch (RuntimeException | Error failure) {
            // EGL_CONTEXT_LOST invalidates every GL name. Never issue delete calls
            // against that context while rolling back a partially built graph.
            if (context.isContextLost() || causedByContextLoss(failure)) {
                context.markContextLostFromGl();
                abandon(reconstruction);
                abandon(consistency);
                if (bidirectionalFlow != null) {
                    bidirectionalFlow.abandonContext();
                } else {
                    abandon(backwardFlow);
                    abandon(forwardFlow);
                    abandon(pyramidB);
                    abandon(pyramidA);
                    abandon(lumaPair);
                }
                timerQueries.abandonContext();
            } else {
                // These two owners are not children of EngineGpuBidirectionalFlow.
                // Close them in both rollback branches, including a failure while
                // constructing EngineGpuFramePipeline after the flow owner exists.
                closeOnFailure(reconstruction, failure);
                closeOnFailure(consistency, failure);
                if (bidirectionalFlow != null) {
                    closeOnFailure(bidirectionalFlow, failure);
                } else {
                    closeOnFailure(backwardFlow, failure);
                    closeOnFailure(forwardFlow, failure);
                    closeOnFailure(pyramidB, failure);
                    closeOnFailure(pyramidA, failure);
                    closeOnFailure(lumaPair, failure);
                }
                closeOnFailure(timerQueries, failure);
            }
            throw failure;
        }
    }

    private static boolean causedByContextLoss(Throwable failure) {
        for (Throwable candidate = failure; candidate != null; candidate = candidate.getCause()) {
            if (candidate instanceof GlContext.EglException
                    && ((GlContext.EglException) candidate).isContextLost()) {
                return true;
            }
        }
        return false;
    }

    private static void abandon(EngineGpuReconstruction resource) {
        if (resource != null) resource.abandonContext();
    }

    private static void abandon(EngineGpuConsistency resource) {
        if (resource != null) resource.abandonContext();
    }

    private static void abandon(EngineGpuFlow resource) {
        if (resource != null) resource.abandonContext();
    }

    private static void abandon(EngineGpuPyramid resource) {
        if (resource != null) resource.abandonContext();
    }

    private static void abandon(EngineGpuLumaPair resource) {
        if (resource != null) resource.abandonContext();
    }

    private static void closeOnFailure(AutoCloseable resource, Throwable failure) {
        if (resource == null) return;
        try {
            resource.close();
        } catch (Throwable cleanupFailure) {
            if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
        }
    }
}
