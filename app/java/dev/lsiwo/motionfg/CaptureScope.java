package dev.lsiwo.motionfg;

/** Persisted source-selection policy for MediaProjection. */
final class CaptureScope {
    static final String PREFERENCE = "capture_scope";
    static final int FULL_DISPLAY = 0;
    static final int USER_CHOICE = 1;

    private CaptureScope() { }

    static int defaultFor(int sdkInt) {
        return sdkInt >= 34 ? USER_CHOICE : FULL_DISPLAY;
    }

    static int resolve(int requested, int sdkInt) {
        if (sdkInt < 34) return FULL_DISPLAY;
        return requested == USER_CHOICE ? USER_CHOICE : FULL_DISPLAY;
    }

    static boolean isFullDisplay(int sdkInt, int requested) {
        return resolve(requested, sdkInt) == FULL_DISPLAY;
    }
}
