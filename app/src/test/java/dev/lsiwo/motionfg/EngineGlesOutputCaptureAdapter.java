package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Test-only, opt-in GLES 3.0 output readback adapter for the golden-frame harness.
 *
 * It is deliberately not referenced by MotionEngine or GlVideo. Capture uses a
 * bounded pixel-pack-buffer ring and zero-timeout fences; a busy ring drops the
 * diagnostic sample instead of stalling the renderer. Captured bytes are returned
 * to the caller and are never persisted or logged by this class.
 *
 * All methods must run on the owning EGL/GL thread and context. Readback rows retain
 * OpenGL's bottom-left origin; the offline exporter must flip rows when writing images.
 */
final class EngineGlesOutputCaptureAdapter implements AutoCloseable {
    enum PixelFormat {
        // First adapter revision is SDR RGBA8 only. HDR readback requires a
        // separately validated format/transfer-function contract.
        RGBA8(GL_UNSIGNED_BYTE, 4);

        final int type;
        final int bytesPerPixel;

        PixelFormat(int type, int bytesPerPixel) {
            this.type = type;
            this.bytesPerPixel = bytesPerPixel;
        }
    }

    static final class CapturedFrame {
        final int width;
        final int height;
        final long frameIndex;
        final long sourceTimestampNs;
        final PixelFormat format;
        final boolean rowOriginBottomLeft = true;
        final byte[] pixels;

        CapturedFrame(int width, int height, long frameIndex,
                long sourceTimestampNs, PixelFormat format, byte[] pixels) {
            this.width = width;
            this.height = height;
            this.frameIndex = frameIndex;
            this.sourceTimestampNs = sourceTimestampNs;
            this.format = format;
            this.pixels = pixels;
        }
    }

    private static final class Slot {
        int pbo;
        long fence;
        int width;
        int height;
        long frameIndex;
        long sourceTimestampNs;
        boolean inFlight;
    }

    private final GlContext context;
    private final int maxWidth;
    private final int maxHeight;
    private final int maxBytes;
    private final PixelFormat format;
    private final Slot[] slots;
    private final int framebuffer;
    private int nextSlot;
    private long droppedSamples;
    private boolean closed;

    EngineGlesOutputCaptureAdapter(GlContext context, int maxWidth, int maxHeight,
            int slotCount, PixelFormat format) {
        if (context == null || format == null) {
            throw new IllegalArgumentException("Owning context and pixel format are required");
        }
        if (maxWidth <= 0 || maxHeight <= 0 || slotCount < 2 || slotCount > 4) {
            throw new IllegalArgumentException("Capture geometry or PBO ring size is invalid");
        }
        long bytes = (long) maxWidth * maxHeight * format.bytesPerPixel;
        if (bytes <= 0L || bytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Capture buffer exceeds GLES buffer size limits");
        }
        this.context = context;
        this.maxWidth = maxWidth;
        this.maxHeight = maxHeight;
        this.maxBytes = (int) bytes;
        this.format = format;
        this.slots = new Slot[slotCount];
        for (int i = 0; i < slotCount; i++) slots[i] = new Slot();

        GlContext.ensureCurrent(context, "GLES output capture initialization");
        int[] handles = new int[1];
        glGenFramebuffers(1, handles, 0);
        int framebufferError = glGetError();
        if (framebufferError != GL_NO_ERROR) {
            // Surface context loss before attempting any GL cleanup on the dead context.
            if (framebufferError == GlContext.GL_CONTEXT_LOST) {
                GlContext.checkGlError(framebufferError, "output capture framebuffer allocation");
            }
            if (handles[0] != 0 && !context.isContextLost()) {
                glDeleteFramebuffers(1, handles, 0);
                glGetError();
            }
            GlContext.checkGlError(framebufferError, "output capture framebuffer allocation");
        }
        framebuffer = handles[0];
        if (framebuffer == 0) throw new IllegalStateException("Could not allocate output capture framebuffer");

        int[] previousPackBuffer = new int[1];
        boolean previousPackBufferCaptured = false;
        int[] buffers = new int[slotCount];
        try {
            glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, previousPackBuffer, 0);
            GlContext.checkGlError(glGetError(), "output capture initialization state query");
            previousPackBufferCaptured = true;
            glGenBuffers(slotCount, buffers, 0);
            GlContext.checkGlError(glGetError(), "output capture PBO allocation");
            for (int i = 0; i < slotCount; i++) {
                if (buffers[i] == 0) throw new IllegalStateException("Could not allocate output capture PBO");
                slots[i].pbo = buffers[i];
                glBindBuffer(GL_PIXEL_PACK_BUFFER, buffers[i]);
                glBufferData(GL_PIXEL_PACK_BUFFER, maxBytes, null, GL_STREAM_READ);
                GlContext.checkGlError(glGetError(), "output capture PBO storage allocation");
            }
        } catch (RuntimeException failure) {
            if (!context.isContextLost()) {
                // glGenBuffers may have allocated handles beyond the first slot
                // whose storage setup failed. Delete every generated name, not
                // only the prefix that was fully initialized.
                glDeleteBuffers(slotCount, buffers, 0);
                for (Slot slot : slots) slot.pbo = 0;
                int cleanupError = glGetError();
                if (cleanupError != GL_NO_ERROR) {
                    failure.addSuppressed(new IllegalStateException(
                            "GLES error 0x" + Integer.toHexString(cleanupError)
                                    + " during output capture PBO cleanup"));
                }
                handles[0] = framebuffer;
                glDeleteFramebuffers(1, handles, 0);
                int framebufferCleanupError = glGetError();
                if (framebufferCleanupError != GL_NO_ERROR) {
                    failure.addSuppressed(new IllegalStateException(
                            "GLES error 0x" + Integer.toHexString(framebufferCleanupError)
                                    + " during output capture framebuffer cleanup"));
                }
            }
            throw failure;
        } finally {
            if (previousPackBufferCaptured && !context.isContextLost()) {
                glBindBuffer(GL_PIXEL_PACK_BUFFER, previousPackBuffer[0]);
                GlContext.checkGlError(glGetError(), "output capture initialization restore");
            }
        }
    }

    /**
     * Queue one texture readback. Returns false if every PBO slot is still in flight.
     * This method never waits for GPU completion and never calls glFinish.
     */
    boolean submitTexture(int texture, int width, int height,
            long frameIndex, long sourceTimestampNs) {
        ensureOpen();
        if (texture <= 0 || width <= 0 || height <= 0
                || width > maxWidth || height > maxHeight
                || frameIndex < 0L || sourceTimestampNs <= 0L) {
            throw new IllegalArgumentException("Output texture metadata is invalid");
        }

        Slot slot = acquireFreeSlot();
        if (slot == null) {
            droppedSamples++;
            return false;
        }

        int[] previousDrawFramebuffer = new int[1];
        int[] previousReadFramebuffer = new int[1];
        int[] previousPackBuffer = new int[1];
        int[] previousPackAlignment = new int[1];
        int[] previousPackRowLength = new int[1];
        int[] previousPackSkipRows = new int[1];
        int[] previousPackSkipPixels = new int[1];
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, previousDrawFramebuffer, 0);
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, previousReadFramebuffer, 0);
        glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, previousPackBuffer, 0);
        glGetIntegerv(GL_PACK_ALIGNMENT, previousPackAlignment, 0);
        glGetIntegerv(GL_PACK_ROW_LENGTH, previousPackRowLength, 0);
        glGetIntegerv(GL_PACK_SKIP_ROWS, previousPackSkipRows, 0);
        glGetIntegerv(GL_PACK_SKIP_PIXELS, previousPackSkipPixels, 0);
        GlContext.checkGlError(glGetError(), "output capture state query");

        long fence = 0L;
        try {
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                    GL_TEXTURE_2D, texture, 0);
            glReadBuffer(GL_COLOR_ATTACHMENT0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            GlContext.checkGlError(glGetError(), "output capture framebuffer validation");
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Output texture framebuffer is incomplete: 0x"
                        + Integer.toHexString(status));
            }

            glBindBuffer(GL_PIXEL_PACK_BUFFER, slot.pbo);
            glPixelStorei(GL_PACK_ALIGNMENT, 1);
            glPixelStorei(GL_PACK_ROW_LENGTH, 0);
            glPixelStorei(GL_PACK_SKIP_ROWS, 0);
            glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
            // Reserve the slot before issuing readback. If any later GL operation fails,
            // it remains unavailable until close drains the exceptional path.
            slot.width = width;
            slot.height = height;
            slot.frameIndex = frameIndex;
            slot.sourceTimestampNs = sourceTimestampNs;
            slot.inFlight = true;
            glReadPixels(0, 0, width, height, GL_RGBA, format.type, 0);
            GlContext.checkGlError(glGetError(), "asynchronous output texture readback");

            fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            if (fence == 0L) {
                GlContext.checkGlError(glGetError(), "output capture fence creation");
                throw new IllegalStateException("Could not create output capture fence");
            }
            slot.fence = fence;
            fence = 0L;
            glFlush();
            GlContext.checkGlError(glGetError(), "output capture command flush");
            return true;
        } finally {
            if (context.isContextLost()) {
                abandonContext();
            } else {
                if (fence != 0L) glDeleteSync(fence);
                // Detach the submitted source texture after the readback command has
                // captured its dependency. The queued GL command retains the resource
                // it needs; the adapter must not pin the caller's texture until the
                // next capture or adapter shutdown.
                try {
                    glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
                    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                            GL_TEXTURE_2D, 0, 0);
                    GlContext.checkGlError(glGetError(), "output capture texture detach");
                } finally {
                    // Restore every caller-owned binding/state even when detach reports
                    // a GL error. Keep this cleanup independent from the detach check.
                    glBindBuffer(GL_PIXEL_PACK_BUFFER, previousPackBuffer[0]);
                    glPixelStorei(GL_PACK_ALIGNMENT, previousPackAlignment[0]);
                    glPixelStorei(GL_PACK_ROW_LENGTH, previousPackRowLength[0]);
                    glPixelStorei(GL_PACK_SKIP_ROWS, previousPackSkipRows[0]);
                    glPixelStorei(GL_PACK_SKIP_PIXELS, previousPackSkipPixels[0]);
                    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer[0]);
                    glBindFramebuffer(GL_READ_FRAMEBUFFER, previousReadFramebuffer[0]);
                    GlContext.checkGlError(glGetError(), "output capture state restore");
                }
            }
        }
    }

    /**
     * Return only readbacks whose GPU fences have signaled. Every wait uses timeout 0.
     * The returned RGBA byte array is a detached copy; the PBO slot is immediately reusable.
     */
    List<CapturedFrame> pollCompleted() {
        ensureOpen();
        List<CapturedFrame> completed = new ArrayList<>();
        int[] previousPackBuffer = new int[1];
        glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, previousPackBuffer, 0);
        GlContext.checkGlError(glGetError(), "output capture poll state query");
        try {
            for (Slot slot : slots) {
                if (!slot.inFlight || slot.fence == 0L) continue;
                int wait = glClientWaitSync(slot.fence, 0, 0L);
                if (wait == GL_TIMEOUT_EXPIRED) continue;
                if (wait == GL_WAIT_FAILED) {
                    // A failed wait does not make the slot reusable by itself. Delete
                    // the sync object and release the slot, otherwise one transient
                    // driver error permanently shrinks the bounded PBO ring.
                    int pollError = glGetError();
                    releaseSlot(slot);
                    GlContext.checkGlError(pollError, "output capture fence polling");
                    droppedSamples++;
                    continue;
                }
                if (wait != GL_ALREADY_SIGNALED && wait != GL_CONDITION_SATISFIED) {
                    releaseSlot(slot);
                    droppedSamples++;
                    continue;
                }

                int byteCount = Math.multiplyExact(
                        Math.multiplyExact(slot.width, slot.height), format.bytesPerPixel);
                glBindBuffer(GL_PIXEL_PACK_BUFFER, slot.pbo);
                ByteBuffer mapped = null;
                try {
                    mapped = (ByteBuffer) glMapBufferRange(
                            GL_PIXEL_PACK_BUFFER, 0, byteCount, GL_MAP_READ_BIT);
                    GlContext.checkGlError(glGetError(), "output capture PBO map");
                    if (mapped == null) {
                        releaseSlot(slot);
                        droppedSamples++;
                        continue;
                    }

                    byte[] pixels = new byte[byteCount];
                    mapped.get(pixels);
                    boolean unmapped = glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
                    mapped = null;
                    GlContext.checkGlError(glGetError(), "output capture PBO unmap");
                    if (!unmapped) {
                        releaseSlot(slot);
                        droppedSamples++;
                        continue;
                    }

                    completed.add(new CapturedFrame(slot.width, slot.height,
                            slot.frameIndex, slot.sourceTimestampNs, format, pixels));
                    releaseSlot(slot);
                } catch (RuntimeException failure) {
                    // A map/copy/unmap exception must not strand the fence and shrink
                    // the bounded ring. Cleanup is nested so even a failed recovery
                    // unmap cannot prevent the slot/fence from being released.
                    try {
                        if (mapped != null && !context.isContextLost()) {
                            try {
                                glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
                            } catch (RuntimeException unmapFailure) {
                                failure.addSuppressed(unmapFailure);
                            } finally {
                                glGetError();
                            }
                        }
                    } finally {
                        if (!context.isContextLost()) {
                            try {
                                releaseSlot(slot);
                            } catch (RuntimeException cleanupFailure) {
                                failure.addSuppressed(cleanupFailure);
                            }
                        }
                    }
                    throw failure;
                }
            }
        } finally {
            if (context.isContextLost()) {
                abandonContext();
            } else {
                glBindBuffer(GL_PIXEL_PACK_BUFFER, previousPackBuffer[0]);
                GlContext.checkGlError(glGetError(), "output capture poll state restore");
            }
        }
        return completed;
    }

    long droppedSamples() {
        return droppedSamples;
    }

    void abandonContext() {
        for (Slot slot : slots) {
            slot.pbo = 0;
            slot.fence = 0L;
            slot.inFlight = false;
        }
        closed = true;
    }

    private Slot acquireFreeSlot() {
        for (int offset = 0; offset < slots.length; offset++) {
            int index = (nextSlot + offset) % slots.length;
            if (!slots[index].inFlight) {
                nextSlot = (index + 1) % slots.length;
                return slots[index];
            }
        }
        return null;
    }


    private void releaseSlot(Slot slot) {
        long fence = slot.fence;
        slot.fence = 0L;
        slot.inFlight = false;
        if (fence != 0L) {
            glDeleteSync(fence);
            GlContext.checkGlError(glGetError(), "output capture fence cleanup");
        }
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Output capture adapter is closed");
        try {
            GlContext.ensureCurrent(context, "GLES output capture");
        } catch (GlContext.EglException lost) {
            if (lost.isContextLost()) abandonContext();
            throw lost;
        }
    }

    @Override public void close() {
        if (closed) return;
        if (context.isContextLost()) {
            abandonContext();
            return;
        }
        try {
            GlContext.ensureCurrent(context, "GLES output capture close");
        } catch (GlContext.EglException lost) {
            if (lost.isContextLost()) {
                abandonContext();
                return;
            }
            throw lost;
        }
        boolean uncertainReadback = false;
        for (Slot slot : slots) {
            if (slot.inFlight && slot.fence == 0L) uncertainReadback = true;
        }
        if (uncertainReadback) {
            // Error-path drain only: never called from submitTexture() or pollCompleted().
            glFinish();
            GlContext.checkGlError(glGetError(), "output capture uncertain PBO drain");
        }
        for (Slot slot : slots) {
            if (slot.fence != 0L) glDeleteSync(slot.fence);
            slot.fence = 0L;
            slot.inFlight = false;
        }
        int[] buffers = new int[slots.length];
        for (int i = 0; i < slots.length; i++) buffers[i] = slots[i].pbo;
        glDeleteBuffers(slots.length, buffers, 0);
        int[] handle = {framebuffer};
        glDeleteFramebuffers(1, handle, 0);
        GlContext.checkGlError(glGetError(), "output capture adapter cleanup");
        closed = true;
    }
}
