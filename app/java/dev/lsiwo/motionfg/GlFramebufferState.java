package dev.lsiwo.motionfg;

/**
 * Small GL-thread-only cache for the renderer's single off-screen framebuffer.
 * It tracks only state owned by GlVideo; it never queries the driver. Candidate
 * state is committed only after the matching GLES command has been issued.
 */
final class GlFramebufferState {
    private int boundFramebuffer;
    private int colorAttachment = -1;
    private int viewportWidth = -1;
    private int viewportHeight = -1;
    private long skippedFramebufferBinds;
    private long skippedColorAttachments;
    private long skippedViewports;

    /** Returns true when glBindFramebuffer is required; does not commit the candidate. */
    boolean needsFramebufferBind(int framebuffer) {
        if (boundFramebuffer == framebuffer) {
            skippedFramebufferBinds = increment(skippedFramebufferBinds);
            return false;
        }
        return true;
    }

    /** Commit only after glBindFramebuffer has actually been issued. */
    void markFramebufferBound(int framebuffer) {
        boundFramebuffer = framebuffer;
    }

    /** Returns true when the color attachment must change; does not commit the candidate. */
    boolean needsColorAttachment(int texture) {
        if (texture <= 0) throw new IllegalArgumentException("Framebuffer color texture must be valid");
        if (boundFramebuffer <= 0) {
            throw new IllegalStateException("A non-default framebuffer must be bound before checking its attachment");
        }
        if (colorAttachment == texture) {
            skippedColorAttachments = increment(skippedColorAttachments);
            return false;
        }
        return true;
    }

    /** Commit only after glFramebufferTexture2D has actually been issued. */
    void markColorAttached(int texture) {
        if (texture <= 0) throw new IllegalArgumentException("Framebuffer color texture must be valid");
        if (boundFramebuffer <= 0) {
            throw new IllegalStateException("A non-default framebuffer must be bound before committing its attachment");
        }
        colorAttachment = texture;
    }

    /** Returns true when viewport dimensions changed; does not commit the candidate. */
    boolean needsViewport(int width, int height) {
        checkViewport(width, height);
        if (viewportWidth == width && viewportHeight == height) {
            skippedViewports = increment(skippedViewports);
            return false;
        }
        return true;
    }

    /** Commit only after glViewport has actually been issued. */
    void markViewport(int width, int height) {
        checkViewport(width, height);
        viewportWidth = width;
        viewportHeight = height;
    }

    /** A deleted attached texture is detached by GL; force the next attach call. */
    void invalidateTexture(int texture) {
        if (colorAttachment == texture) colorAttachment = -1;
    }

    /** Reset cache after a context replacement or any out-of-band GL state mutation. */
    void invalidateAll() {
        boundFramebuffer = -1;
        colorAttachment = -1;
        viewportWidth = viewportHeight = -1;
    }

    /** Suppressed GL state commands during the current diagnostic interval. */
    String drainSummary() {
        long binds = skippedFramebufferBinds;
        long attachments = skippedColorAttachments;
        long viewports = skippedViewports;
        skippedFramebufferBinds = skippedColorAttachments = skippedViewports = 0L;
        if (binds == 0L && attachments == 0L && viewports == 0L) return null;
        return "framebufferState{bindSkipped=" + binds + ",attachSkipped=" + attachments
                + ",viewportSkipped=" + viewports + "}";
    }

    private static void checkViewport(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Viewport dimensions must be positive");
    }

    private static long increment(long value) {
        return value == Long.MAX_VALUE ? value : value + 1L;
    }
}
