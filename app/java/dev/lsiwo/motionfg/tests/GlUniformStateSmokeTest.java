package dev.lsiwo.motionfg;

/** Pure-Java regression tests for per-program uniform-value caching. */
public final class GlUniformStateSmokeTest {
    public static void main(String[] args) {
        GlUniformState.Counters counters = new GlUniformState.Counters();
        GlUniformState firstProgram = new GlUniformState(counters);
        GlUniformState secondProgram = new GlUniformState(counters);

        check(firstProgram.needsIntWrite(3, 7), "first integer value requires GLES write");
        check(firstProgram.needsIntWrite(3, 7), "candidate must remain uncached until GLES write succeeds");
        firstProgram.markIntWritten(3, 7);
        check(!firstProgram.needsIntWrite(3, 7), "same integer value is suppressed");
        check(firstProgram.needsIntWrite(3, 8), "changed integer value is written");
        firstProgram.markIntWritten(3, 8);
        check(secondProgram.needsIntWrite(3, 8), "uniform caches must be isolated per linked program");
        secondProgram.markIntWritten(3, 8);
        check(!secondProgram.needsIntWrite(3, 8), "second program caches its own value");
        check(!firstProgram.needsIntWrite(-1, 8), "optimized-out uniforms must not issue GLES writes");

        check(firstProgram.needsFloatWrite(4, 0.0f), "first scalar requires write");
        firstProgram.markFloatWritten(4, 0.0f);
        check(!firstProgram.needsFloatWrite(4, 0.0f), "unchanged scalar is suppressed");
        check(firstProgram.needsFloatWrite(4, -0.0f), "positive and negative zero retain distinct bit patterns");
        firstProgram.markFloatWritten(4, -0.0f);
        float nanA = Float.intBitsToFloat(0x7fc00001);
        float nanB = Float.intBitsToFloat(0x7fc00002);
        check(firstProgram.needsFloatWrite(4, nanA), "NaN value differs from negative zero");
        firstProgram.markFloatWritten(4, nanA);
        check(!firstProgram.needsFloatWrite(4, nanA), "identical NaN payload is cached");
        check(firstProgram.needsFloatWrite(4, nanB), "distinct NaN payload remains distinguishable");

        check(firstProgram.needsVec2Write(5, 1.0f, 2.0f), "first vec2 requires write");
        firstProgram.markVec2Written(5, 1.0f, 2.0f);
        check(!firstProgram.needsVec2Write(5, 1.0f, 2.0f), "unchanged vec2 is suppressed");
        check(firstProgram.needsVec2Write(5, 1.0f, 3.0f), "either vec2 component change requires write");

        float[] matrix = identity();
        check(firstProgram.needsMat4Write(6, matrix, 0), "first mat4 requires write");
        firstProgram.markMat4Written(6, matrix, 0);
        check(!firstProgram.needsMat4Write(6, matrix, 0), "unchanged mat4 is suppressed");
        matrix[7] = 0.5f;
        check(firstProgram.needsMat4Write(6, matrix, 0), "mutating the source matrix is detected");
        firstProgram.markMat4Written(6, matrix, 0);
        check(!firstProgram.needsMat4Write(6, matrix, 0), "updated mat4 value is cached");
        float[] offsetMatrix = new float[20];
        System.arraycopy(matrix, 0, offsetMatrix, 2, 16);
        check(!firstProgram.needsMat4Write(6, offsetMatrix, 2), "matrix cache supports non-zero source offsets");
        check(!firstProgram.needsMat4Write(-1, matrix, 0), "optimized-out matrices are ignored");
        expectIllegalArgument(() -> firstProgram.needsMat4Write(6, matrix, -1), "negative matrix offset");
        expectIllegalArgument(() -> firstProgram.markMat4Written(6, matrix, 1), "short matrix range");

        String summary = counters.drainSummary();
        if (summary == null || !summary.contains("intSkipped=") || !summary.contains("floatSkipped=")
                || !summary.contains("vec2Skipped=") || !summary.contains("mat4Skipped=")) {
            throw new AssertionError("Expected aggregated uniform suppression diagnostics");
        }
        if (counters.drainSummary() != null) throw new AssertionError("Draining counters must reset them");

        // Force multiple primitive-table expansions and then revisit early entries.
        float[] stressMatrix = identity();
        for (int location = 20; location < 180; location++) {
            check(firstProgram.needsIntWrite(location, location * 3), "new stress integer location requires write");
            firstProgram.markIntWritten(location, location * 3);
            check(firstProgram.needsFloatWrite(location + 200, location + 0.25f), "new stress scalar location requires write");
            firstProgram.markFloatWritten(location + 200, location + 0.25f);
            check(firstProgram.needsVec2Write(location + 400, location, -location), "new stress vec2 location requires write");
            firstProgram.markVec2Written(location + 400, location, -location);
            check(firstProgram.needsMat4Write(location + 600, stressMatrix, 0), "new stress matrix location requires write");
            firstProgram.markMat4Written(location + 600, stressMatrix, 0);
        }
        for (int location = 20; location < 180; location++) {
            check(!firstProgram.needsIntWrite(location, location * 3), "integer entry survives table expansion");
            check(!firstProgram.needsFloatWrite(location + 200, location + 0.25f), "scalar entry survives table expansion");
            check(!firstProgram.needsVec2Write(location + 400, location, -location), "vec2 entry survives table expansion");
            check(!firstProgram.needsMat4Write(location + 600, stressMatrix, 0), "matrix entry survives table expansion");
        }

        firstProgram.invalidateAll();
        check(firstProgram.needsIntWrite(3, 8), "invalidating a program clears its integer cache");
        check(firstProgram.needsFloatWrite(4, nanA), "invalidating a program clears its scalar cache");
        check(firstProgram.needsVec2Write(5, 1.0f, 2.0f), "invalidating a program clears its vec2 cache");
        check(firstProgram.needsMat4Write(6, matrix, 0), "invalidating a program clears its matrix cache");

        expectIllegalArgument(() -> new GlUniformState(null), "diagnostic counters are required");
        System.out.println("GL uniform state smoke test passed: per-program int/float/vec2/mat4 caching, commit ordering, raw float bits, invalidation and diagnostics.");
    }

    private static float[] identity() {
        float[] matrix = new float[16];
        matrix[0] = matrix[5] = matrix[10] = matrix[15] = 1.0f;
        return matrix;
    }

    private static void check(boolean actual, String label) {
        if (!actual) throw new AssertionError("Expected uniform cache transition: " + label);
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
