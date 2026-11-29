package dev.lsiwo.motionfg;

/** Pure-Java regression tests for allocation commit and texture-memory accounting. */
public final class GlTextureAllocationLifecycleSmokeTest {
    public static void main(String[] args) {
        testSizeState();
        testMemoryStats();
        System.out.println("GL texture allocation lifecycle smoke test passed: failed allocations remain retryable; size commits, byte accounting, external names and teardown are consistent.");
    }

    private static void testSizeState() {
        GlTextureSizeState state = new GlTextureSizeState();
        check(!state.matches(1920, 1080), "initial allocation is not committed");
        check(!state.isValid(), "initial state invalid");

        // Simulate a failed attempt: checking for a size must never commit it.
        check(!state.matches(1920, 1080), "failed attempt stays uncommitted");
        check(!state.matches(1920, 1080), "same-size retry is still allowed after failure");
        state.commit(1920, 1080);
        check(state.matches(1920, 1080), "successful allocation is reusable");
        check(!state.matches(1280, 720), "different size requests replacement");
        check(state.width() == 1920 && state.height() == 1080, "previous allocation dimensions remain until replacement");

        state.invalidate();
        check(!state.isValid() && !state.matches(1920, 1080), "discard invalidates allocation size");
        check(!state.matches(1920, 1080), "invalidated same-size allocation can retry");
        state.commit(1280, 720);
        check(state.matches(1280, 720), "replacement commits only after success");

        expectIllegalArgument(() -> state.commit(0, 10), "reject zero width");
        expectIllegalArgument(() -> state.commit(10, -1), "reject negative height");
    }

    private static void testMemoryStats() {
        GlTextureMemoryStats stats = new GlTextureMemoryStats();
        stats.allocated2d(1, 1920, 1080, 4);
        stats.allocated2d(2, 1280, 720, 8);
        stats.allocatedExternal(3);
        String first = stats.drainSummary();
        check(first.contains("liveBytes=15667200"), "exact uncompressed byte estimate");
        check(first.contains("peakBytes=15667200"), "peak storage accounting");
        check(first.contains("live2d=2"), "2D texture count");
        check(first.contains("externalNames=1"), "external GL name is excluded from bytes");
        check(first.contains("allocations=2"), "2D allocation event count");

        stats.deleted(2);
        stats.deleted(3);
        String second = stats.drainSummary();
        check(second.contains("liveBytes=8294400"), "deletion releases estimated storage");
        check(second.contains("peakBytes=15667200"), "peak remains a high-water mark");
        check(second.contains("live2d=1") && second.contains("externalNames=0"), "deletion updates live counts");
        check(second.contains("deletions=2"), "deletion event count");
        check(second.contains("unknownDeletes=0"), "known ids delete cleanly");

        stats.unknownFormatAllocation(4);
        stats.deleted(4);
        String third = stats.drainSummary();
        check(third.contains("unknownFormats=1"), "unknown format is surfaced");
        check(third.contains("unknownDeletes=0"), "unknown format id is still tracked for deletion");

        stats.deleted(99);
        check(stats.drainSummary().contains("unknownDeletes=1"), "unmatched deletion is visible");

        GlTextureMemoryStats huge = new GlTextureMemoryStats();
        huge.allocated2d(8, Integer.MAX_VALUE, Integer.MAX_VALUE, 8);
        check(huge.drainSummary().contains("liveBytes=" + Long.MAX_VALUE), "byte arithmetic saturates on overflow");
        huge.invalidateAll();
        String reset = huge.drainSummary();
        check(reset.contains("liveBytes=0") && reset.contains("live2d=0"), "context teardown drops tracked live names");

        expectIllegalArgument(() -> stats.allocated2d(0, 1, 1, 4), "reject zero texture id");
        expectIllegalArgument(() -> stats.allocated2d(10, 0, 1, 4), "reject zero texture size");
        expectIllegalState(() -> stats.allocated2d(1, 1, 1, 4), "reject duplicate live id");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError("Failed: " + label);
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
