package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

/**
 * Experimental GLES 3.0 owner for reusable MotionFG 1.4.0 flow-field targets.
 * All methods must run on the owning GL thread and EGL context. This class
 * submits coarse-to-fine passes only; it performs no CPU readback or GPU wait
 * and is used by the opt-in MotionFG 1.4 preview coordinator.
 */
final class EngineGpuFlow implements AutoCloseable {
    private static final int PREVIOUS_UNIT = 0;
    private static final int CURRENT_UNIT = 1;
    private static final int COARSE_UNIT = 2;

    private final GlProgram flowProgram;
    private final GlTextureState textureState;
    private final GlFramebufferState framebufferState;
    private final int maxTextureSize;
    private final int[] handle = new int[1];
    private int framebuffer;
    private int[] flowTextures = new int[0];
    private int flowInternalFormat;
    private int flowEncoding;
    private EngineFlowPlan plan;
    private boolean closed;
    private float[] learnedResearchWeights;

    EngineGpuFlow(GlProgram flowProgram, GlTextureState textureState,
            GlFramebufferState framebufferState, int maxTextureSize) {
        if (flowProgram == null) throw new IllegalArgumentException("Flow program is required");
        if (textureState == null || textureState.unitCount() <= COARSE_UNIT) {
            throw new IllegalArgumentException("Texture units zero through two must be tracked");
        }
        if (framebufferState == null) throw new IllegalArgumentException("Framebuffer state cache is required");
        if (maxTextureSize <= 0) throw new IllegalArgumentException("GPU texture-size limit must be positive");
        this.flowProgram = flowProgram;
        this.textureState = textureState;
        this.framebufferState = framebufferState;
        this.maxTextureSize = maxTextureSize;
    }

    /** Allocate all flow grids up front; no allocation occurs in build(). */
    void configure(EngineFlowPlan nextPlan) {
        ensureOpen();
        if (nextPlan == null) throw new IllegalArgumentException("Flow plan is required");
        for (int i = 0; i < nextPlan.levelCount(); i++) {
            EngineFlowPlan.Level level = nextPlan.level(i);
            if (level.gridWidth <= 0 || level.gridHeight <= 0
                    || level.gridWidth > maxTextureSize || level.gridHeight > maxTextureSize) {
                throw new IllegalArgumentException("Flow grid exceeds the GPU texture-size limit");
            }
        }
        releaseLevels();
        flowInternalFormat = 0;
        flowEncoding = 0;
        ensureFramebuffer();
        framebufferState.invalidateAll();
        textureState.invalidateAll();
        try {
            int selectedFormat = supportsRenderableFormat(GL_RGBA16F) ? GL_RGBA16F : GL_RGBA8;
            if (selectedFormat == GL_RGBA8 && !supportsRenderableFormat(GL_RGBA8)) {
                throw new IllegalStateException("Neither RGBA16F nor RGBA8 is framebuffer-renderable");
            }
            try {
                allocateFlowLevels(nextPlan, selectedFormat);
            } catch (RuntimeException highPrecisionFailure) {
                if (selectedFormat != GL_RGBA16F || !supportsRenderableFormat(GL_RGBA8)) {
                    throw highPrecisionFailure;
                }
                releaseLevels();
                selectedFormat = GL_RGBA8;
                allocateFlowLevels(nextPlan, selectedFormat);
            }
            flowInternalFormat = selectedFormat;
            flowEncoding = selectedFormat == GL_RGBA8 ? 1 : 0;
        } finally {
            framebufferState.invalidateAll();
            textureState.invalidateAll();
        }
    }

    /** Set only on a fresh research pipeline, before timing calibration. */
    void configureLearnedResearch(EngineNeuralFgFrameReference.LearnedMotion model) {
        ensureOpen();
        if(model==null)throw new IllegalArgumentException("Research model required");
        learnedResearchWeights=model.gpuCoefficients();
    }

    /** Arrays are source-first; dispatch walks from the coarsest level to level zero. */
    void build(int[] previousLuma, int[] currentLuma, int coarseSearchRadius,
            int refineSearchRadius, int patchRadius, int maxBaseDisplacement) {
        build(previousLuma,currentLuma,coarseSearchRadius,refineSearchRadius,
                patchRadius,maxBaseDisplacement,0,0);
    }

    void build(int[] previousLuma, int[] currentLuma, int coarseSearchRadius,
            int refineSearchRadius, int patchRadius, int maxBaseDisplacement,
            int previousColor,int currentColor) {
        ensureOpen();
        if (plan == null || flowTextures.length == 0) {
            throw new IllegalStateException("Configure flow targets before building");
        }
        validateInputs(previousLuma, currentLuma);
        if(learnedResearchWeights!=null){
            if(previousColor<=0||currentColor<=0)
                throw new IllegalArgumentException("Learned RGB motion requires original color textures");
            for(int output:flowTextures)if(previousColor==output||currentColor==output)
                throw new IllegalArgumentException("Color inputs must not alias flow outputs");
        }
        if (coarseSearchRadius < 1 || coarseSearchRadius > 8
                || refineSearchRadius < 1 || refineSearchRadius > 8) {
            throw new IllegalArgumentException("Search radii must be in [1, 8]");
        }
        if (patchRadius < 1 || patchRadius > 2) {
            throw new IllegalArgumentException("Patch radius must be in [1, 2]");
        }
        if (maxBaseDisplacement < 0 || maxBaseDisplacement > 64) {
            throw new IllegalArgumentException("Base displacement must be in [0, 64]");
        }
        try {
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            for (int i = flowTextures.length - 1; i >= 0; i--) {
                EngineFlowPlan.Level level = plan.level(i);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                        GL_TEXTURE_2D, flowTextures[i], 0);
                glViewport(0, 0, level.gridWidth, level.gridHeight);
                flowProgram.use();
                boolean learned=i==0 && learnedResearchWeights!=null
                        && level.imageWidth>=3 && level.imageHeight>=3;
                // Same sampler units, same dimensions, no extra intermediate textures.
                flowProgram.texture("previousLuma", PREVIOUS_UNIT, GL_TEXTURE_2D,
                        learned?previousColor:previousLuma[i]);
                flowProgram.texture("currentLuma", CURRENT_UNIT, GL_TEXTURE_2D,
                        learned?currentColor:currentLuma[i]);
                boolean hasPrior = i < flowTextures.length - 1;
                int priorTexture = hasPrior ? flowTextures[i + 1] : previousLuma[i];
                flowProgram.texture("coarseFlow", COARSE_UNIT, GL_TEXTURE_2D, priorTexture);
                flowProgram.integer("hasPrior", hasPrior ? 1 : 0);
                flowProgram.integer("flowEncoding", flowEncoding);
                flowProgram.vector("flowGridSize", level.gridWidth, level.gridHeight);
                flowProgram.integer("tileSize", plan.tileSize);
                flowProgram.integer("searchRadius",
                        hasPrior ? refineSearchRadius : coarseSearchRadius);
                flowProgram.integer("patchRadius", patchRadius);
                // Current Native policy uses radius 2; Performance uses radius 1.
                // Preserve SAD on Performance. Small pyramid levels retain SAD
                // because a full correlation footprint cannot be formed reliably.
                flowProgram.integer("matchingMode",
                        patchRadius == 2 && level.imageWidth >= 8 && level.imageHeight >= 8 ? 1 : 0);
                if(learned){
                    flowProgram.learnedMotionWeights(learnedResearchWeights);
                    flowProgram.integer("matchingMode",2);
                    flowProgram.integer("patchRadius",1);
                }
                flowProgram.integer("levelScale", level.levelScale);
                flowProgram.integer("maxBaseDisplacement", maxBaseDisplacement);
                GlVideo.draw();
            }
            checkGlError("flow build");
        } finally {
            framebufferState.invalidateAll();
        }
    }

    boolean isConfiguredFor(EngineFlowPlan expectedPlan) {
        ensureOpen();
        return expectedPlan != null && plan == expectedPlan
                && flowTextures.length == expectedPlan.levelCount();
    }

    int textureAt(int level) {
        ensureOpen();
        if (level < 0 || level >= flowTextures.length) {
            throw new IndexOutOfBoundsException("Flow level out of range: " + level);
        }
        return flowTextures[level];
    }

    int levelCount() {
        ensureOpen();
        return flowTextures.length;
    }

    String storageMode() {
        ensureOpen();
        if (flowInternalFormat == GL_RGBA16F) return "RGBA16F";
        if (flowInternalFormat == GL_RGBA8) return "RGBA8_ENCODED";
        return "UNCONFIGURED";
    }

    boolean usesEncodedFlow() {
        ensureOpen();
        return flowEncoding != 0;
    }

    private void validateInputs(int[] previousLuma, int[] currentLuma) {
        if (previousLuma == null || currentLuma == null
                || previousLuma.length != flowTextures.length
                || currentLuma.length != flowTextures.length) {
            throw new IllegalArgumentException("Previous/current luma arrays must match the flow plan");
        }
        for (int i = 0; i < flowTextures.length; i++) {
            if (previousLuma[i] <= 0 || currentLuma[i] <= 0) {
                throw new IllegalArgumentException("Luma texture handles must be valid");
            }
            for (int output : flowTextures) {
                if (previousLuma[i] == output || currentLuma[i] == output) {
                    throw new IllegalArgumentException("Luma inputs must not alias flow output textures");
                }
            }
        }
    }

    private void allocateFlowLevels(EngineFlowPlan nextPlan, int internalFormat) {
        plan = nextPlan;
        flowTextures = new int[nextPlan.levelCount()];
        try {
            for (int i = 0; i < flowTextures.length; i++) {
                flowTextures[i] = allocateLevel(nextPlan.level(i), internalFormat);
                if (flowTextures[i] == 0) {
                    throw new IllegalStateException("Could not allocate flow grid " + i);
                }
            }
        } catch (RuntimeException failure) {
            releaseLevels();
            throw failure;
        }
    }

    /** Probe actual attachment support on the active EGL context; setup only. */
    private boolean supportsRenderableFormat(int internalFormat) {
        handle[0] = 0;
        glGenTextures(1, handle, 0);
        int texture = handle[0];
        if (texture == 0) return false;
        try {
            bindTexture(texture);
            glTexStorage2D(GL_TEXTURE_2D, 1, internalFormat, 1, 1);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            int allocationError = glGetError();
            GlContext.throwIfContextLost(allocationError, "flow target allocation probe");
            if (allocationError != GL_NO_ERROR) {
                drainGlErrors();
                return false;
            }
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, texture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            int error = glGetError();
            GlContext.throwIfContextLost(error, "flow framebuffer probe");
            if (error != GL_NO_ERROR) {
                drainGlErrors();
                return false;
            }
            return status == GL_FRAMEBUFFER_COMPLETE;
        } catch (GlContext.EglException contextFailure) {
            throw contextFailure;
        } catch (RuntimeException unsupported) {
            drainGlErrors();
            return false;
        } finally {
            deleteTexture(texture);
            framebufferState.invalidateAll();
            textureState.invalidateAll();
        }
    }

    private static void drainGlErrors() {
        for (int i = 0; i < 8; i++) {
            int error = glGetError();
            GlContext.throwIfContextLost(error, "flow probe error drain");
            if (error == GL_NO_ERROR) return;
        }
    }

    private int allocateLevel(EngineFlowPlan.Level level, int internalFormat) {
        handle[0] = 0;
        glGenTextures(1, handle, 0);
        int texture = handle[0];
        if (texture == 0) return 0;
        try {
            bindTexture(texture);
            glTexStorage2D(GL_TEXTURE_2D, 1, internalFormat, level.gridWidth, level.gridHeight);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            checkGlError(internalFormat == GL_RGBA16F ? "allocate RGBA16F flow target" : "allocate RGBA8 flow target");
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Flow target is not framebuffer-complete: 0x"
                        + Integer.toHexString(status));
            }
            return texture;
        } catch (RuntimeException failure) {
            deleteTexture(texture);
            throw failure;
        }
    }

    private void bindTexture(int texture) {
        if (textureState.needsActivate(PREVIOUS_UNIT)) {
            glActiveTexture(GL_TEXTURE0 + PREVIOUS_UNIT);
            textureState.markActivated(PREVIOUS_UNIT);
        }
        if (textureState.needsBind(PREVIOUS_UNIT, GL_TEXTURE_2D, texture)) {
            glBindTexture(GL_TEXTURE_2D, texture);
            textureState.markBound(PREVIOUS_UNIT, GL_TEXTURE_2D, texture);
        }
    }

    private void ensureFramebuffer() {
        if (framebuffer != 0) return;
        handle[0] = 0;
        glGenFramebuffers(1, handle, 0);
        framebuffer = handle[0];
        if (framebuffer == 0) throw new IllegalStateException("Could not create flow framebuffer");
    }

    private void releaseLevels() {
        if (flowTextures.length != 0) {
            for (int texture : flowTextures) deleteTexture(texture);
        }
        flowTextures = new int[0];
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
        if (closed) throw new IllegalStateException("Flow backend is closed");
    }

    /** Drop Java-side handles after EGL_CONTEXT_LOST without issuing GLES calls. */
    void abandonContext() {
        if (closed) return;
        java.util.Arrays.fill(flowTextures, 0);
        flowTextures = new int[0];
        handle[0] = 0;
        framebuffer = 0;
        flowInternalFormat = 0;
        flowEncoding = 0;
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
        releaseLevels();
        if (framebuffer != 0) {
            handle[0] = framebuffer;
            glDeleteFramebuffers(1, handle, 0);
            framebuffer = 0;
        }
        framebufferState.invalidateAll();
        closed = true;
    }
}
