package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

/**
 * Two reusable full-resolution R8 luma targets for one source-frame pair.
 *
 * The captured color frames remain owned by GlVideo. This owner extracts their
 * luminance on the GPU with the existing color-to-luma shader and keeps exactly
 * two R8 textures, matching EngineGpuFrameMemoryPlan.sourceLumaBytes. There is
 * no CPU readback and no per-frame texture or array allocation.
 *
 * All methods are confined to the same current EGL context and GL thread as the
 * supplied program and state caches.
 */
final class EngineGpuLumaPair implements AutoCloseable {
    private static final int SOURCE_UNIT = 0;

    private final GlProgram lumaProgram;
    private final GlTextureState textureState;
    private final GlFramebufferState framebufferState;
    private final int maxTextureSize;
    private final boolean pqInput;
    private int sourceLocation = -1;
    private int tapLocation = -1;
    private int monochromeLocation = -1;
    private int engineHdrLocation = -1;
    private boolean uniformLocationsReady;
    private final int[] textures = new int[2];
    private final int[] handle = new int[1];

    private int framebuffer;
    private int width, height;
    private EngineGpuFrameMemoryPlan memoryPlan;
    private boolean textureBAliasesA;
    private boolean closed;

    EngineGpuLumaPair(GlProgram lumaProgram, GlTextureState textureState,
            GlFramebufferState framebufferState, int maxTextureSize, boolean pqInput) {
        if (lumaProgram == null) throw new IllegalArgumentException("Luma extraction program is required");
        if (textureState == null || textureState.unitCount() <= SOURCE_UNIT) {
            throw new IllegalArgumentException("Texture unit zero must be tracked");
        }
        if (framebufferState == null) throw new IllegalArgumentException("Framebuffer state cache is required");
        if (maxTextureSize <= 0) throw new IllegalArgumentException("GPU texture-size limit must be positive");
        this.lumaProgram = lumaProgram;
        this.textureState = textureState;
        this.framebufferState = framebufferState;
        this.maxTextureSize = maxTextureSize;
        this.pqInput = pqInput;
    }

    /** Allocate exactly two full-resolution R8 textures from the preflighted plan. */
    void configure(EngineGpuFrameMemoryPlan nextPlan) {
        ensureOpen();
        if (nextPlan == null) throw new IllegalArgumentException("Frame memory plan is required");
        if (!uniformLocationsReady) {
            sourceLocation = lumaProgram.location("source");
            tapLocation = lumaProgram.location("tap");
            monochromeLocation = lumaProgram.location("monochrome");
            engineHdrLocation = lumaProgram.location("engineHdr");
            uniformLocationsReady = true;
        }
        int nextWidth = nextPlan.pyramidPlan.sourceWidth;
        int nextHeight = nextPlan.pyramidPlan.sourceHeight;
        if (nextWidth <= 0 || nextHeight <= 0
                || nextWidth > maxTextureSize || nextHeight > maxTextureSize) {
            throw new IllegalArgumentException("Luma source exceeds the GPU texture-size limit");
        }
        if (textures[0] != 0 && textures[1] != 0
                && width == nextWidth && height == nextHeight) {
            memoryPlan = nextPlan;
            uploadStaticUniforms();
            return;
        }

        releaseTextures();
        ensureFramebuffer();
        width = nextWidth;
        height = nextHeight;
        try {
            textures[0] = allocateTexture();
            textures[1] = allocateTexture();
            if (textures[0] == 0 || textures[1] == 0 || textures[0] == textures[1]) {
                throw new IllegalStateException("Could not allocate two distinct full-resolution luma targets");
            }
            memoryPlan = nextPlan;
            uploadStaticUniforms();
        } catch (RuntimeException failure) {
            releaseTextures();
            throw failure;
        } finally {
            framebufferState.invalidateAll();
        }
    }

    /** Upload values fixed for this configured source size and transfer mode. */
    private void uploadStaticUniforms() {
        lumaProgram.use();
        lumaProgram.integer(sourceLocation, SOURCE_UNIT);
        lumaProgram.vector(tapLocation, 0.23f / width, 0.23f / height);
        lumaProgram.integer(monochromeLocation, 0);
        lumaProgram.integer(engineHdrLocation, pqInput ? 1 : 0);
    }

    /**
     * Extract both luma inputs. frameA and frameB are caller-owned full-resolution
     * GL_TEXTURE_2D color textures; identical source handles are allowed for a
     * repeated/static frame, but neither may alias one of the R8 output targets.
     */
    void build(int frameA, int frameB) {
        ensureOpen();
        if (memoryPlan == null || textures[0] == 0 || textures[1] == 0) {
            throw new IllegalStateException("Configure the luma pair before building it");
        }
        if (frameA <= 0 || frameB <= 0
                || frameA == textures[0] || frameA == textures[1]
                || frameB == textures[0] || frameB == textures[1]) {
            throw new IllegalArgumentException("Color source textures must be valid and distinct from luma outputs");
        }

        try {
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            // Sampler/conversion uniforms were uploaded during configure().
            lumaProgram.use();
            textureBAliasesA = false;
            drawLuma(textures[0], frameA);
            if (frameA == frameB) {
                // A repeated/static source handle contains identical pixels; reuse its luma target.
                textureBAliasesA = true;
            } else {
                drawLuma(textures[1], frameB);
            }
            checkGlError("full-resolution luma pair build");
        } finally {
            framebufferState.invalidateAll();
        }
    }

    int textureA() {
        ensureOpen();
        if (textures[0] == 0) throw new IllegalStateException("Luma pair is not configured");
        return textures[0];
    }

    int textureB() {
        ensureOpen();
        if (textures[1] == 0) throw new IllegalStateException("Luma pair is not configured");
        return textureBAliasesA ? textures[0] : textures[1];
    }

    boolean isConfiguredFor(EngineGpuFrameMemoryPlan expectedPlan) {
        ensureOpen();
        return expectedPlan != null && memoryPlan == expectedPlan
                && textures[0] != 0 && textures[1] != 0
                && width == expectedPlan.pyramidPlan.sourceWidth
                && height == expectedPlan.pyramidPlan.sourceHeight;
    }

    private void drawLuma(int output, int source) {
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                GL_TEXTURE_2D, output, 0);
        glViewport(0, 0, width, height);
        lumaProgram.bindTexture(SOURCE_UNIT, GL_TEXTURE_2D, source);
        GlVideo.draw();
    }

    private int allocateTexture() {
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
            checkGlError("allocate full-resolution R8 luma texture");

            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, texture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Full-resolution R8 luma target is not framebuffer-complete: 0x"
                        + Integer.toHexString(status));
            }
            return texture;
        } catch (RuntimeException failure) {
            deleteTexture(texture);
            throw failure;
        }
    }

    private void bindTexture(int texture) {
        if (textureState.needsActivate(SOURCE_UNIT)) {
            glActiveTexture(GL_TEXTURE0 + SOURCE_UNIT);
            textureState.markActivated(SOURCE_UNIT);
        }
        if (textureState.needsBind(SOURCE_UNIT, GL_TEXTURE_2D, texture)) {
            glBindTexture(GL_TEXTURE_2D, texture);
            textureState.markBound(SOURCE_UNIT, GL_TEXTURE_2D, texture);
        }
    }

    private void ensureFramebuffer() {
        if (framebuffer != 0) return;
        handle[0] = 0;
        glGenFramebuffers(1, handle, 0);
        framebuffer = handle[0];
        if (framebuffer == 0) throw new IllegalStateException("Could not create luma-pair framebuffer");
    }

    private void releaseTextures() {
        deleteTexture(textures[0]);
        deleteTexture(textures[1]);
        textures[0] = textures[1] = 0;
        width = height = 0;
        memoryPlan = null;
        textureBAliasesA = false;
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
        if (closed) throw new IllegalStateException("Luma-pair backend is closed");
    }

    /**
     * Drop Java-side handles after EGL_CONTEXT_LOST. This method deliberately
     * performs no GLES calls; a lost context must never receive GL deletes.
     */
    void abandonContext() {
        if (closed) return;
        textures[0] = textures[1] = 0;
        handle[0] = 0;
        framebuffer = 0;
        width = height = 0;
        memoryPlan = null;
        textureBAliasesA = false;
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
        releaseTextures();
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
