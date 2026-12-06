package dev.lsiwo.motionfg;

/** User-facing processing modes. IDs deliberately preserve the old persisted PERFORMANCE value. */
enum CaptureProfile {
    NATIVE(0, 100),
    BALANCED(4, 94),
    PERFORMANCE(3, 85);

    static final int NATIVE_ID = 0;
    static final int BALANCED_ID = 4;
    static final int PERFORMANCE_ID = 3;

    private final int persistedId;
    final int percent;

    CaptureProfile(int persistedId, int percent) {
        this.persistedId = persistedId;
        this.percent = percent;
    }

    int persistedId() { return persistedId; }
    boolean isPerformance() { return this == PERFORMANCE; }

    /**
     * Reads both the new stable IDs and legacy ordinal preferences:
     * old QUALITY (1) and BALANCED (2) map to Native; old PERFORMANCE (3) stays Performance.
     */
    static CaptureProfile at(int storedValue) {
        if (storedValue == BALANCED_ID) return BALANCED;
        return storedValue == PERFORMANCE_ID ? PERFORMANCE : NATIVE;
    }
}
