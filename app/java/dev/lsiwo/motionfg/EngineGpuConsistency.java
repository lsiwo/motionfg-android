package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

/**
 * Experimental GLES 3.0 bidirectional consistency pass.
 *
 * The caller supplies forward and backward flow pyramids from the same frame
 * pair. This owner writes separate RGBA8 reliability maps in A and B coordinates
 * for every level. All methods run on the owning GL thread/EGL context. No
 * CPU readback or blocking fence wait occurs; this pass is used by the opt-in
 * MotionFG 1.4 preview coordinator.
 */
final class EngineGpuConsistency implements AutoCloseable {
    private static final int FORWARD_UNIT = 0;
    private static final int BACKWARD_UNIT = 1;

    private final GlProgram consistencyProgram;
    private final GlTextureState textureState;
    private final GlFramebufferState framebufferState;
    private final int maxTextureSize;
    private int forwardFlowLocation = -1, backwardFlowLocation = -1;
    private int gridSizeLocation = -1, imageSizeLocation = -1, tileSizeLocation = -1;
    private int forwardEncodingLocation = -1, backwardEncodingLocation = -1;
    private int forwardRangeLocation = -1, backwardRangeLocation = -1;
    private int alphaLocation = -1, betaLocation = -1, minimumConfidenceLocation = -1;
    private boolean uniformLocationsReady;
    private final int[] handle = new int[1];

    private int framebuffer;
    private int[] forwardMasks = new int[0];
    private int[] backwardMasks = new int[0];
    private EngineConsistencyPlan plan;
    private boolean closed;

    EngineGpuConsistency(GlProgram consistencyProgram, GlTextureState textureState,
            GlFramebufferState framebufferState, int maxTextureSize) {
        if (consistencyProgram == null) throw new IllegalArgumentException("Consistency program is required");
        if (textureState == null || textureState.unitCount() <= BACKWARD_UNIT) {
            throw new IllegalArgumentException("Texture units zero and one must be tracked");
        }
        if (framebufferState == null) throw new IllegalArgumentException("Framebuffer state cache is required");
        if (maxTextureSize <= 0) throw new IllegalArgumentException("GPU texture-size limit must be positive");
        this.consistencyProgram = consistencyProgram;
        this.textureState = textureState;
        this.framebufferState = framebufferState;
        this.maxTextureSize = maxTextureSize;
    }

    /** Allocate both directional mask pyramids from the preflighted memory plan. */
    void configure(EngineConsistencyPlan nextPlan) {
        ensureOpen();
        if (nextPlan == null) throw new IllegalArgumentException("Consistency plan is required");
        if (!uniformLocationsReady) {
            forwardFlowLocation = consistencyProgram.location("forwardFlow");
            backwardFlowLocation = consistencyProgram.location("backwardFlow");
            gridSizeLocation = consistencyProgram.location("gridSize");
            imageSizeLocation = consistencyProgram.location("imageSize");
            tileSizeLocation = consistencyProgram.location("tileSize");
            forwardEncodingLocation = consistencyProgram.location("forwardEncoding");
            backwardEncodingLocation = consistencyProgram.location("backwardEncoding");
            forwardRangeLocation = consistencyProgram.location("forwardRange");
            backwardRangeLocation = consistencyProgram.location("backwardRange");
            alphaLocation = consistencyProgram.location("alpha");
            betaLocation = consistencyProgram.location("beta");
            minimumConfidenceLocation = consistencyProgram.location("minimumConfidence");
            uniformLocationsReady = true;
        }
        for (int i = 0; i < nextPlan.flowPlan.levelCount(); i++) {
            EngineFlowPlan.Level level = nextPlan.flowPlan.level(i);
            if (level.gridWidth <= 0 || level.gridHeight <= 0
                    || level.gridWidth > maxTextureSize || level.gridHeight > maxTextureSize) {
                throw new IllegalArgumentException("Consistency grid exceeds the GPU texture-size limit");
            }
        }

        releaseMasks();
        ensureFramebuffer();
        forwardMasks = new int[nextPlan.flowPlan.levelCount()];
        backwardMasks = new int[nextPlan.flowPlan.levelCount()];
        plan = nextPlan;
        try {
            for (int i = 0; i < forwardMasks.length; i++) {
                EngineFlowPlan.Level level = plan.flowPlan.level(i);
                forwardMasks[i] = allocateMask(level.gridWidth, level.gridHeight);
                backwardMasks[i] = allocateMask(level.gridWidth, level.gridHeight);
                if (forwardMasks[i] == 0 || backwardMasks[i] == 0) {
                    throw new IllegalStateException("Could not allocate directional consistency mask " + i);
                }
            }
            // Sampler units and tile size remain invariant until this plan is replaced.
            consistencyProgram.use();
            consistencyProgram.integer(forwardFlowLocation, FORWARD_UNIT);
            consistencyProgram.integer(backwardFlowLocation, BACKWARD_UNIT);
            consistencyProgram.integer(tileSizeLocation, nextPlan.flowPlan.tileSize);
        } catch (RuntimeException allocationFailure) {
            releaseMasks();
            throw allocationFailure;
        } finally {
            framebufferState.invalidateAll();
            textureState.invalidateAll();
        }
    }

    /**
     * flowEncoding: 0 = RGBA16F signed vectors, 1 = per-level RGBA8 signed codec.
     * maxBaseDisplacement must match the setting used by both EngineGpuFlow builds.
     * Each level is evaluated twice: A->B reliability and B->A reliability.
     */
    void build(int[] forwardFlows, int[] backwardFlows,
            int forwardEncoding, int backwardEncoding, int maxBaseDisplacement,
            float alpha, float beta, float minimumConfidence) {
        ensureOpen();
        if (plan == null || forwardMasks.length == 0 || backwardMasks.length == 0) {
            throw new IllegalStateException("Configure consistency targets before building");
        }
        validateInputs(forwardFlows, backwardFlows, forwardEncoding, backwardEncoding,
                maxBaseDisplacement, alpha, beta, minimumConfidence);

        try {
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            // Static samplers/grid were uploaded during configure(); thresholds remain tunable.
            consistencyProgram.use();
            consistencyProgram.scalar(alphaLocation, alpha);
            consistencyProgram.scalar(betaLocation, beta);
            consistencyProgram.scalar(minimumConfidenceLocation, minimumConfidence);
            // The common case stores both directions in the same texture format.
            // Upload the shared codec once; mixed-format fallbacks stay directional.
            boolean sharedEncoding = forwardEncoding == backwardEncoding;
            if (sharedEncoding) {
                consistencyProgram.integer(forwardEncodingLocation, forwardEncoding);
                consistencyProgram.integer(backwardEncodingLocation, backwardEncoding);
            }
            for (int i = forwardMasks.length - 1; i >= 0; i--) {
                EngineFlowPlan.Level level = plan.flowPlan.level(i);
                float range = Math.max(1,
                        (maxBaseDisplacement + level.levelScale - 1) / level.levelScale);
                // Geometry and range are shared by both directional masks at this level.
                consistencyProgram.vector(gridSizeLocation, level.gridWidth, level.gridHeight);
                consistencyProgram.vector(imageSizeLocation, level.imageWidth, level.imageHeight);
                consistencyProgram.scalar(forwardRangeLocation, range);
                consistencyProgram.scalar(backwardRangeLocation, range);
                drawMask(forwardMasks[i], level, forwardFlows[i], backwardFlows[i],
                        forwardEncoding, backwardEncoding, sharedEncoding);
                drawMask(backwardMasks[i], level, backwardFlows[i], forwardFlows[i],
                        backwardEncoding, forwardEncoding, sharedEncoding);
            }
            checkGlError("bidirectional consistency build");
        } finally {
            framebufferState.invalidateAll();
        }
    }

    /** Measure both directional consistency maps as one logical GPU stage. */
    void buildMeasured(int[] forwardFlows, int[] backwardFlows,
            int forwardEncoding, int backwardEncoding, int maxBaseDisplacement,
            float alpha, float beta, float minimumConfidence,
            EngineGlesTimerQueryAdapter timerQueries) {
        boolean measured = timerQueries != null
                && timerQueries.begin(EngineGpuStageCostModel.CONSISTENCY);
        try {
            build(forwardFlows, backwardFlows, forwardEncoding, backwardEncoding,
                    maxBaseDisplacement, alpha, beta, minimumConfidence);
        } finally {
            if (measured) timerQueries.end();
        }
    }

    private void drawMask(int output, EngineFlowPlan.Level level,
            int firstFlow, int secondFlow, int firstEncoding, int secondEncoding,
            boolean sharedEncoding) {
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                GL_TEXTURE_2D, output, 0);
        glViewport(0, 0, level.gridWidth, level.gridHeight);
        consistencyProgram.bindTexture(FORWARD_UNIT, GL_TEXTURE_2D, firstFlow);
        consistencyProgram.bindTexture(BACKWARD_UNIT, GL_TEXTURE_2D, secondFlow);
        if (!sharedEncoding) {
            consistencyProgram.integer(forwardEncodingLocation, firstEncoding);
            consistencyProgram.integer(backwardEncodingLocation, secondEncoding);
        }
        GlVideo.draw();
    }

    /** Reliability map in the first/forward source frame's coordinates. */
    int textureAt(int level) {
        ensureOpen();
        if (level < 0 || level >= forwardMasks.length) {
            throw new IndexOutOfBoundsException("Forward consistency level out of range: " + level);
        }
        return forwardMasks[level];
    }

    /** Reliability map in the second/backward source frame's coordinates. */
    int reverseTextureAt(int level) {
        ensureOpen();
        if (level < 0 || level >= backwardMasks.length) {
            throw new IndexOutOfBoundsException("Backward consistency level out of range: " + level);
        }
        return backwardMasks[level];
    }

    boolean isConfiguredFor(EngineFlowPlan expectedPlan) {
        ensureOpen();
        return expectedPlan != null && plan != null && plan.flowPlan == expectedPlan
                && forwardMasks.length == expectedPlan.levelCount()
                && backwardMasks.length == expectedPlan.levelCount();
    }

    int levelCount() {
        ensureOpen();
        return forwardMasks.length;
    }

    long reservedBytes() {
        ensureOpen();
        return plan == null ? 0L : plan.totalBytes;
    }

    private void validateInputs(int[] forwardFlows, int[] backwardFlows,
            int forwardEncoding, int backwardEncoding, int maxBaseDisplacement,
            float alpha, float beta, float minimumConfidence) {
        int count = forwardMasks.length;
        if (forwardFlows == null || backwardFlows == null
                || forwardFlows.length != count || backwardFlows.length != count) {
            throw new IllegalArgumentException("Forward/backward textures must match the flow plan");
        }
        if ((forwardEncoding != 0 && forwardEncoding != 1)
                || (backwardEncoding != 0 && backwardEncoding != 1)) {
            throw new IllegalArgumentException("Flow encoding must be RGBA16F (0) or RGBA8 (1)");
        }
        if (maxBaseDisplacement < 0 || maxBaseDisplacement > 64) {
            throw new IllegalArgumentException("Base displacement must be in [0, 64]");
        }
        if (!Float.isFinite(alpha) || alpha <= 0.0f || alpha > 64.0f
                || !Float.isFinite(beta) || beta < 0.0f || beta > 1.0f
                || !Float.isFinite(minimumConfidence)
                || minimumConfidence < 0.0f || minimumConfidence > 1.0f) {
            throw new IllegalArgumentException("Consistency thresholds are invalid");
        }
        for (int i = 0; i < count; i++) {
            if (forwardFlows[i] <= 0 || backwardFlows[i] <= 0
                    || forwardFlows[i] == backwardFlows[i]) {
                throw new IllegalArgumentException("Forward/backward texture handles must be distinct and valid");
            }
            for (int output : forwardMasks) {
                if (output != 0 && (forwardFlows[i] == output || backwardFlows[i] == output)) {
                    throw new IllegalArgumentException("Flow inputs must not alias consistency outputs");
                }
            }
            for (int output : backwardMasks) {
                if (output != 0 && (forwardFlows[i] == output || backwardFlows[i] == output)) {
                    throw new IllegalArgumentException("Flow inputs must not alias consistency outputs");
                }
            }
        }
    }

    private int allocateMask(int width, int height) {
        handle[0] = 0;
        glGenTextures(1, handle, 0);
        int texture = handle[0];
        if (texture == 0) return 0;
        try {
            bindTexture(texture);
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            checkGlError("allocate RGBA8 consistency mask");

            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, texture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Consistency target is not framebuffer-complete: 0x"
                        + Integer.toHexString(status));
            }
            return texture;
        } catch (RuntimeException failure) {
            deleteTexture(texture);
            throw failure;
        }
    }

    private void bindTexture(int texture) {
        if (textureState.needsActivate(FORWARD_UNIT)) {
            glActiveTexture(GL_TEXTURE0 + FORWARD_UNIT);
            textureState.markActivated(FORWARD_UNIT);
        }
        if (textureState.needsBind(FORWARD_UNIT, GL_TEXTURE_2D, texture)) {
            glBindTexture(GL_TEXTURE_2D, texture);
            textureState.markBound(FORWARD_UNIT, GL_TEXTURE_2D, texture);
        }
    }

    private void ensureFramebuffer() {
        if (framebuffer != 0) return;
        handle[0] = 0;
        glGenFramebuffers(1, handle, 0);
        framebuffer = handle[0];
        if (framebuffer == 0) {
            throw new IllegalStateException("Could not create consistency framebuffer");
        }
    }

    private void releaseMasks() {
        for (int texture : forwardMasks) deleteTexture(texture);
        for (int texture : backwardMasks) deleteTexture(texture);
        forwardMasks = new int[0];
        backwardMasks = new int[0];
        plan = null;
    }

    private void deleteTexture(int texture) {
        if (texture == 0) return;
        framebufferState.invalidateTexture(texture);
        textureState.invalidateTexture(texture);
        if (GlContext.isCurrentContextLost()) {
            abandonContext();
            GlContext.ensureCurrentContextAlive("texture deletion");
            return;
        }
        handle[0] = texture;
        glDeleteTextures(1, handle, 0);
    }

    private static void checkGlError(String operation) {
        GlContext.checkGlError(glGetError(), operation);
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Consistency backend is closed");
    }

    /** Drop Java-side handles after EGL_CONTEXT_LOST without issuing GLES calls. */
    void abandonContext() {
        if (closed) return;
        java.util.Arrays.fill(forwardMasks, 0);
        java.util.Arrays.fill(backwardMasks, 0);
        forwardMasks = new int[0];
        backwardMasks = new int[0];
        handle[0] = 0;
        framebuffer = 0;
        plan = null;
        framebufferState.invalidateAll();
        textureState.invalidateAll();
        closed = true;
    }

    @Override public void close() {
        if (closed) return;
        if (GlContext.isCurrentContextLost()) {
            abandonContext();
            return;
        }
        releaseMasks();
        if (framebuffer != 0) {
            handle[0] = framebuffer;
            glDeleteFramebuffers(1, handle, 0);
            framebuffer = 0;
        }
        framebufferState.invalidateAll();
        textureState.invalidateAll();
        closed = true;
    }
}
