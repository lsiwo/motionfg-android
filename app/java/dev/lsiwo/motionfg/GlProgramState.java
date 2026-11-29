package dev.lsiwo.motionfg;

/**
 * GL-thread-only cache of the current linked program for one EGL context.
 * The cache is deliberately per GlVideo instance and never queries GL state.
 */
final class GlProgramState {
    private int activeProgram = -1;
    private long skippedUseProgramCalls;

    /** Returns true when glUseProgram must be issued for the requested program. */
    boolean needsUse(int program) {
        checkProgram(program);
        if (activeProgram == program) {
            skippedUseProgramCalls = increment(skippedUseProgramCalls);
            return false;
        }
        return true;
    }

    /** Commit only after glUseProgram has actually been issued. */
    void markUsed(int program) {
        checkProgram(program);
        activeProgram = program;
    }

    /** Invalidate the cache if a program is deleted while it is current. */
    void invalidateProgram(int program) {
        if (program > 0 && activeProgram == program) activeProgram = -1;
    }

    /** Call on EGL context loss/replacement or when GL state is changed externally. */
    void invalidateAll() { activeProgram = -1; }

    /** Compact interval counter consumed by the existing pipeline diagnostic. */
    String drainSummary() {
        long skipped = skippedUseProgramCalls;
        skippedUseProgramCalls = 0L;
        return skipped == 0L ? null : "programState{useSkipped=" + skipped + "}";
    }

    private static void checkProgram(int program) {
        if (program <= 0) throw new IllegalArgumentException("Program id must be positive");
    }

    private static long increment(long value) {
        return value == Long.MAX_VALUE ? value : value + 1L;
    }
}
