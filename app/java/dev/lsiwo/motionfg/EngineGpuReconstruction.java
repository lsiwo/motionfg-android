package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

/**
 * Experimental GLES 3.0 owner for a reusable bidirectional reconstruction target.
 *
 * The caller supplies full-resolution (level-zero) forward/backward flow textures
 * and separate A/B-coordinate consistency masks for the same captured frame pair. All calls must run
 * on the owning GL thread/EGL context. This pass performs no CPU readback, fence
 * wait, or per-frame texture allocation and is used by the opt-in MotionFG 1.4 preview.
 */
final class EngineGpuReconstruction implements AutoCloseable {
    private static final int FRAME_A_UNIT = 0;
    private static final int FRAME_B_UNIT = 1;
    private static final int FORWARD_UNIT = 2;
    private static final int BACKWARD_UNIT = 3;
    private static final int CONSISTENCY_A_UNIT = 4;
    private static final int CONSISTENCY_B_UNIT = 5;

    private final GlProgram reconstructionProgram;
    private final GlTextureState textureState;
    private final GlFramebufferState framebufferState;
    private final int maxTextureSize;
    private int frameALocation = -1, frameBLocation = -1;
    private int forwardFlowLocation = -1, backwardFlowLocation = -1;
    private int consistencyALocation = -1, consistencyBLocation = -1;
    private int imageSizeLocation = -1, tileSizeLocation = -1;
    private int forwardEncodingLocation = -1, backwardEncodingLocation = -1;
    private int forwardRangeLocation = -1, backwardRangeLocation = -1;
    private int phaseLocation = -1, hdrLocation = -1;
    private boolean uniformLocationsReady;
    private final int[] handle = new int[1];

    private int framebuffer;
    private int outputTexture;
    private int width;
    private int height;
    private int tileSize;
    private int outputFormat;
    private boolean closed;

    EngineGpuReconstruction(GlProgram reconstructionProgram,
            GlTextureState textureState, GlFramebufferState framebufferState,
            int maxTextureSize) {
        if (reconstructionProgram == null) {
            throw new IllegalArgumentException("Reconstruction program is required");
        }
        if (textureState == null || textureState.unitCount() <= CONSISTENCY_B_UNIT) {
            throw new IllegalArgumentException("Texture units zero through five must be tracked");
        }
        if (framebufferState == null) {
            throw new IllegalArgumentException("Framebuffer state cache is required");
        }
        if (maxTextureSize <= 0) {
            throw new IllegalArgumentException("GPU texture-size limit must be positive");
        }
        this.reconstructionProgram = reconstructionProgram;
        this.textureState = textureState;
        this.framebufferState = framebufferState;
        this.maxTextureSize = maxTextureSize;
    }

    /**
     * Allocate the output once for this capture size. RGBA16F is preferred for
     * HDR headroom; RGBA8 is the lower-precision fallback when renderable on the active GLES 3 driver
     * without a usable half-float color attachment.
     */
    void configure(int requestedWidth, int requestedHeight, int requestedTileSize) {
        ensureOpen();
        if (requestedWidth <= 0 || requestedHeight <= 0
                || requestedWidth > maxTextureSize || requestedHeight > maxTextureSize) {
            throw new IllegalArgumentException("Reconstruction size exceeds GPU limits");
        }
        if (requestedTileSize < 8 || requestedTileSize > 64) {
            throw new IllegalArgumentException("Tile size must be in [8, 64]");
        }
        if (!uniformLocationsReady) {
            frameALocation = reconstructionProgram.location("frameA");
            frameBLocation = reconstructionProgram.location("frameB");
            forwardFlowLocation = reconstructionProgram.location("forwardFlow");
            backwardFlowLocation = reconstructionProgram.location("backwardFlow");
            consistencyALocation = reconstructionProgram.location("consistencyA");
            consistencyBLocation = reconstructionProgram.location("consistencyB");
            imageSizeLocation = reconstructionProgram.location("imageSize");
            tileSizeLocation = reconstructionProgram.location("tileSize");
            forwardEncodingLocation = reconstructionProgram.location("forwardEncoding");
            backwardEncodingLocation = reconstructionProgram.location("backwardEncoding");
            forwardRangeLocation = reconstructionProgram.location("forwardRange");
            backwardRangeLocation = reconstructionProgram.location("backwardRange");
            phaseLocation = reconstructionProgram.location("phase");
            hdrLocation = reconstructionProgram.location("hdr");
            uniformLocationsReady = true;
        }
        if (outputTexture != 0 && width == requestedWidth && height == requestedHeight
                && tileSize == requestedTileSize) {
            return;
        }

        releaseOutput();
        ensureFramebuffer();
        framebufferState.invalidateAll();
        textureState.invalidateAll();

        int selectedFormat = supportsRenderableFormat(GL_RGBA16F) ? GL_RGBA16F : GL_RGBA8;
        if (selectedFormat == GL_RGBA8 && !supportsRenderableFormat(GL_RGBA8)) {
            throw new IllegalStateException("Neither RGBA16F nor RGBA8 is framebuffer-renderable");
        }
        try {
            outputTexture = allocateOutput(requestedWidth, requestedHeight, selectedFormat);
        } catch (RuntimeException highPrecisionFailure) {
            if (selectedFormat != GL_RGBA16F || !supportsRenderableFormat(GL_RGBA8)) {
                throw highPrecisionFailure;
            }
            releaseOutput();
            selectedFormat = GL_RGBA8;
            outputTexture = allocateOutput(requestedWidth, requestedHeight, selectedFormat);
        }
        if (outputTexture == 0) {
            throw new IllegalStateException("Could not allocate reconstruction output");
        }
        width = requestedWidth;
        height = requestedHeight;
        tileSize = requestedTileSize;
        outputFormat = selectedFormat;
        framebufferState.invalidateAll();
        textureState.invalidateAll();
    }

    /**
     * Submit one reconstruction pass. Flow and mask inputs must be the level-zero
     * textures whose vectors are expressed in full-resolution image pixels.
     * Encoding: 0 = signed RGBA16F vectors; 1 = per-level encoded RGBA8 vectors.
     * The supplied range for each flow must match the codec used to produce it.
     */
    int build(int frameA, int frameB, int forwardFlow, int backwardFlow,
            int consistencyMaskA, int consistencyMaskB,
            int forwardEncoding, int backwardEncoding,
            float forwardRange, float backwardRange, float phase, boolean hdrOutput) {
        ensureOpen();
        if (outputTexture == 0) {
            throw new IllegalStateException("Configure reconstruction output before building");
        }
        if (frameA <= 0 || frameB <= 0 || forwardFlow <= 0
                || backwardFlow <= 0 || consistencyMaskA <= 0 || consistencyMaskB <= 0) {
            throw new IllegalArgumentException("All reconstruction input textures must be valid");
        }
        if (frameA == frameB || frameA == forwardFlow || frameA == backwardFlow
                || frameA == consistencyMaskA || frameA == consistencyMaskB
                || frameB == forwardFlow || frameB == backwardFlow
                || frameB == consistencyMaskA || frameB == consistencyMaskB
                || forwardFlow == backwardFlow || forwardFlow == consistencyMaskA
                || forwardFlow == consistencyMaskB || backwardFlow == consistencyMaskA
                || backwardFlow == consistencyMaskB || consistencyMaskA == consistencyMaskB) {
            throw new IllegalArgumentException("All reconstruction input textures must be distinct");
        }
        if ((forwardEncoding != 0 && forwardEncoding != 1)
                || (backwardEncoding != 0 && backwardEncoding != 1)) {
            throw new IllegalArgumentException("Flow encoding must be RGBA16F (0) or RGBA8 (1)");
        }
        if (!Float.isFinite(forwardRange) || forwardRange < 1.0f || forwardRange > 64.0f
                || !Float.isFinite(backwardRange) || backwardRange < 1.0f
                || backwardRange > 64.0f || !Float.isFinite(phase)
                || phase < 0.0f || phase > 1.0f) {
            throw new IllegalArgumentException("Flow ranges or reconstruction phase are invalid");
        }
        if (frameA == outputTexture || frameB == outputTexture
                || forwardFlow == outputTexture || backwardFlow == outputTexture
                || consistencyMaskA == outputTexture || consistencyMaskB == outputTexture) {
            throw new IllegalArgumentException("Reconstruction inputs must not alias output");
        }

        try {
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, outputTexture, 0);
            glViewport(0, 0, width, height);
            reconstructionProgram.use();
            // Sampler-unit assignments are invariant; preserve them even after cache invalidation.
            reconstructionProgram.integer(frameALocation, FRAME_A_UNIT);
            reconstructionProgram.integer(frameBLocation, FRAME_B_UNIT);
            reconstructionProgram.integer(forwardFlowLocation, FORWARD_UNIT);
            reconstructionProgram.integer(backwardFlowLocation, BACKWARD_UNIT);
            reconstructionProgram.integer(consistencyALocation, CONSISTENCY_A_UNIT);
            reconstructionProgram.integer(consistencyBLocation, CONSISTENCY_B_UNIT);
            reconstructionProgram.vector(imageSizeLocation, width, height);
            reconstructionProgram.integer(tileSizeLocation, tileSize);
            reconstructionProgram.bindTexture(FRAME_A_UNIT, GL_TEXTURE_2D, frameA);
            reconstructionProgram.bindTexture(FRAME_B_UNIT, GL_TEXTURE_2D, frameB);
            reconstructionProgram.bindTexture(FORWARD_UNIT, GL_TEXTURE_2D, forwardFlow);
            reconstructionProgram.bindTexture(BACKWARD_UNIT, GL_TEXTURE_2D, backwardFlow);
            reconstructionProgram.bindTexture(CONSISTENCY_A_UNIT, GL_TEXTURE_2D, consistencyMaskA);
            reconstructionProgram.bindTexture(CONSISTENCY_B_UNIT, GL_TEXTURE_2D, consistencyMaskB);
            reconstructionProgram.integer(forwardEncodingLocation, forwardEncoding);
            reconstructionProgram.integer(backwardEncodingLocation, backwardEncoding);
            reconstructionProgram.scalar(forwardRangeLocation, forwardRange);
            reconstructionProgram.scalar(backwardRangeLocation, backwardRange);
            reconstructionProgram.scalar(phaseLocation, phase);
            reconstructionProgram.integer(hdrLocation, hdrOutput ? 1 : 0);
            GlVideo.draw();
            checkGlError("bidirectional reconstruction");
            return outputTexture;
        } finally {
            framebufferState.invalidateAll();
        }
    }

    /** Measure the complete bidirectional warp and blend pass as one GPU stage. */
    int buildMeasured(int frameA, int frameB, int forwardFlow, int backwardFlow,
            int consistencyMaskA, int consistencyMaskB,
            int forwardEncoding, int backwardEncoding,
            float forwardRange, float backwardRange, float phase, boolean hdrOutput,
            EngineGlesTimerQueryAdapter timerQueries) {
        boolean measured = timerQueries != null
                && timerQueries.begin(EngineGpuStageCostModel.RECONSTRUCTION);
        try {
            return build(frameA, frameB, forwardFlow, backwardFlow,
                    consistencyMaskA, consistencyMaskB, forwardEncoding, backwardEncoding,
                    forwardRange, backwardRange, phase, hdrOutput);
        } finally {
            if (measured) timerQueries.end();
        }
    }

    boolean isConfiguredFor(int expectedWidth, int expectedHeight, int expectedTileSize) {
        ensureOpen();
        return outputTexture != 0 && width == expectedWidth
                && height == expectedHeight && tileSize == expectedTileSize;
    }

    int outputTexture() {
        ensureOpen();
        return outputTexture;
    }

    int outputFormat() {
        ensureOpen();
        return outputFormat;
    }

    boolean usesHalfFloatOutput() {
        ensureOpen();
        return outputFormat == GL_RGBA16F;
    }

    /** Probe real texture allocation and framebuffer attachment support on this EGL context. */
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
            int allocationError = glGetError();
            GlContext.throwIfContextLost(allocationError, "reconstruction target allocation probe");
            if (allocationError != GL_NO_ERROR) {
                drainGlErrors();
                return false;
            }
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, texture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            int error = glGetError();
            GlContext.throwIfContextLost(error, "reconstruction framebuffer probe");
            if (error != GL_NO_ERROR) {
                drainGlErrors();
                return false;
            }
            return status == GL_FRAMEBUFFER_COMPLETE;
        } finally {
            deleteTexture(texture);
            framebufferState.invalidateAll();
            textureState.invalidateAll();
        }
    }

    private int allocateOutput(int requestedWidth, int requestedHeight, int format) {
        handle[0] = 0;
        glGenTextures(1, handle, 0);
        int texture = handle[0];
        if (texture == 0) return 0;
        try {
            bindTexture(texture);
            glTexStorage2D(GL_TEXTURE_2D, 1, format, requestedWidth, requestedHeight);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            checkGlError("allocate reconstruction output");
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, texture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Reconstruction output is not framebuffer-complete: 0x"
                        + Integer.toHexString(status));
            }
            return texture;
        } catch (RuntimeException failure) {
            deleteTexture(texture);
            throw failure;
        }
    }

    private void bindTexture(int texture) {
        if (textureState.needsActivate(FRAME_A_UNIT)) {
            glActiveTexture(GL_TEXTURE0 + FRAME_A_UNIT);
            textureState.markActivated(FRAME_A_UNIT);
        }
        if (textureState.needsBind(FRAME_A_UNIT, GL_TEXTURE_2D, texture)) {
            glBindTexture(GL_TEXTURE_2D, texture);
            textureState.markBound(FRAME_A_UNIT, GL_TEXTURE_2D, texture);
        }
    }

    private void ensureFramebuffer() {
        if (framebuffer != 0) return;
        handle[0] = 0;
        glGenFramebuffers(1, handle, 0);
        framebuffer = handle[0];
        if (framebuffer == 0) {
            throw new IllegalStateException("Could not create reconstruction framebuffer");
        }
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

    private void releaseOutput() {
        if (outputTexture != 0) deleteTexture(outputTexture);
        outputTexture = 0;
        width = height = tileSize = outputFormat = 0;
    }

    private static void drainGlErrors() {
        for (int i = 0; i < 8; i++) {
            int error = glGetError();
            GlContext.throwIfContextLost(error, "reconstruction probe error drain");
            if (error == GL_NO_ERROR) return;
        }
    }

    private static void checkGlError(String operation) {
        GlContext.checkGlError(glGetError(), operation);
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Reconstruction backend is closed");
    }

    /** Drop Java-side handles after EGL_CONTEXT_LOST without issuing GLES calls. */
    void abandonContext() {
        if (closed) return;
        handle[0] = 0;
        framebuffer = 0;
        outputTexture = 0;
        width = height = tileSize = outputFormat = 0;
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
        releaseOutput();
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
