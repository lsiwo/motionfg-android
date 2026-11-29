package dev.lsiwo.motionfg;

import android.os.Build;
import android.util.Log;
import android.view.SurfaceControl;
import android.view.SurfaceView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Excludes Motion FG's own output buffer from Android 13 full-display mirroring.
 *
 * Android 13 does not expose the MediaProjection single-app source chooser. The
 * SurfaceControl SKIP_SCREENSHOT flag is the only per-layer mechanism that tells
 * SurfaceFlinger to omit an app's own rendered surface from mirroring/recording
 * without making the surface secure (which can blank the capture).
 *
 * The transaction method is @hide, therefore this adapter uses guarded reflection.
 * Callers must fail closed and keep the output surface collapsed if it is unavailable.
 */
final class CaptureSurfaceExclusion {
    private static final String TAG = "MotionFG";

    private CaptureSurfaceExclusion() { }

    static boolean exclude(SurfaceView view) {
        if (view == null) return false;
        if (Build.VERSION.SDK_INT >= 34) return true;
        if (Build.VERSION.SDK_INT < 29 || !view.isAttachedToWindow()) return false;

        SurfaceControl control;
        try {
            control = view.getSurfaceControl();
        } catch (RuntimeException error) {
            Log.e(TAG, "Could not obtain Motion FG output SurfaceControl", error);
            return false;
        }
        if (control == null) return false;

        Object transaction = null;
        try {
            Class<?> transactionClass = Class.forName("android.view.SurfaceControl$Transaction");
            Constructor<?> constructor = transactionClass.getConstructor();
            transaction = constructor.newInstance();

            Method setSkipScreenshot = transactionClass.getDeclaredMethod(
                    "setSkipScreenshot", SurfaceControl.class, boolean.class);
            setSkipScreenshot.setAccessible(true);
            setSkipScreenshot.invoke(transaction, control, true);

            Method apply = transactionClass.getMethod("apply");
            apply.invoke(transaction);
            Log.i(TAG, "SurfaceFlinger SKIP_SCREENSHOT enabled for Motion FG output surface");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Throwable cause = error;
            if (error instanceof java.lang.reflect.InvocationTargetException
                    && ((java.lang.reflect.InvocationTargetException) error).getCause() != null) {
                cause = ((java.lang.reflect.InvocationTargetException) error).getCause();
            }
            Log.e(TAG, "This Android build does not allow per-surface capture exclusion; "
                    + "keeping Motion FG output at 1x1 to avoid self-capture feedback", cause);
            return false;
        } finally {
            if (transaction != null) {
                try {
                    transaction.getClass().getMethod("close").invoke(transaction);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // The transaction has already been applied; some OEM builds do not expose close().
                }
            }
        }
    }
}
