package dev.lsiwo.motionfg;

/** Pure-Java regression tests for the renderer's transactional texture cache. */
public final class GlTextureStateSmokeTest {
    public static void main(String[] args) {
        GlTextureState state = new GlTextureState(4);
        expectIllegalState(() -> state.needsBind(0, GlTextureState.TARGET_2D, 11),
                "reject binding check on a non-active texture unit");

        check(state.needsActivate(0), "first unit activation is required");
        check(state.needsActivate(0), "activation stays required until GLES call is committed");
        state.markActivated(0);
        check(!state.needsActivate(0), "skip duplicate active-unit selection after commit");
        check(state.needsBind(0, GlTextureState.TARGET_2D, 11), "first 2D binding is required");
        check(state.needsBind(0, GlTextureState.TARGET_2D, 11),
                "binding stays required until GLES call is committed");
        state.markBound(0, GlTextureState.TARGET_2D, 11);
        check(!state.needsBind(0, GlTextureState.TARGET_2D, 11), "skip duplicate 2D binding after commit");

        check(state.needsActivate(1), "switch active unit");
        state.markActivated(1);
        check(state.needsBind(1, GlTextureState.TARGET_2D, 11), "same texture is separate per unit");
        state.markBound(1, GlTextureState.TARGET_2D, 11);
        check(!state.needsBind(1, GlTextureState.TARGET_2D, 11), "unit one duplicate binding");
        check(state.needsBind(1, GlTextureState.TARGET_EXTERNAL_OES, 11), "target class is separate");
        state.markBound(1, GlTextureState.TARGET_EXTERNAL_OES, 11);
        check(!state.needsBind(1, GlTextureState.TARGET_EXTERNAL_OES, 11), "external duplicate binding");

        check(state.needsActivate(0), "restore unit zero");
        state.markActivated(0);
        check(!state.needsBind(0, GlTextureState.TARGET_2D, 11), "unit zero binding survived unit switch");
        state.invalidateTexture(11);
        check(state.needsBind(0, GlTextureState.TARGET_2D, 11), "deleted texture invalidated on unit zero");
        state.markBound(0, GlTextureState.TARGET_2D, 11);
        check(state.needsActivate(1), "activate unit one for deletion rebind");
        state.markActivated(1);
        check(state.needsBind(1, GlTextureState.TARGET_2D, 11), "deleted texture invalidated on unit one");
        state.markBound(1, GlTextureState.TARGET_2D, 11);
        check(state.needsBind(1, GlTextureState.TARGET_EXTERNAL_OES, 11), "deleted external binding invalidated");
        state.markBound(1, GlTextureState.TARGET_EXTERNAL_OES, 11);

        check(state.needsActivate(3), "activate high valid unit");
        state.markActivated(3);
        check(state.needsBind(3, GlTextureState.TARGET_2D, 0), "initial unbound texture is explicit");
        state.markBound(3, GlTextureState.TARGET_2D, 0);
        check(!state.needsBind(3, GlTextureState.TARGET_2D, 0), "repeated zero binding is suppressed");

        String summary = state.drainSummary();
        if (summary == null || !summary.contains("activeSkipped=") || !summary.contains("bindSkipped=")) {
            throw new AssertionError("Expected compact cache counters");
        }
        if (state.drainSummary() != null) throw new AssertionError("Draining cache counters must reset them");

        state.invalidateAll();
        check(state.needsActivate(3), "active unit invalidated");
        state.markActivated(3);
        check(state.needsBind(3, GlTextureState.TARGET_2D, 0), "binding invalidated after reset");
        expectIllegalArgument(() -> state.needsActivate(4), "reject out-of-range unit");
        expectIllegalArgument(() -> state.needsBind(3, 0x8513, 9), "reject unsupported texture target");
        System.out.println("GL texture state smoke test passed: transactional per-unit/per-target binding reuse, deletion/reset invalidation and diagnostics.");
    }

    private static void check(boolean actual, String label) {
        if (!actual) throw new AssertionError("Expected state transition: " + label);
    }

    private static void expectIllegalState(Runnable action, String label) {
        try {
            action.run();
            throw new AssertionError("Expected IllegalStateException: " + label);
        } catch (IllegalStateException expected) {
            // Expected.
        }
    }

    private static void expectIllegalArgument(Runnable action, String label) {
        try {
            action.run();
            throw new AssertionError("Expected IllegalArgumentException: " + label);
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }
}
