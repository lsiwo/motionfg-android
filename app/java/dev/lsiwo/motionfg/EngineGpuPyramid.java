package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

/**
 * Experimental GLES 3.0 owner for MotionFG 1.4.0's reusable R8 luma pyramid.
 *
 * The caller owns the linked shader program and must create this object, use it,
 * reconfigure it and close it on the same GL thread/EGL context. This class
 * performs no CPU readback, waits or frame pacing; it only submits full-screen
 * pyramid passes for the opt-in MotionFG 1.4 preview coordinator.
 */
final class EngineGpuPyramid implements AutoCloseable {
    private static final int TEXTURE_UNIT = 0;
    private final GlProgram reductionProgram;
    private final GlTextureState textureState;
    private final GlFramebufferState framebufferState;
    private final int maxTextureSize;
    private int sourceLocation = -1;
    private boolean uniformLocationReady;
    private final int[] handle = new int[1];
    private int framebuffer;
    private int[] levels = new int[0];
    private EnginePyramidPlan plan;
    private boolean closed;

    EngineGpuPyramid(GlProgram reductionProgram, GlTextureState textureState,
            GlFramebufferState framebufferState, int maxTextureSize) {
        if (reductionProgram == null) throw new IllegalArgumentException("Pyramid reduction program is required");
        if (textureState == null || textureState.unitCount() <= TEXTURE_UNIT) {
            throw new IllegalArgumentException("Texture unit zero must be tracked");
        }
        if (framebufferState == null) throw new IllegalArgumentException("Framebuffer state cache is required");
        if (maxTextureSize <= 0) throw new IllegalArgumentException("GPU texture-size limit must be positive");
        this.reductionProgram = reductionProgram;
        this.textureState = textureState;
        this.framebufferState = framebufferState;
        this.maxTextureSize = maxTextureSize;
    }

    /** Allocate levels from a preflighted plan without transient double allocation. */
    void configure(EnginePyramidPlan nextPlan) {
        ensureOpen();
        if (nextPlan == null) throw new IllegalArgumentException("Pyramid plan is required");
        if (!uniformLocationReady) {
            sourceLocation = reductionProgram.location("source");
            uniformLocationReady = true;
        }
        if (nextPlan.levelCount() == 0) {
            throw new IllegalArgumentException("Pyramid plan contains no downsample levels");
        }
        if (nextPlan.sourceWidth > maxTextureSize || nextPlan.sourceHeight > maxTextureSize) {
            throw new IllegalArgumentException("Pyramid source exceeds the GPU texture-size limit");
        }
        for (int i = 0; i < nextPlan.levelCount(); i++) {
            EnginePyramidPlan.Level level = nextPlan.level(i);
            if (level.width <= 0 || level.height <= 0
                    || level.width > maxTextureSize || level.height > maxTextureSize) {
                throw new IllegalArgumentException("Pyramid level exceeds the GPU texture-size limit");
            }
        }

        releaseLevels();
        ensureFramebuffer();
        levels = new int[nextPlan.levelCount()];
        plan = nextPlan;
        try {
            for (int i = 0; i < levels.length; i++) {
                EnginePyramidPlan.Level level = plan.level(i);
                levels[i] = allocateLevel(level.width, level.height);
                if (levels[i] == 0) {
                    throw new IllegalStateException("Could not allocate R8 pyramid level " + i);
                }
            }
            reductionProgram.use();
            reductionProgram.integer(sourceLocation, TEXTURE_UNIT);
        } catch (RuntimeException allocationFailure) {
            releaseLevels();
            throw allocationFailure;
        } finally {
            // The main renderer shares this cache; force it to rebind its own target.
            framebufferState.invalidateAll();
        }
    }

    /** Build all levels from a distinct GL_TEXTURE_2D source in this EGL context. */
    void build(int sourceTexture) {
        ensureOpen();
        if (plan == null || levels.length == 0) {
            throw new IllegalStateException("Configure the pyramid before building it");
        }
        if (sourceTexture <= 0) throw new IllegalArgumentException("Source texture must be valid");
        for (int output : levels) {
            if (output == sourceTexture) {
                throw new IllegalArgumentException("Pyramid input and output textures must not alias");
            }
        }

        int input = sourceTexture;
        try {
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            // The source sampler was uploaded during configure().
            reductionProgram.use();
            for (int i = 0; i < levels.length; i++) {
                EnginePyramidPlan.Level size = plan.level(i);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                        GL_TEXTURE_2D, levels[i], 0);
                glViewport(0, 0, size.width, size.height);
                reductionProgram.bindTexture(TEXTURE_UNIT, GL_TEXTURE_2D, input);
                GlVideo.draw();
                input = levels[i];
            }
            // Framebuffer completeness was validated once when each texture was allocated.
            // Keep the frame hot path to one GL error poll after the whole pyramid is submitted.
            checkGlError("pyramid build");
        } finally {
            // No readback/fence wait: later GPU commands remain naturally ordered.
            // Invalidate because GlVideo owns a different framebuffer target/cache view.
            framebufferState.invalidateAll();
        }
    }

    boolean isConfiguredFor(EnginePyramidPlan expectedPlan) {
        ensureOpen();
        return expectedPlan != null && plan == expectedPlan
                && levels.length == expectedPlan.levelCount();
    }

    int levelCount() {
        ensureOpen();
        return levels.length;
    }

    int textureAt(int level) {
        ensureOpen();
        if (level < 0 || level >= levels.length) {
            throw new IndexOutOfBoundsException("Pyramid level out of range: " + level);
        }
        return levels[level];
    }

    int sourceWidth() {
        ensureOpen();
        return plan == null ? 0 : plan.sourceWidth;
    }

    int sourceHeight() {
        ensureOpen();
        return plan == null ? 0 : plan.sourceHeight;
    }

    private int allocateLevel(int width, int height) {
        handle[0] = 0;
        glGenTextures(1, handle, 0);
        int texture = handle[0];
        if (texture == 0) return 0;
        try {
            bindTexture(texture);
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8, width, height);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            checkGlError("allocate R8 level " + width + "x" + height);

            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, texture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("R8 pyramid target is not framebuffer-complete: 0x"
                        + Integer.toHexString(status));
            }
            return texture;
        } catch (RuntimeException failure) {
            deleteTexture(texture);
            throw failure;
        }
    }

    private void bindTexture(int texture) {
        if (textureState.needsActivate(TEXTURE_UNIT)) {
            glActiveTexture(GL_TEXTURE0 + TEXTURE_UNIT);
            textureState.markActivated(TEXTURE_UNIT);
        }
        if (textureState.needsBind(TEXTURE_UNIT, GL_TEXTURE_2D, texture)) {
            glBindTexture(GL_TEXTURE_2D, texture);
            textureState.markBound(TEXTURE_UNIT, GL_TEXTURE_2D, texture);
        }
    }

    private void ensureFramebuffer() {
        if (framebuffer != 0) return;
        handle[0] = 0;
        glGenFramebuffers(1, handle, 0);
        framebuffer = handle[0];
        if (framebuffer == 0) throw new IllegalStateException("Could not create pyramid framebuffer");
    }

    private void releaseLevels() {
        if (levels.length != 0) {
            for (int texture : levels) deleteTexture(texture);
        }
        levels = new int[0];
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
        if (closed) throw new IllegalStateException("Pyramid backend is closed");
    }

    /** Drop Java-side handles after EGL_CONTEXT_LOST without issuing GLES calls. */
    void abandonContext() {
        if (closed) return;
        java.util.Arrays.fill(levels, 0);
        levels = new int[0];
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
