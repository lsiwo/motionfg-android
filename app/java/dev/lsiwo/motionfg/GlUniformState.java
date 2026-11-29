package dev.lsiwo.motionfg;

import java.util.Arrays;

/**
 * GL-thread-only uniform-value cache for one linked program.
 *
 * Uniform values belong to the program object, not the currently active program,
 * so each GlProgram owns a separate cache. Only the diagnostic counters are shared
 * by programs belonging to the same GlVideo/EGL context. Primitive open-addressed
 * tables avoid per-frame boxing and map-entry allocation.
 */
final class GlUniformState {
    private static final byte TYPE_INT = 1;
    private static final byte TYPE_FLOAT = 2;
    private static final byte TYPE_VEC2 = 3;

    /** Aggregated, interval-drained counters shared by all programs in one context. */
    static final class Counters {
        private long skippedInt;
        private long skippedFloat;
        private long skippedVec2;
        private long skippedMat4;

        private void recordIntSkip() { skippedInt = increment(skippedInt); }
        private void recordFloatSkip() { skippedFloat = increment(skippedFloat); }
        private void recordVec2Skip() { skippedVec2 = increment(skippedVec2); }
        private void recordMat4Skip() { skippedMat4 = increment(skippedMat4); }

        String drainSummary() {
            long ints = skippedInt;
            long floats = skippedFloat;
            long vectors = skippedVec2;
            long matrices = skippedMat4;
            skippedInt = skippedFloat = skippedVec2 = skippedMat4 = 0L;
            if (ints == 0L && floats == 0L && vectors == 0L && matrices == 0L) return null;
            return "uniformState{intSkipped=" + ints + ",floatSkipped=" + floats
                    + ",vec2Skipped=" + vectors + ",mat4Skipped=" + matrices + "}";
        }
    }

    /** Primitive location -> last int/float/vec2 value table. */
    private static final class ValueTable {
        private int[] keys = new int[16];
        private long[] values = new long[16];
        private byte[] types = new byte[16];
        private boolean[] occupied = new boolean[16];
        private int size;

        int find(int location) {
            int mask = keys.length - 1;
            int slot = mix(location) & mask;
            while (occupied[slot]) {
                if (keys[slot] == location) return slot;
                slot = (slot + 1) & mask;
            }
            return -1;
        }

        void put(int location, byte type, long value) {
            int slot = find(location);
            if (slot >= 0) {
                types[slot] = type;
                values[slot] = value;
                return;
            }
            if ((size + 1) * 2 >= keys.length) {
                grow();
                slot = insertionSlot(location);
            } else {
                slot = insertionSlot(location);
            }
            occupied[slot] = true;
            keys[slot] = location;
            types[slot] = type;
            values[slot] = value;
            size++;
        }

        void clear() {
            Arrays.fill(occupied, false);
            size = 0;
        }

        private int insertionSlot(int location) {
            int mask = keys.length - 1;
            int slot = mix(location) & mask;
            while (occupied[slot]) slot = (slot + 1) & mask;
            return slot;
        }

        private void grow() {
            int[] oldKeys = keys;
            long[] oldValues = values;
            byte[] oldTypes = types;
            boolean[] oldOccupied = occupied;
            keys = new int[oldKeys.length << 1];
            values = new long[keys.length];
            types = new byte[keys.length];
            occupied = new boolean[keys.length];
            size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                if (oldOccupied[i]) put(oldKeys[i], oldTypes[i], oldValues[i]);
            }
        }
    }

    /** Primitive location -> 16 raw float bits table; matrix snapshots are allocated only once per location. */
    private static final class MatrixTable {
        private int[] keys = new int[8];
        private int[][] values = new int[8][];
        private boolean[] occupied = new boolean[8];
        private int size;

        int find(int location) {
            int mask = keys.length - 1;
            int slot = mix(location) & mask;
            while (occupied[slot]) {
                if (keys[slot] == location) return slot;
                slot = (slot + 1) & mask;
            }
            return -1;
        }

        int[] getOrCreate(int location) {
            int slot = find(location);
            if (slot < 0) {
                if ((size + 1) * 2 >= keys.length) {
                    grow();
                    slot = insertionSlot(location);
                } else {
                    slot = insertionSlot(location);
                }
                occupied[slot] = true;
                keys[slot] = location;
                values[slot] = new int[16];
                size++;
            }
            return values[slot];
        }

        void clear() {
            Arrays.fill(occupied, false);
            Arrays.fill(values, null);
            size = 0;
        }

        private int insertionSlot(int location) {
            int mask = keys.length - 1;
            int slot = mix(location) & mask;
            while (occupied[slot]) slot = (slot + 1) & mask;
            return slot;
        }

        private void grow() {
            int[] oldKeys = keys;
            int[][] oldValues = values;
            boolean[] oldOccupied = occupied;
            keys = new int[oldKeys.length << 1];
            values = new int[keys.length][];
            occupied = new boolean[keys.length];
            size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                if (oldOccupied[i]) {
                    int slot = insertionSlot(oldKeys[i]);
                    occupied[slot] = true;
                    keys[slot] = oldKeys[i];
                    values[slot] = oldValues[i];
                    size++;
                }
            }
        }
    }

    private final Counters counters;
    private final ValueTable values = new ValueTable();
    private final MatrixTable matrices = new MatrixTable();

    GlUniformState(Counters counters) {
        if (counters == null) throw new IllegalArgumentException("Uniform diagnostic counters are required");
        this.counters = counters;
    }

    boolean needsIntWrite(int location, int value) {
        if (location < 0) return false;
        int slot = values.find(location);
        if (slot >= 0 && values.types[slot] == TYPE_INT && values.values[slot] == value) {
            counters.recordIntSkip();
            return false;
        }
        return true;
    }

    void markIntWritten(int location, int value) {
        if (location >= 0) values.put(location, TYPE_INT, value);
    }

    boolean needsFloatWrite(int location, float value) {
        if (location < 0) return false;
        int bits = Float.floatToRawIntBits(value);
        int slot = values.find(location);
        if (slot >= 0 && values.types[slot] == TYPE_FLOAT && values.values[slot] == bits) {
            counters.recordFloatSkip();
            return false;
        }
        return true;
    }

    void markFloatWritten(int location, float value) {
        if (location >= 0) values.put(location, TYPE_FLOAT, Float.floatToRawIntBits(value));
    }

    boolean needsVec2Write(int location, float x, float y) {
        if (location < 0) return false;
        long bits = pack(Float.floatToRawIntBits(x), Float.floatToRawIntBits(y));
        int slot = values.find(location);
        if (slot >= 0 && values.types[slot] == TYPE_VEC2 && values.values[slot] == bits) {
            counters.recordVec2Skip();
            return false;
        }
        return true;
    }

    void markVec2Written(int location, float x, float y) {
        if (location >= 0) {
            values.put(location, TYPE_VEC2, pack(Float.floatToRawIntBits(x), Float.floatToRawIntBits(y)));
        }
    }

    boolean needsMat4Write(int location, float[] source, int offset) {
        checkMatrix(source, offset);
        if (location < 0) return false;
        int slot = matrices.find(location);
        if (slot >= 0 && matches(matrices.values[slot], source, offset)) {
            counters.recordMat4Skip();
            return false;
        }
        return true;
    }

    /** Commit after glUniformMatrix4fv has actually been issued. */
    void markMat4Written(int location, float[] source, int offset) {
        checkMatrix(source, offset);
        if (location < 0) return;
        int[] snapshot = matrices.getOrCreate(location);
        for (int i = 0; i < 16; i++) snapshot[i] = Float.floatToRawIntBits(source[offset + i]);
    }

    /** Clear all program-local values after external GL mutation or context replacement. */
    void invalidateAll() {
        values.clear();
        matrices.clear();
    }

    private static boolean matches(int[] previous, float[] source, int offset) {
        for (int i = 0; i < 16; i++) {
            if (previous[i] != Float.floatToRawIntBits(source[offset + i])) return false;
        }
        return true;
    }

    private static void checkMatrix(float[] source, int offset) {
        if (source == null || offset < 0 || offset > source.length - 16) {
            throw new IllegalArgumentException("A 4x4 matrix requires 16 values from a valid offset");
        }
    }

    private static long pack(int first, int second) {
        return ((long) first << 32) | (second & 0xffffffffL);
    }

    private static int mix(int value) {
        int hash = value;
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        hash ^= hash >>> 15;
        hash *= 0x846ca68b;
        hash ^= hash >>> 16;
        return hash;
    }

    private static long increment(long value) {
        return value == Long.MAX_VALUE ? value : value + 1L;
    }
}
