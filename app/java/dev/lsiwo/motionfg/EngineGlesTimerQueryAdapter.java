package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

/**
 * Optional non-blocking GLES timer-query adapter for the experimental engine.
 *
 * The adapter uses GL_EXT_disjoint_timer_query when the active GLES 3 context
 * exposes it. It polls QUERY_RESULT_AVAILABLE before reading a result and never
 * waits for the GPU. Query objects are preallocated in a bounded three-slot ring
 * per stage. A disjoint event invalidates the complete cost-model window and all
 * pending samples. On unsupported drivers the adapter stays disabled; the
 * frame-pipeline coordinator instead collects a conservative aggregate duration
 * through GLES 3.0 sync objects polled with a zero timeout.
 *
 * All methods are confined to the owning GL thread/context. Call poll() once per
 * frame, then bracket each measured stage with begin(stage)/end(). Context loss
 * must use abandonContext(), not close(), because GL deletion calls are invalid
 * after the owning context has been lost.
 */
final class EngineGlesTimerQueryAdapter implements AutoCloseable {
    private static final String TIMER_EXTENSION = "GL_EXT_disjoint_timer_query";
    private static final int GL_NUM_EXTENSIONS_VALUE = 0x821D;
    private static final int TIME_ELAPSED_EXT = 0x88BF;
    private static final int QUERY_COUNTER_BITS_EXT = 0x8864;
    private static final int QUERY_RESULT_EXT = 0x8866;
    private static final int QUERY_RESULT_AVAILABLE_EXT = 0x8867;
    private static final int GPU_DISJOINT_EXT = 0x8FBB;
    private static final int MIN_TIMER_COUNTER_BITS = 30;
    private static final int SLOTS_PER_STAGE = 3;
    private static final int QUERY_COUNT = EngineGpuStageCostModel.STAGE_COUNT * SLOTS_PER_STAGE;

    private final EngineGpuStageCostModel costModel;
    private final int[] queries = new int[QUERY_COUNT];
    private final boolean[] pending = new boolean[QUERY_COUNT];
    private final boolean[] discard = new boolean[QUERY_COUNT];
    private final int[] nextSlot = new int[EngineGpuStageCostModel.STAGE_COUNT];
    private final int[] scratch = new int[1];

    private int activeQuery = -1;
    private int counterBits;
    private int configuredWidth, configuredHeight, configuredFormat;
    private long configuredContextGeneration;
    private boolean configured, supported, closed;

    EngineGlesTimerQueryAdapter(EngineGpuStageCostModel costModel) {
        if (costModel == null) throw new IllegalArgumentException("GPU cost model is required");
        this.costModel = costModel;
    }

    /**
     * Configure once per capture geometry, output format and EGL context generation.
     * Returns false when this driver does not expose a sufficiently precise timer query.
     */
    boolean configure(int width, int height, int formatKey, long contextGeneration) {
        ensureOpen();
        GlContext.ensureCurrentContextAlive("timer-query configuration");
        if (width <= 0 || height <= 0 || formatKey < 0 || contextGeneration < 0L) {
            throw new IllegalArgumentException("Invalid timer-query configuration");
        }
        if (configured && configuredWidth == width && configuredHeight == height
                && configuredFormat == formatKey
                && configuredContextGeneration == contextGeneration) {
            return supported;
        }

        releaseQueryNames();
        GlContext.ensureCurrentContextAlive("timer-query configuration after releasing old names");
        costModel.configure(width, height, formatKey, contextGeneration);
        configuredWidth = width;
        configuredHeight = height;
        configuredFormat = formatKey;
        configuredContextGeneration = contextGeneration;
        configured = true;
        supported = false;
        counterBits = 0;

        if (!hasTimerQueryExtension()) return false;
        glGetQueryiv(TIME_ELAPSED_EXT, QUERY_COUNTER_BITS_EXT, scratch, 0);
        int queryError = glGetError();
        GlContext.throwIfContextLost(queryError, "timer-query capability probe");
        counterBits = scratch[0];
        // The cost model discards samples above 500 ms. 30 bits guarantee at
        // least one second of range, avoiding 32-bit nanosecond wrap for accepted samples.
        if (queryError != GL_NO_ERROR || counterBits < MIN_TIMER_COUNTER_BITS) {
            drainGlErrors();
            return false;
        }

        glGenQueries(QUERY_COUNT, queries, 0);
        int allocationError = glGetError();
        GlContext.throwIfContextLost(allocationError, "timer-query allocation");
        if (allocationError != GL_NO_ERROR || containsZeroQuery()) {
            releaseQueryNames();
            drainGlErrors();
            return false;
        }
        supported = true;
        return true;
    }

    boolean isSupported() {
        ensureOpen();
        return supported;
    }

    /** True when a timed calibration still owns at least one result slot. */
    boolean hasPendingSamples() {
        ensureOpen();
        for (boolean samplePending : pending) {
            if (samplePending) return true;
        }
        return false;
    }

    boolean usesCostModel(EngineGpuStageCostModel expectedModel) {
        ensureOpen();
        return expectedModel != null && costModel == expectedModel;
    }

    int timerCounterBits() {
        ensureOpen();
        return counterBits;
    }

    /**
     * Poll pending queries without waiting. Results are consumed only after
     * GL_QUERY_RESULT_AVAILABLE_EXT is true and the disjoint flag is clear.
     * Returns the number of valid stage samples delivered to the cost model.
     */
    int poll() {
        ensureOpen();
        if (!supported) return 0;
        GlContext.ensureCurrentContextAlive("timer-query polling");

        glGetIntegerv(GPU_DISJOINT_EXT, scratch, 0);
        boolean disjoint = scratch[0] != 0;
        if (disjoint) {
            costModel.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW,
                    0L, true);
            for (int i = 0; i < QUERY_COUNT; i++) {
                if (pending[i]) discard[i] = true;
            }
        }

        int completed = 0;
        for (int i = 0; i < QUERY_COUNT; i++) {
            if (!pending[i]) continue;
            glGetQueryObjectuiv(queries[i], QUERY_RESULT_AVAILABLE_EXT, scratch, 0);
            if (scratch[0] == 0) continue;

            if (!disjoint && !discard[i]) {
                glGetQueryObjectuiv(queries[i], QUERY_RESULT_EXT, scratch, 0);
                long durationNanos = Integer.toUnsignedLong(scratch[0]);
                costModel.recordGpuDurationNanos(i / SLOTS_PER_STAGE, durationNanos, false);
                completed++;
            }
            pending[i] = false;
            discard[i] = false;
        }
        GlContext.checkGlError(glGetError(), "timer-query polling");
        return completed;
    }

    /**
     * Begin a sampled GPU stage. False means sampling is unsupported or all
     * slots for this stage are still pending; the caller must still run the pass.
     */
    boolean begin(int stage) {
        ensureOpen();
        validateStage(stage);
        if (!supported) return false;
        GlContext.ensureCurrentContextAlive("timer-query begin");
        if (activeQuery >= 0) {
            throw new IllegalStateException("GPU timer queries cannot be nested");
        }

        int start = nextSlot[stage];
        for (int offset = 0; offset < SLOTS_PER_STAGE; offset++) {
            int slot = (start + offset) % SLOTS_PER_STAGE;
            int index = stage * SLOTS_PER_STAGE + slot;
            if (pending[index]) continue;
            glBeginQuery(TIME_ELAPSED_EXT, queries[index]);
            GlContext.checkGlError(glGetError(), "timer-query begin");
            activeQuery = index;
            return true;
        }
        return false;
    }

    /** Finish the currently active sampled stage; no GL wait is performed. */
    void end() {
        ensureOpen();
        if (activeQuery < 0) throw new IllegalStateException("No GPU timer query is active");
        GlContext.ensureCurrentContextAlive("timer-query end");
        int completedIndex = activeQuery;
        glEndQuery(TIME_ELAPSED_EXT);
        GlContext.checkGlError(glGetError(), "timer-query end");
        pending[completedIndex] = true;
        discard[completedIndex] = false;
        int stage = completedIndex / SLOTS_PER_STAGE;
        int slot = completedIndex % SLOTS_PER_STAGE;
        nextSlot[stage] = (slot + 1) % SLOTS_PER_STAGE;
        activeQuery = -1;
    }

    /**
     * Drop Java-side names and samples after EGL_CONTEXT_LOST without issuing GL calls.
     * The same adapter object can be configured against a newly created context.
     */
    void abandonContext() {
        if (closed) return;
        java.util.Arrays.fill(queries, 0);
        java.util.Arrays.fill(pending, false);
        java.util.Arrays.fill(discard, false);
        java.util.Arrays.fill(nextSlot, 0);
        activeQuery = -1;
        counterBits = 0;
        configuredWidth = configuredHeight = configuredFormat = 0;
        configuredContextGeneration = 0L;
        configured = false;
        supported = false;
        costModel.invalidate();
    }

    private boolean hasTimerQueryExtension() {
        glGetIntegerv(GL_NUM_EXTENSIONS_VALUE, scratch, 0);
        GlContext.checkGlError(glGetError(), "timer-query extension count");
        int extensionCount = scratch[0];
        if (extensionCount <= 0 || extensionCount > 4096) return false;
        boolean found = false;
        for (int i = 0; i < extensionCount; i++) {
            String extension = glGetStringi(GL_EXTENSIONS, i);
            if (TIMER_EXTENSION.equals(extension)) {
                found = true;
                break;
            }
        }
        GlContext.checkGlError(glGetError(), "timer-query extension enumeration");
        return found;
    }

    private boolean containsZeroQuery() {
        for (int query : queries) if (query == 0) return true;
        return false;
    }

    private void releaseQueryNames() {
        if (GlContext.isCurrentContextLost()) {
            abandonContext();
            return;
        }
        if (activeQuery >= 0) {
            glEndQuery(TIME_ELAPSED_EXT);
            activeQuery = -1;
            if (GlContext.isCurrentContextLost()) {
                abandonContext();
                return;
            }
        }
        if (!allQueryNamesZero()) glDeleteQueries(QUERY_COUNT, queries, 0);
        java.util.Arrays.fill(queries, 0);
        java.util.Arrays.fill(pending, false);
        java.util.Arrays.fill(discard, false);
        java.util.Arrays.fill(nextSlot, 0);
    }

    private boolean allQueryNamesZero() {
        for (int query : queries) if (query != 0) return false;
        return true;
    }

    private static void validateStage(int stage) {
        if (stage < 0 || stage >= EngineGpuStageCostModel.STAGE_COUNT) {
            throw new IllegalArgumentException("Unknown GPU timer stage");
        }
    }

    private static void drainGlErrors() {
        for (int i = 0; i < 8; i++) {
            int error = glGetError();
            GlContext.throwIfContextLost(error, "timer-query error drain");
            if (error == GL_NO_ERROR) return;
        }
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("GPU timer-query adapter is closed");
    }

    @Override public void close() {
        if (closed) return;
        if (GlContext.isCurrentContextLost()) {
            abandonContext();
            closed = true;
            return;
        }
        releaseQueryNames();
        costModel.invalidate();
        configured = false;
        supported = false;
        closed = true;
    }
}
