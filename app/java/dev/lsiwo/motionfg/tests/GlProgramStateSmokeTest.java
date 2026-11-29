package dev.lsiwo.motionfg;

/** Pure-Java regression tests for the shared active-program cache. */
public final class GlProgramStateSmokeTest {
    public static void main(String[] args) {
        GlProgramState state = new GlProgramState();
        check(state.needsUse(6), "uncommitted candidate must require a bind");
        check(state.needsUse(6), "candidate must remain uncommitted until GLES call succeeds");
        state.markUsed(6);
        check(!state.needsUse(6), "committed candidate becomes current");
        check(state.needsUse(7), "first switch to program seven must bind");
        state.markUsed(7);
        check(!state.needsUse(7), "same active program must be skipped");
        check(state.needsUse(9), "switching programs must bind");
        state.markUsed(9);
        check(!state.needsUse(9), "second same program must be skipped");
        check(state.needsUse(7), "switching back must bind");
        state.markUsed(7);
        state.invalidateProgram(9);
        check(!state.needsUse(7), "deleting an unrelated program must preserve current binding");
        state.invalidateProgram(7);
        check(state.needsUse(7), "deleting the active program must invalidate cache");
        state.markUsed(7);
        String summary = state.drainSummary();
        if (summary == null || !summary.contains("useSkipped=")) {
            throw new AssertionError("Expected program-state suppression counter");
        }
        if (state.drainSummary() != null) throw new AssertionError("Draining counters must reset them");
        state.invalidateAll();
        check(state.needsUse(7), "context reset must require a fresh bind");
        expectIllegalArgument(() -> state.needsUse(0), "zero program is not a valid renderer program");
        expectIllegalArgument(() -> state.needsUse(-1), "negative program is invalid");
        System.out.println("GL program state smoke test passed: shared active-program reuse, deletion/context invalidation and diagnostics.");
    }

    private static void check(boolean actual, String label) {
        if (!actual) throw new AssertionError("Expected state transition: " + label);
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
