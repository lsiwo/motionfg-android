package dev.lsiwo.motionfg;

/** Pure-Java regression tests for the renderer's transactional framebuffer cache. */
public final class GlFramebufferStateSmokeTest {
    public static void main(String[] args) {
        GlFramebufferState state = new GlFramebufferState();

        // Default framebuffer is the initial GL binding; first off-screen target binds once.
        check(state.needsFramebufferBind(7), "first FBO bind");
        check(state.needsFramebufferBind(7), "FBO candidate remains pending until GLES commit");
        state.markFramebufferBound(7);
        check(!state.needsFramebufferBind(7), "duplicate FBO bind suppressed after commit");
        check(state.needsColorAttachment(41), "first color attachment");
        check(state.needsColorAttachment(41), "attachment candidate remains pending until GLES commit");
        state.markColorAttached(41);
        check(!state.needsColorAttachment(41), "duplicate attachment suppressed after commit");
        check(state.needsViewport(1080, 2400), "first viewport");
        check(state.needsViewport(1080, 2400), "viewport candidate remains pending until GLES commit");
        state.markViewport(1080, 2400);
        check(!state.needsViewport(1080, 2400), "duplicate viewport suppressed after commit");

        // Switching to the window surface and back does not discard the FBO attachment.
        check(state.needsFramebufferBind(0), "switch to default framebuffer");
        state.markFramebufferBound(0);
        check(!state.needsFramebufferBind(0), "duplicate default bind suppressed");
        check(state.needsViewport(2400, 1080), "window viewport update");
        state.markViewport(2400, 1080);
        check(state.needsFramebufferBind(7), "rebind off-screen FBO");
        state.markFramebufferBound(7);
        check(!state.needsColorAttachment(41), "retained FBO attachment reused");
        check(state.needsViewport(1080, 2400), "restore off-screen viewport");
        state.markViewport(1080, 2400);

        // Deleting the attached texture makes the attachment cache stale and must force reattach.
        state.invalidateTexture(41);
        check(state.needsColorAttachment(41), "deleted texture attachment invalidated");
        state.markColorAttached(41);
        check(state.needsColorAttachment(42), "new texture attachment");
        state.markColorAttached(42);
        check(!state.needsColorAttachment(42), "new attachment cached");
        state.invalidateTexture(41);
        check(!state.needsColorAttachment(42), "unrelated deletion preserves attachment");

        String summary = state.drainSummary();
        if (summary == null || !summary.contains("bindSkipped=")
                || !summary.contains("attachSkipped=") || !summary.contains("viewportSkipped=")) {
            throw new AssertionError("Expected framebuffer suppression diagnostics");
        }
        if (state.drainSummary() != null) throw new AssertionError("Draining framebuffer counters must reset them");

        // Context/out-of-band reset forces all state to be re-established.
        state.invalidateAll();
        check(state.needsFramebufferBind(7), "FBO rebind after reset");
        state.markFramebufferBound(7);
        check(state.needsColorAttachment(42), "attachment after reset");
        state.markColorAttached(42);
        check(state.needsViewport(640, 360), "viewport after reset");
        state.markViewport(640, 360);

        expectIllegalArgument(() -> state.needsColorAttachment(0), "reject texture zero");
        expectIllegalArgument(() -> state.needsViewport(0, 360), "reject zero viewport");
        expectIllegalState(() -> {
            GlFramebufferState unbound = new GlFramebufferState();
            unbound.needsColorAttachment(1);
        }, "reject attachment checks without an off-screen FBO");
        System.out.println("GlFramebufferState smoke test passed: transactional redundant binds, attachments and viewports, deletion/reset invalidation and diagnostics.");
    }

    private static void check(boolean actual, String label) {
        if (!actual) throw new AssertionError("Expected GL state transition: " + label);
    }

    private static void expectIllegalArgument(Runnable action, String label) {
        try {
            action.run();
            throw new AssertionError("Expected IllegalArgumentException: " + label);
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    private static void expectIllegalState(Runnable action, String label) {
        try {
            action.run();
            throw new AssertionError("Expected IllegalStateException: " + label);
        } catch (IllegalStateException expected) {
            // Expected.
        }
    }
}
