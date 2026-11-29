package dev.lsiwo.motionfg;

import android.annotation.SuppressLint;
import android.graphics.PixelFormat;
import android.os.Build;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceView;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Creates an app-owned child layer beneath a SurfaceView and excludes only that
 * child layer from Android 13 screen mirroring.
 *
 * SurfaceView.getSurfaceControl() is used solely as a parent, which is its documented
 * public use. The child SurfaceControl is owned by Motion FG, so the hidden
 * setSkipScreenshot transaction does not mutate the read-only SurfaceView control.
 */
@SuppressLint("BlockedPrivateApi")
final class CaptureSurfaceExclusion {
    private static final String TAG = "MotionFG";

    private CaptureSurfaceExclusion() { }

    static OutputSurface create(SurfaceView host, int width, int height) {
        if (Build.VERSION.SDK_INT >= 34 || Build.VERSION.SDK_INT < 29 || host == null) return null;
        SurfaceControl parent = host.getSurfaceControl();
        if (parent == null || !parent.isValid()) return null;

        SurfaceControl child = null;
        Surface output = null;
        try {
            child = new SurfaceControl.Builder()
                    .setName("Motion FG generated output (excluded from capture)")
                    .setParent(parent)
                    .setBufferSize(Math.max(1, width), Math.max(1, height))
                    .setFormat(PixelFormat.RGBA_8888)
                    .setOpaque(true)
                    .build();

            // The transaction changes only the SurfaceControl created above.
            SurfaceControl.Transaction transaction = new SurfaceControl.Transaction();
            try {
                Method setSkipScreenshot = SurfaceControl.Transaction.class.getDeclaredMethod(
                        "setSkipScreenshot", SurfaceControl.class, boolean.class);
                setSkipScreenshot.setAccessible(true);
                setSkipScreenshot.invoke(transaction, child, true);
                invoke(transaction, "show", new Class<?>[] { SurfaceControl.class }, child);
                transaction.apply();
            } finally {
                transaction.close();
            }

            output = new Surface(child);
            if (!output.isValid()) throw new IllegalStateException("Excluded EGL output surface is invalid");
            Log.i(TAG, "Created app-owned EGL output child with SKIP_SCREENSHOT");
            return new OutputSurface(child, output);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Throwable cause = error;
            if (error instanceof InvocationTargetException
                    && ((InvocationTargetException) error).getCause() != null) {
                cause = ((InvocationTargetException) error).getCause();
            }
            Log.e(TAG, "Could not create a mirrored-display-safe EGL output child", cause);
            if (output != null) output.release();
            if (child != null) {
                SurfaceControl.Transaction cleanup = new SurfaceControl.Transaction();
                try {
                    invoke(cleanup, "remove", new Class<?>[] { SurfaceControl.class }, child);
                    cleanup.apply();
                } catch (ReflectiveOperationException | RuntimeException cleanupError) {
                    Log.w(TAG, "Could not remove failed output child", cleanupError);
                } finally {
                    cleanup.close();
                }
                child.release();
            }
            return null;
        }
    }

    private static Object invoke(Object target, String name, Class<?>[] parameterTypes, Object... args)
            throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return method.invoke(target, args);
    }

    static final class OutputSurface implements AutoCloseable {
        private SurfaceControl control;
        private Surface surface;
        private boolean visible = true;

        OutputSurface(SurfaceControl control, Surface surface) {
            this.control = control;
            this.surface = surface;
        }

        Surface surface() {
            return surface;
        }

        /** Hide generated pixels behind Android System UI without detaching EGL. */
        void setVisible(boolean show) {
            SurfaceControl currentControl = control;
            if (currentControl == null || visible == show || !currentControl.isValid()) return;
            visible = show;
            SurfaceControl.Transaction transaction = new SurfaceControl.Transaction();
            try {
                transaction.setAlpha(currentControl, show ? 1f : 0f).apply();
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not update generated output visibility", error);
            } finally {
                transaction.close();
            }
        }

        boolean resize(int width, int height) {
            Surface currentSurface = surface;
            SurfaceControl currentControl = control;
            if (currentSurface == null || currentControl == null || !currentSurface.isValid()
                    || width < 1 || height < 1) return false;
            // Surface.setBuffersGeometry() is not part of the Android 13 public
            // Surface API. Reflecting it fails on API 33 and the old code then
            // disabled output, leaving the host permanently at 1x1. The associated
            // Surface gets its dequeue size from the owning SurfaceControl.
            SurfaceControl.Transaction transaction = new SurfaceControl.Transaction();
            try {
                transaction.setBufferSize(currentControl, width, height).apply();
                Log.i(TAG, "Resized excluded EGL output to " + width + "x" + height);
                return true;
            } catch (RuntimeException error) {
                Log.e(TAG, "Could not resize excluded output child", error);
                return false;
            } finally {
                transaction.close();
            }
        }

        @Override public void close() {
            Surface oldSurface = surface;
            SurfaceControl oldControl = control;
            surface = null;
            control = null;
            if (oldSurface != null) oldSurface.release();
            if (oldControl != null) {
                SurfaceControl.Transaction transaction = new SurfaceControl.Transaction();
                try {
                    invoke(transaction, "remove", new Class<?>[] { SurfaceControl.class }, oldControl);
                    transaction.apply();
                } catch (ReflectiveOperationException | RuntimeException error) {
                    Log.w(TAG, "Output child was already detached", error);
                } finally {
                    transaction.close();
                }
                oldControl.release();
            }
        }
    }
}
