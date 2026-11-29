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
        // Full-display projection includes Motion FG's own fullscreen presentation layer.
        // On Android 14+ always use the system chooser; Android 17 additionally restricts
        // that chooser to a single application in MainActivity.Api37.
        if (sdkInt < 34) return FULL_DISPLAY;
        return USER_CHOICE;
    }

    static boolean isFullDisplay(int sdkInt, int requested) {
        return resolve(requested, sdkInt) == FULL_DISPLAY;
    }
}
