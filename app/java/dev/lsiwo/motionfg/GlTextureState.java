package dev.lsiwo.motionfg;

/**
 * GL-thread-only texture-unit state cache for the renderer's supported targets.
 * It tracks only bindings issued through GlProgram/GlVideo and never queries GL.
 * Candidate transitions are committed only after the corresponding GLES call.
 */
final class GlTextureState {
    static final int TARGET_2D = 0x0DE1;
    static final int TARGET_EXTERNAL_OES = 0x8D65;

    private static final int TARGET_COUNT = 2;

    private final int[][] bindings;
    private final boolean[][] known;
    private int activeUnit = -1;
    private long skippedActiveTextureCalls;
    private long skippedTextureBindCalls;

    GlTextureState(int unitCount) {
        if (unitCount <= 0) throw new IllegalArgumentException("Texture unit count must be positive");
        bindings = new int[unitCount][TARGET_COUNT];
        known = new boolean[unitCount][TARGET_COUNT];
    }

    /** Returns true when glActiveTexture is required; does not commit the candidate. */
    boolean needsActivate(int unit) {
        checkUnit(unit);
        if (activeUnit == unit) {
            skippedActiveTextureCalls = increment(skippedActiveTextureCalls);
            return false;
        }
        return true;
    }

    /** Commit only after glActiveTexture has actually been issued. */
    void markActivated(int unit) {
        checkUnit(unit);
        activeUnit = unit;
    }

    /** Returns true when glBindTexture is required; does not commit the candidate. */
    boolean needsBind(int unit, int target, int texture) {
        checkUnit(unit);
        if (activeUnit != unit) {
            throw new IllegalStateException("Texture unit must be active before checking its binding");
        }
        int slot = targetSlot(target);
        if (known[unit][slot] && bindings[unit][slot] == texture) {
            skippedTextureBindCalls = increment(skippedTextureBindCalls);
            return false;
        }
        return true;
    }

    /** Commit only after glBindTexture has actually been issued. */
    void markBound(int unit, int target, int texture) {
        checkUnit(unit);
        if (activeUnit != unit) {
            throw new IllegalStateException("Texture unit must be active before committing its binding");
        }
        int slot = targetSlot(target);
        bindings[unit][slot] = texture;
        known[unit][slot] = true;
    }

    /** A deleted GL texture is unbound by the driver; invalidate every cached occurrence. */
    void invalidateTexture(int texture) {
        if (texture == 0) return;
        for (int unit = 0; unit < bindings.length; unit++) {
            for (int slot = 0; slot < TARGET_COUNT; slot++) {
                if (known[unit][slot] && bindings[unit][slot] == texture) {
                    known[unit][slot] = false;
                }
            }
        }
    }

    /** Call after context replacement or any GL binding mutation outside this tracker. */
    void invalidateAll() {
        activeUnit = -1;
        for (int unit = 0; unit < bindings.length; unit++) {
            for (int slot = 0; slot < TARGET_COUNT; slot++) known[unit][slot] = false;
        }
    }

    /** Compact interval counters for the existing five-second pipeline diagnostic. */
    String drainSummary() {
        long activeSkipped = skippedActiveTextureCalls;
        long bindsSkipped = skippedTextureBindCalls;
        skippedActiveTextureCalls = skippedTextureBindCalls = 0L;
        if (activeSkipped == 0L && bindsSkipped == 0L) return null;
        return "textureState{activeSkipped=" + activeSkipped + ",bindSkipped=" + bindsSkipped + "}";
    }

    int unitCount() { return bindings.length; }

    private void checkUnit(int unit) {
        if (unit < 0 || unit >= bindings.length) {
            throw new IllegalArgumentException("Texture unit out of range: " + unit);
        }
    }

    private static int targetSlot(int target) {
        if (target == TARGET_2D) return 0;
        if (target == TARGET_EXTERNAL_OES) return 1;
        throw new IllegalArgumentException("Unsupported renderer texture target: 0x"
                + Integer.toHexString(target));
    }

    private static long increment(long value) {
        return value == Long.MAX_VALUE ? value : value + 1L;
    }
}
