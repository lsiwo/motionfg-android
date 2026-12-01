package dev.lsiwo.motionfg;

import static android.opengl.EGL14.*;

import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.view.Surface;

final class GlContext implements AutoCloseable {
    static final int SDR = 0, PQ = 1, SCRGB = 2, RAW = -1;
    private static final int ES3 = 0x0040;
    private static final int RECORDABLE = 0x3142;
    private static final int COLORSPACE = 0x309d;
    private static final int BT2020_PQ = 0x3340;
    private static final int SCRGB_LINEAR = 0x3350;
    private static final int COMPONENT_TYPE = 0x3339;
    private static final int COMPONENT_FLOAT = 0x333b;
    static final int GL_CONTEXT_LOST = 0x0507;
    private static int references;
    private static final ThreadLocal<GlContext> CURRENT_CONTEXT = new ThreadLocal<>();
    private boolean contextLost;

    /** EGL failures retain their numeric code so the render loop can distinguish
     * a lost context from a destroyed window surface or a configuration error. */
    static final class EglException extends IllegalStateException {
        final int errorCode;

        EglException(String message, int errorCode) {
            super(message + " (EGL 0x" + Integer.toHexString(errorCode) + ")");
            this.errorCode = errorCode;
        }

        boolean isContextLost() { return errorCode == EGL_CONTEXT_LOST; }

        boolean isSurfaceLost() {
            return errorCode == EGL_BAD_SURFACE || errorCode == EGL_BAD_NATIVE_WINDOW
                    || errorCode == EGL_BAD_CURRENT_SURFACE;
        }
    }

    private EGLDisplay display = EGL_NO_DISPLAY;
    private EGLContext context = EGL_NO_CONTEXT;
    private EGLConfig config;
    private int minSwapInterval, maxSwapInterval;
    private EGLSurface offscreen = EGL_NO_SURFACE, target = EGL_NO_SURFACE, current = EGL_NO_SURFACE;
    final int mode;

    GlContext(boolean requestHdr, boolean encoder) {
        this(requestHdr ? PQ : SDR, encoder);
    }

    GlContext(int mode, boolean encoder) {
        this.mode = mode;
        display = acquireDisplay();
        try {
            String ext = eglQueryString(display, EGL_EXTENSIONS);
            if (mode == PQ && (ext == null || !ext.contains("EGL_EXT_gl_colorspace_bt2020_pq"))) {
                throw new IllegalStateException(AppText.get(R.string.egl_bt_2020_pq_color_space_unavailable));
            }
            if (mode == SCRGB && (ext == null || !ext.contains("EGL_EXT_gl_colorspace_scrgb_linear")
                    || !ext.contains("EGL_EXT_pixel_format_float"))) {
                throw new IllegalStateException(AppText.get(R.string.egl_scrgb_fp16_surface_unavailable));
            }
            config = choose(encoder);
            if (config == null) throw error(AppText.get(R.string.egl_configuration_unavailable));
            minSwapInterval = attribute(config, EGL_MIN_SWAP_INTERVAL);
            maxSwapInterval = attribute(config, EGL_MAX_SWAP_INTERVAL);
            // Keep the renderer on the broadly supported GLES 3.0 baseline.
            // The frame-generation pipeline does not depend on optional shader extensions.
            context = eglCreateContext(display, config, EGL_NO_CONTEXT,
                    new int[] { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE }, 0);
            if (context == EGL_NO_CONTEXT) throw error(AppText.get(R.string.creating_gles_context));
            offscreen = eglCreatePbufferSurface(display, config,
                    new int[] { EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE }, 0);
            if (offscreen == EGL_NO_SURFACE) throw error(AppText.get(R.string.creating_gles_buffer));
            offscreen();
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }


    private static synchronized EGLDisplay acquireDisplay() {
        EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (d == EGL_NO_DISPLAY) {
            throw new IllegalStateException(AppText.get(R.string.could_not_initialize_egl));
        }
        if (references == 0 && !eglInitialize(d, new int[2], 0, new int[2], 0)) {
            int error = eglGetError();
            throw new EglException(AppText.get(R.string.could_not_initialize_egl), error);
        }
        references++;
        return d;
    }

    private static synchronized void releaseDisplay(EGLDisplay d) {
        if (--references == 0) eglTerminate(d);
    }

    private EGLConfig choose(boolean encoder) {
        int bits = mode == SCRGB ? 16 : (mode == PQ ? 10 : 8);
        int[] base = {
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                EGL_RENDERABLE_TYPE, ES3, EGL_RED_SIZE, bits, EGL_GREEN_SIZE, bits,
                EGL_BLUE_SIZE, bits, EGL_ALPHA_SIZE, mode == PQ ? 2 : bits,
                EGL_NONE, EGL_NONE, EGL_NONE
        };
        if (mode == SCRGB) {
            base[12] = COMPONENT_TYPE;
            base[13] = COMPONENT_FLOAT;
        } else if (encoder && mode == SDR) {
            base[12] = RECORDABLE;
            base[13] = EGL_TRUE;
        }
        EGLConfig[] configs = new EGLConfig[40];
        int[] n = new int[1];
        if (!eglChooseConfig(display, base, 0, configs, 0, configs.length, n, 0)) return null;
        EGLConfig fallback = null;
        for (int i = 0; i < n[0]; i++) {
            EGLConfig candidate = configs[i];
            if (attribute(candidate, EGL_RED_SIZE) != bits || attribute(candidate, EGL_GREEN_SIZE) != bits
                    || attribute(candidate, EGL_BLUE_SIZE) != bits) continue;
            if (encoder) return candidate;
            if (fallback == null) fallback = candidate;
            if (attribute(candidate, EGL_MIN_SWAP_INTERVAL) == 0
                    && attribute(candidate, EGL_MAX_SWAP_INTERVAL) >= 1) return candidate;
        }
        return fallback;
    }

    private int attribute(EGLConfig eglConfig, int name) {
        int[] value = new int[1];
        return eglGetConfigAttrib(display, eglConfig, name, value, 0) ? value[0] : -1;
    }

    void attach(Surface surface) {
        detach();
        int color = mode == PQ ? BT2020_PQ : SCRGB_LINEAR;
        int[] attrs = mode == SDR ? new int[] { EGL_NONE } : new int[] { COLORSPACE, color, EGL_NONE };
        target = eglCreateWindowSurface(display, config, surface, attrs, 0);
        if (target == EGL_NO_SURFACE) throw error(AppText.get(R.string.egl_output_surface_unavailable));
        if (mode != SDR) {
            int[] actual = new int[1];
            if (eglQuerySurface(display, target, COLORSPACE, actual, 0)) {
                if (actual[0] != color) throw new IllegalStateException(AppText.get(R.string.egl_opened_a_different_color_space));
            } else {
                int queryError = eglGetError();
                if (queryError == EGL_CONTEXT_LOST) {
                    contextLost = true;
                    throw new EglException(AppText.get(R.string.egl_opened_a_different_color_space), queryError);
                }
            }
        }
        screen();
    }

    boolean isContextLost() { return contextLost; }

    /**
     * Poll pending GLES errors before resource teardown. A context-loss error may
     * not have been observed by a rendering pass yet; non-context errors are
     * drained here because the owning graph is already entering cleanup.
     */
    static boolean isCurrentContextLost() {
        GlContext currentContext = CURRENT_CONTEXT.get();
        if (currentContext == null) return false;
        if (currentContext.isContextLost()) return true;
        for (int i = 0; i < 8; i++) {
            int error = android.opengl.GLES30.glGetError();
            if (error == GL_CONTEXT_LOST) {
                currentContext.markContextLostFromGl();
                return true;
            }
            if (error == 0) return false;
        }
        return currentContext.isContextLost();
    }

    /** Mark and surface GL_CONTEXT_LOST before any owner attempts local cleanup. */
    static void throwIfContextLost(int error, String operation) {
        if (error != GL_CONTEXT_LOST) return;
        GlContext currentContext = CURRENT_CONTEXT.get();
        if (currentContext != null) currentContext.markContextLostFromGl();
        throw new EglException("OpenGL ES context lost during " + operation, EGL_CONTEXT_LOST);
    }

    /** Shared error conversion used by the experimental GPU owners. */
    static void checkGlError(int error, String operation) {
        if (error == 0) return;
        throwIfContextLost(error, operation);
        throw new IllegalStateException("GLES error 0x" + Integer.toHexString(error)
                + " during " + operation);
    }

    /** Require the exact EGL context expected by a GPU owner on the calling GL thread. */
    static void ensureCurrent(GlContext expected, String operation) {
        if (expected == null) throw new IllegalArgumentException("Expected EGL context is required");
        if (CURRENT_CONTEXT.get() != expected) {
            throw new IllegalStateException("The owning EGL context is not current on this GL thread during " + operation);
        }
        ensureCurrentContextAlive(operation);
    }

    /** Fail before issuing more GLES work when this thread's context is already lost. */
    static void ensureCurrentContextAlive(String operation) {
        if (isCurrentContextLost()) {
            throw new EglException("OpenGL ES context lost before " + operation, EGL_CONTEXT_LOST);
        }
    }

    void markContextLostFromGl() {
        contextLost = true;
    }

    EglException contextLostFromGl() {
        markContextLostFromGl();
        return new EglException("OpenGL ES context lost", EGL_CONTEXT_LOST);
    }

    void screen() { makeCurrent(target); }
    void offscreen() { makeCurrent(offscreen); }
    boolean swapInterval(int interval) {
        if (!eglSwapInterval(display, interval)) {
            int error = eglGetError();
            if (error == EGL_CONTEXT_LOST) {
                contextLost = true;
                throw new EglException("Could not change EGL swap interval", error);
            }
            return false;
        }
        return interval >= minSwapInterval && interval <= maxSwapInterval;
    }

    boolean swap(long presentationNs) {
        if (presentationNs >= 0 && !android.opengl.EGLExt.eglPresentationTimeANDROID(display, target, presentationNs)) {
            throw error(AppText.get(R.string.video_timestamp));
        }
        if (!eglSwapBuffers(display, target)) {
            throw error(AppText.get(R.string.egl_could_not_present_the_frame));
        }
        return true;
    }

    private void makeCurrent(EGLSurface surface) {
        if (surface == EGL_NO_SURFACE) throw new IllegalStateException(AppText.get(R.string.no_egl_surface));
        if (surface != current && !eglMakeCurrent(display, surface, surface, context)) throw error(AppText.get(R.string.switching_egl_surfaces));
        current = surface;
        CURRENT_CONTEXT.set(this);
    }

    void detach() {
        if (target == EGL_NO_SURFACE) return;
        if (contextLost) {
            target = EGL_NO_SURFACE;
            current = EGL_NO_SURFACE;
            return;
        }
        offscreen();
        if (!eglDestroySurface(display, target)) {
            int error = eglGetError();
            if (error == EGL_CONTEXT_LOST) {
                contextLost = true;
                throw new EglException("Could not destroy the EGL window surface", error);
            }
            if (error != EGL_BAD_SURFACE) {
                throw new EglException("Could not destroy the EGL window surface", error);
            }
        }
        target = EGL_NO_SURFACE;
    }

    private EglException error(String message) {
        int error = eglGetError();
        if (error == EGL_CONTEXT_LOST) contextLost = true;
        return new EglException(message, error);
    }

    @Override public void close() {
        if (display == EGL_NO_DISPLAY) return;
        EGLDisplay closingDisplay = display;
        try {
            if (!contextLost && current != EGL_NO_SURFACE) {
                eglMakeCurrent(closingDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            }
            if (target != EGL_NO_SURFACE) eglDestroySurface(closingDisplay, target);
            if (offscreen != EGL_NO_SURFACE) eglDestroySurface(closingDisplay, offscreen);
            if (context != EGL_NO_CONTEXT) eglDestroyContext(closingDisplay, context);
        } finally {
            display = EGL_NO_DISPLAY;
            context = EGL_NO_CONTEXT;
            target = offscreen = current = EGL_NO_SURFACE;
            if (CURRENT_CONTEXT.get() == this) CURRENT_CONTEXT.remove();
            releaseDisplay(closingDisplay);
            eglReleaseThread();
        }
    }
}
