package dev.lsiwo.motionfg;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.List;

public final class MotionOverlay extends AccessibilityService {
    interface ProfileChange { void apply(RenderSettings settings); }

    // AccessibilityService is a Context. Never keep it in a static strong field:
    // the framework owns the live service, while this weak reference is only a lookup aid.
    private static final Object ACTIVE_LOCK = new Object();
    private static WeakReference<MotionOverlay> active = new WeakReference<>(null);

    static MotionOverlay getActive() {
        synchronized (ACTIVE_LOCK) {
            return active.get();
        }
    }

    private static void setActive(MotionOverlay service) {
        synchronized (ACTIVE_LOCK) {
            active = new WeakReference<>(service);
        }
    }

    private boolean clearActiveReference() {
        synchronized (ACTIVE_LOCK) {
            if (active.get() != this) return false;
            active = new WeakReference<>(null);
            return true;
        }
    }
    // Never mark the full-screen transparent host as FLAG_SECURE: some Android
    // implementations redact that entire window from MediaProjection, producing
    // a black whole-display stream. The rendered child surface remains protected.
    private static final int PASS_THROUGH = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
    private static final int CORNER = Gravity.TOP | Gravity.LEFT;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private DisplayManager displays;
    private MotionEngine engine;
    private RenderSettings profile;
    private ProfileChange change;
    private LinearLayout multiplierControl;
    private View multiplierWarning;
    private View targetControl;
    private View targetLabel;
    private FrameLayout screen;
    private SurfaceView surface;
    private Surface outputSurface;
    private CaptureSurfaceExclusion.OutputSurface excludedOutput;
    private TextView meter, bubble, quickStatus, inputRateValue, outputRateValue,
            displayRateValue, sessionSummary, quickColor;
    private String colorStatus = "";
    private ScrollView panel;
    private WindowManager.LayoutParams screenLayout, meterLayout, bubbleLayout, panelLayout;
    private boolean comparing, shadeOpening, outputReady, systemUiVisible, systemUiEventHint;
    private boolean panelAdvancedExpanded, stopConfirmationVisible;
    private final Runnable inspectSystemUi = this::refreshSystemUiVisibility;
    // Android 13 mirrors the complete display. Do not expand the presentation surface
    // until SurfaceFlinger confirms that its buffer is excluded from screen mirroring.
    private boolean outputExcludedFromCapture = Build.VERSION.SDK_INT >= 34;
    private boolean outputExclusionWarningShown;
    private int gameFps, outputFps, edgeTop, edgeBottom;
    private TextView swapDetails;
    private RenderPipelineProfiler.SwapSnapshot swapMetrics;
    private CaptureGeometry captureGeometry;
    private int bubbleX = -1, bubbleY = -1;
    private int meterX = -1, meterY = -1;
    private Insets safe = Insets.NONE;

    private final DisplayManager.DisplayListener displayChanges = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY || screen == null) return;
            applyInsets();
            publishOutput();
            updateMeter();
        }
    };

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        setActive(this);
        meterX = getSharedPreferences("overlay_ui", MODE_PRIVATE).getInt("meter_x", -1);
        meterY = getSharedPreferences("overlay_ui", MODE_PRIVATE).getInt("meter_y", -1);
        systemUiVisible = systemUiEventHint = false;
        android.util.Log.i("MotionFG", "Accessibility overlay service connected");
    }

    void show(MotionEngine render, RenderSettings settings, ProfileChange changes) {
        if (screen != null) return;
        Ui.applyTheme(this);
        engine = render;
        profile = settings;
        change = changes;
        windows = getSystemService(WindowManager.class);
        displays = getSystemService(DisplayManager.class);
        Context theme = new android.view.ContextThemeWrapper(this, R.style.MotionTheme);
        screen = new FrameLayout(theme);
        surface = new SurfaceView(theme);
        // Do not secure this host: Android 13 mirrors the full display, and a secure
        // overlay surface can be replaced by black in the MediaProjection stream.
        surface.setSecure(false);
        // On Android 13 this SurfaceView is a transparent parent/container. EGL
        // renders to an app-owned child SurfaceControl with SKIP_SCREENSHOT, so
        // MediaProjection mirrors the game but not Motion FG's generated output.
        if (Build.VERSION.SDK_INT < 34) surface.getHolder().setFormat(PixelFormat.TRANSLUCENT);
        surface.setVisibility(View.VISIBLE);
        surface.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                Display d = display();
                if (Build.VERSION.SDK_INT < 34) clearTransparentHost(holder.getSurface());
                if (Build.VERSION.SDK_INT >= 34) {
                    outputSurface = holder.getSurface();
                    outputExcludedFromCapture = true;
                } else {
                    Rect frame = holder.getSurfaceFrame();
                    excludedOutput = CaptureSurfaceExclusion.create(surface,
                            Math.max(1, frame.width()), Math.max(1, frame.height()));
                    outputSurface = excludedOutput == null ? null : excludedOutput.surface();
                    outputExcludedFromCapture = outputSurface != null;
                    if (!outputExcludedFromCapture) showCaptureExclusionWarning();
                }
                if (outputSurface != null && outputSurface.isValid()) {
                    render.setOutput(outputSurface, d == null ? 60f : d.getRefreshRate(),
                            DemoActivity.rateLimit(d));
                }
                applyOutputVisibility();
            }

            @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                if (Build.VERSION.SDK_INT < 34) clearTransparentHost(holder.getSurface());
                publishOutput();
            }

            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                outputExcludedFromCapture = Build.VERSION.SDK_INT >= 34;
                render.detachOutput();
                if (excludedOutput != null) {
                    excludedOutput.close();
                    excludedOutput = null;
                }
                outputSurface = null;
            }
        });
        screen.addView(surface, new FrameLayout.LayoutParams(1, 1, Gravity.TOP | Gravity.LEFT));
        meter = Ui.text(theme, "— / — FPS", 14, Ui.LIME, true);
        meter.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        meter.setBackground(Ui.surface(theme, Ui.CARD, Ui.BORDER, 12));
        meter.setElevation(Ui.dp(theme, 5));
        int pad = Ui.dp(theme, 8);
        meter.setPadding(pad, pad / 2, pad, pad / 2);
        meter.setVisibility(View.GONE);
        meter.setOnTouchListener(new DragMeter());
        // A tap that never became a drag opens the same quick panel as the FG bubble.
        // Without a click listener performClick() was a no-op and accessibility
        // services had no action to offer on the counter window.
        meter.setOnClickListener(view -> togglePanel());
        meter.setContentDescription(AppText.get(R.string.fps_counter));
        screen.setOnApplyWindowInsetsListener((v, insets) -> {
            screen.post(this::applyInsets);
            return insets;
        });
        screen.setBackgroundColor(Color.TRANSPARENT);
        screenLayout = layout(-1, -1, false, "Motion FG presentation");
        if (profile.hdr == RenderSettings.HDR10) {
            screenLayout.setColorMode(android.content.pm.ActivityInfo.COLOR_MODE_HDR);
        }
        applyInsets();
        windows.addView(screen, screenLayout);
        // The presentation host must stay FLAG_NOT_TOUCHABLE so game input passes
        // through. Put the FPS counter in its own small touchable accessibility window;
        // a child of the host can never receive touch events.
        meterLayout = layout(-2, -2, true, "Motion FG FPS counter");
        placeMeter();
        try {
            windows.addView(meter, meterLayout);
            meter.post(this::placeMeter);
        } catch (RuntimeException error) {
            // The FPS window is optional. Its failure must not prevent the in-game
            // controls bubble from being attached later in this method.
            meterLayout = null;
            android.util.Log.w("MotionFG", "FPS counter window unavailable; continuing without the meter", error);
        }
        // Initialize the pass-through surface and the FPS readout independently.
        applyOutputVisibility();

        bubbleX = getSharedPreferences("overlay_ui", MODE_PRIVATE).getInt("bubble_x", -1);
        bubbleY = getSharedPreferences("overlay_ui", MODE_PRIVATE).getInt("bubble_y", -1);
        bubble = Ui.button(theme, "FG", true, this::togglePanel);
        bubble.setGravity(Gravity.CENTER);
        bubble.setPadding(0, 0, 0, 0);
        bubble.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x550d121c),
                Ui.surface(theme, Ui.LIME, Ui.BORDER, 16), null));
        bubble.setElevation(Ui.dp(this, 7));
        bubble.setContentDescription(AppText.get(R.string.motion_fg_quick_settings));
        bubble.setOnTouchListener(new DragButton());
        int bubbleSize = Ui.dp(this, 48);
        bubbleLayout = layout(bubbleSize, bubbleSize, true, "Motion FG controls");
        placeBubble();
        try {
            windows.addView(bubble, bubbleLayout);
            android.util.Log.i("MotionFG", "In-game controls bubble attached");
        } catch (RuntimeException error) {
            // The presentation SurfaceView is essential; the draggable settings
            // bubble is optional and must not take down an otherwise valid session.
            android.util.Log.w("MotionFG", "Quick-settings bubble unavailable", error);
            bubble.setVisibility(View.GONE);
        }
        try {
            displays.registerDisplayListener(displayChanges, main);
        } catch (RuntimeException error) {
            android.util.Log.w("MotionFG", "Display listener unavailable; using the current display mode", error);
        }
    }

    private WindowManager.LayoutParams layout(int width, int height, boolean touchable, String title) {
        // No Motion FG accessibility window may be FLAG_SECURE while Android 13
        // captures the entire display: a secure visible layer can blank the projection.
        int flags = PASS_THROUGH | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        params.gravity = CORNER;
        params.setFitInsetsTypes(0);
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setTitle(title);
        return params;
    }

    private Display display() {
        return displays == null ? null : displays.getDisplay(Display.DEFAULT_DISPLAY);
    }

    private void applyInsets() {
        if (screen == null || windows == null || meter == null) return;
        try {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            safe = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            edgeTop = Math.max(Ui.dp(this, 24), safe.top);
            edgeBottom = Math.max(Ui.dp(this, 20), safe.bottom);
            if (metrics.getBounds().height() - edgeTop - edgeBottom < Ui.dp(this, 90)) {
                edgeTop = edgeBottom = 0;
            }
            placeMeter();
            if (bubbleLayout != null && bubble != null) {
                placeBubble();
                safeUpdateWindow(bubble, bubbleLayout, "bubble");
            }
            if (panel != null) placePanel();
        } catch (RuntimeException error) {
            android.util.Log.w("MotionFG", "Insets update raced with a system window change", error);
        }
    }

    /** Place the FPS counter independently from the quick-settings bubble. */
    private void placeMeter() {
        if (meter == null || screen == null || windows == null || meterLayout == null) return;
        Rect bounds = windows.getCurrentWindowMetrics().getBounds();
        if (meter.getMeasuredWidth() == 0 || meter.getMeasuredHeight() == 0) {
            meter.measure(
                    View.MeasureSpec.makeMeasureSpec(bounds.width(), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(bounds.height(), View.MeasureSpec.AT_MOST));
        }
        int margin = Ui.dp(this, 8);
        int minX = Math.max(safe.left, margin);
        int maxX = Math.max(minX, bounds.width() - safe.right - meter.getMeasuredWidth() - margin);
        int minY = Math.max(edgeTop, margin);
        int maxY = Math.max(minY, bounds.height() - edgeBottom - meter.getMeasuredHeight() - margin);
        if (meterX < 0 || meterY < 0) {
            meterX = minX;
            meterY = minY;
        }
        meterX = clamp(meterX, minX, maxX);
        meterY = clamp(meterY, minY, maxY);
        if (meterLayout.x != meterX || meterLayout.y != meterY) {
            meterLayout.x = meterX;
            meterLayout.y = meterY;
            safeUpdateWindow(meter, meterLayout, "FPS counter");
        }
    }

    private void safeUpdateWindow(View view, WindowManager.LayoutParams params, String label) {
        if (view == null || windows == null || !view.isAttachedToWindow()) return;
        try { windows.updateViewLayout(view, params); }
        catch (RuntimeException error) {
            android.util.Log.w("MotionFG", "Could not update " + label + " window", error);
        }
    }

    /**
     * The API 33 SurfaceView is only a transparent parent for the excluded child
     * layer. Clear its own buffer so it cannot cover the underlying game.
     */
    private void clearTransparentHost(Surface host) {
        if (host == null || !host.isValid()) return;
        Canvas canvas = null;
        try {
            canvas = host.lockCanvas(null);
            if (canvas != null) canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        } catch (RuntimeException error) {
            android.util.Log.w("MotionFG", "Could not clear the Android 13 SurfaceView host", error);
        } finally {
            if (canvas != null) {
                try { host.unlockCanvasAndPost(canvas); }
                catch (RuntimeException error) {
                    android.util.Log.w("MotionFG", "Could not post transparent SurfaceView host buffer", error);
                }
            }
        }
    }

    private void publishOutput() {
        Surface target = outputSurface;
        if (surface == null || engine == null || target == null || !target.isValid()) return;
        Display d = display();
        Rect frame = surface.getHolder().getSurfaceFrame();
        if (frame.width() > 0 && frame.height() > 0) {
            try {
                if (excludedOutput != null && !excludedOutput.resize(frame.width(), frame.height())) {
                    outputExcludedFromCapture = false;
                    applyOutputVisibility();
                    showCaptureExclusionWarning();
                    return;
                }
                engine.resizeOutput(target, frame.width(), frame.height(),
                        d == null ? 0 : d.getRefreshRate());
            } catch (RuntimeException error) {
                android.util.Log.w("MotionFG", "Output resize ignored during surface transition", error);
            }
        }
    }

    /** Update overlay colors without stopping capture or rebuilding the EGL pipeline. */
    void refreshTheme() {
        if (screen == null) return;
        Ui.applyTheme(this);
        if (meter != null) {
            meter.setBackground(Ui.surface(this, Ui.CARD, Ui.BORDER, 12));
            meter.setTextColor(Ui.LIME);
        }
        if (bubble != null) {
            bubble.setTextColor(Ui.ACCENT_INK);
            bubble.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x550d121c),
                    Ui.surface(this, Ui.LIME, Ui.BORDER, 16), null));
        }
        if (panel != null) {
            panel.setBackground(Ui.surface(this, Ui.CARD, Ui.BORDER, 24));
            rebuildPanelContents();
        }
    }

    void syncSettings(RenderSettings current, boolean refreshPanel) {
        if (screen == null || current == null) return;
        boolean modelChanged = !sameSettings(profile, current);
        profile = current;
        updateGenerationControls();
        applyOutputVisibility();
        updateMeter();
        // An external MainActivity change must update visible controls too. Local
        // clicks already committed the same model, so they do not rebuild the panel.
        if (panel != null && (refreshPanel || modelChanged)) rebuildPanelContents();
    }

    private static boolean sameSettings(RenderSettings left, RenderSettings right) {
        return left != null && right != null
                && left.fps == right.fps
                && left.factor == right.factor
                && left.motion == right.motion
                && left.hdr == right.hdr
                && left.counter == right.counter
                && left.profile == right.profile
                && left.canvasWidth == right.canvasWidth
                && left.canvasHeight == right.canvasHeight
                && left.lowLatency == right.lowLatency
                && left.sdrWhite == right.sdrWhite
                && left.adaptive == right.adaptive
                && left.targetFps == right.targetFps
                && left.vsync == right.vsync
                && left.experimentalEngine == right.experimentalEngine
                && left.spatialSr == right.spatialSr;
    }

    void updateCaptureSize(CaptureGeometry geometry) {
        captureGeometry = geometry;
        updateMeter();
    }

    void updateRates(int game, int output) {
        gameFps = game;
        outputFps = output;
        updateMeter();
    }

    void updateSwapMetrics(RenderPipelineProfiler.SwapSnapshot snapshot) {
        swapMetrics = snapshot;
        updateMeter();
    }

    void updateColorStatus(String line) {
        colorStatus = line;
        updateMeter();
    }

    void setCounterEnabled(boolean enabled) {
        if (profile == null || profile.counter == enabled) return;
        profile = new RenderSettings(profile.fps, profile.factor, profile.motion,
                profile.hdr, enabled, profile.profile, profile.canvasWidth,
                profile.canvasHeight, profile.lowLatency, profile.sdrWhite,
                profile.adaptive, profile.targetFps, profile.vsync, profile.experimentalEngine, profile.spatialSr);
        if (screen != null) applyOutputVisibility();
        updateMeter();
        // An external counter change must also reconcile an already-open panel.
        if (panel != null) rebuildPanelContents();
    }

    /**
     * Re-apply the "Show original" hold after the capture service changed engine
     * suspension for a visibility or resize event. Both calls are queued on the same
     * GPU worker, so this runs after the service's own update and is idempotent.
     */
    void reassertComparisonSuspension() {
        if (comparing && engine != null) engine.setSuspended(true);
    }

    private void updateMeter() {
        if (profile == null) return;
        if (meter != null && profile.counter && !comparing && !shadeOpening && !systemUiVisible) {
            setTextIfChanged(meter, RenderSettings.meter(gameFps, outputFps));
        }
        if (quickStatus != null) {
            String state = comparing ? AppText.get(R.string.original_game)
                    : swapMetrics != null && swapMetrics.fallback > 0
                            && swapMetrics.experimental == 0 && swapMetrics.legacy == 0
                    ? AppText.get(swapMetrics.cause == RenderPipelineProfiler.FallbackCause.WARMING_UP
                            ? R.string.stats_warm_up : R.string.stats_fallback)
                    : outputReady ? AppText.get(R.string.status_live)
                    : AppText.get(R.string.waiting_for_first_frame);
            setTextIfChanged(quickStatus, state);
        }
        if (inputRateValue != null) {
            setTextIfChanged(inputRateValue, gameFps > 0 ? Integer.toString(gameFps) : "—");
        }
        if (outputRateValue != null) {
            setTextIfChanged(outputRateValue, !comparing && swapMetrics != null
                    ? Integer.toString(swapMetrics.rate()) : "—");
        }
        if (displayRateValue != null) {
            Display d = display();
            setTextIfChanged(displayRateValue,
                    d == null ? "—" : Integer.toString(Math.round(d.getRefreshRate())));
        }
        if (swapDetails != null) {
            RenderPipelineProfiler.SwapSnapshot s = swapMetrics;
            String detail = AppText.get(R.string.stats_scanout_unavailable);
            if (s != null && !comparing && outputReady) {
                detail = AppText.get(R.string.stats_original) + " " + s.source + " · "
                        + AppText.get(R.string.stats_generated) + " " + (s.experimental + s.legacy) + " · "
                        + AppText.get(R.string.stats_fallback) + " " + s.fallback + "\n" + detail;
                if (s.ageSamples > 0L) {
                    detail += "\n" + AppText.get(R.string.stats_queue_age) + " p50/p95/p99: "
                            + ageLabel(s.p50AgeNs) + " / " + ageLabel(s.p95AgeNs) + " / " + ageLabel(s.p99AgeNs);
                }
                if (s.fallback > 0) detail += "\n" + AppText.get(fallbackText(s.cause));
            }
            setTextIfChanged(swapDetails, detail);
        }
        if (sessionSummary != null) {
            String mode = Ui.profileLabels()[profile.profile == CaptureProfile.PERFORMANCE ? 1 : 0];
            String detail = profile.adaptive
                    ? AppText.get(R.string.adaptive_generation) + " · " + profile.targetFps + " FPS"
                    : factorLabel(profile.factor);
            setTextIfChanged(sessionSummary, mode + "  ·  " + detail
                    + (profile.lowLatency ? "  ·  " + AppText.get(R.string.low_latency) : ""));
        }
        if (quickColor != null) {
            String signal = "";
            if (captureGeometry != null) {
                CaptureGeometry size = captureGeometry;
                signal = size.bufferWidth + " × " + size.bufferHeight;
                if (size.bufferWidth - size.width > 2 || size.bufferHeight - size.height > 2) {
                    signal += AppText.get(R.string.frame) + size.width + " × " + size.height;
                }
            } else if (!outputReady) {
                signal = AppText.get(R.string.waiting_for_first_frame);
            }
            if (!colorStatus.isEmpty()) signal += (signal.isEmpty() ? "" : "  ·  ") + colorStatus;
            setTextIfChanged(quickColor, signal);
        }
    }

    private static String ageLabel(long ns) {
        if (ns < 0L) return "—";
        if (ns == Long.MAX_VALUE) return ">512 ms";
        return "≤" + (ns >= 1_000_000L ? Long.toString(ns / 1_000_000L)
                : ns == 250_000L ? "0.25" : "0.5") + " ms";
    }

    private static int fallbackText(RenderPipelineProfiler.FallbackCause cause) {
        switch (cause) {
            case WARMING_UP: return R.string.stats_warm_up;
            case DEADLINE_OR_BUDGET: return R.string.stats_budget;
            case INVALID_OR_STALE_SOURCE: return R.string.stats_source_stale;
            case QUEUE_UNKNOWN: return R.string.stats_queue;
            case LATE_OR_STALE: return R.string.stats_late;
            default: return R.string.stats_backend;
        }
    }

    private static void setTextIfChanged(TextView view, String value) {
        if (view != null && !value.contentEquals(view.getText())) view.setText(value);
    }

    private static String factorLabel(int factor) {
        int[] values = Ui.FACTOR_VALUES;
        String[] labels = Ui.factorLabels();
        for (int i = 0; i < values.length; i++) {
            if (values[i] == factor) return labels[i];
        }
        return "×" + factor;
    }

    private TextView metricCell(LinearLayout row, Context c, int labelResource) {
        LinearLayout tile = Ui.vertical(c);
        int pad = Ui.dp(c, 9);
        tile.setPadding(pad, pad, pad, pad);
        tile.setBackground(Ui.surface(c, Ui.CONTROL, Ui.BORDER, 14));
        Ui.add(tile, Ui.note(c, AppText.get(labelResource)), 0);
        TextView value = Ui.text(c, "—", 24, Ui.LIME, true);
        value.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        Ui.add(tile, value, 7);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        if (row.getChildCount() > 0) params.leftMargin = Ui.dp(c, 5);
        row.addView(tile, params);
        return value;
    }

    private void placeBubble() {
        Rect b = windows.getCurrentWindowMetrics().getBounds();
        int margin = Ui.dp(this, 12);
        int maxX = Math.max(0, b.width() - bubbleLayout.width);
        int maxY = Math.max(0, b.height() - bubbleLayout.height);
        int left = clamp(Math.max(margin, safe.left + margin), 0, maxX);
        int right = clamp(b.width() - Math.max(margin, safe.right + margin) - bubbleLayout.width,
                left, maxX);
        int top = clamp(edgeTop + margin, 0, maxY);
        int bottom = clamp(b.height() - edgeBottom - margin - bubbleLayout.height, top, maxY);
        bubbleLayout.x = clamp(bubbleX < 0 ? right : bubbleX, left, right);
        bubbleLayout.y = clamp(bubbleY < 0 ? top + Ui.dp(this, 54) : bubbleY, top, bottom);
    }

    private void togglePanel() {
        if (shadeOpening || systemUiVisible) return;
        if (panel != null) closePanel(); else openPanel();
    }

    private void openPanel() {
        if (screen == null || bubble == null || windows == null || panel != null) return;
        try {
            openPanelInternal();
        } catch (RuntimeException error) {
            android.util.Log.e("MotionFG", "Could not build in-game settings panel", error);
            closePanel();
            android.widget.Toast.makeText(this, R.string.setting_could_not_be_applied,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void openPanelInternal() {
        Context c = bubble.getContext();
        panel = new ScrollView(c);
        panel.setClipToOutline(true);
        panel.setBackground(Ui.surface(c, Ui.CARD, Ui.BORDER, 24));
        panel.setElevation(Ui.dp(c, 8));
        panel.setFillViewport(true);
        panel.setVerticalScrollBarEnabled(false);
        panel.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        panel.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                closePanel();
                return true;
            }
            return false;
        });
        populatePanelContents(c);
        panelLayout = layout(0, 0, true, "Motion FG quick settings");
        panelLayout.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        placePanel();
        try {
            windows.addView(panel, panelLayout);
            if (bubble != null) bubble.setSelected(true);
            // Panel diagnostics must stay live even when the floating counter is off.
            if (engine != null) engine.setPanelMetricsEnabled(true);
        } catch (RuntimeException error) {
            android.util.Log.e("MotionFG", "Could not show in-game settings panel", error);
            closePanel();
            android.widget.Toast.makeText(this, R.string.setting_could_not_be_applied,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** Rebuild child controls in place; keep the attached accessibility window and EGL surface alive. */
    /** Rebuild controls in the same attached window; an old post must never scroll a replacement panel. */
    private void rebuildPanelContents() {
        ScrollView target = panel;
        if (target == null) return;
        try {
            Context c = target.getContext();
            int previousScrollY = target.getScrollY();
            target.removeAllViews();
            quickStatus = inputRateValue = outputRateValue = displayRateValue = sessionSummary = quickColor = swapDetails = null;
            multiplierControl = null;
            multiplierWarning = null;
            targetControl = null;
            targetLabel = null;
            populatePanelContents(c);
            placePanel();
            safeUpdateWindow(target, panelLayout, "settings panel");
            target.post(() -> {
                if (panel == target && target.isAttachedToWindow()) {
                    target.scrollTo(0, previousScrollY);
                }
            });
        } catch (RuntimeException error) {
            android.util.Log.e("MotionFG", "Could not refresh in-game settings", error);
            android.widget.Toast.makeText(this, R.string.setting_could_not_be_applied,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }
    private void populatePanelContents(Context c) {
        LinearLayout content = Ui.vertical(c);
        int pad = Ui.dp(c, 14);
        content.setPadding(pad, pad, pad, pad);
        panel.addView(content, new ScrollView.LayoutParams(-1, -2));

        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout identity = Ui.vertical(c);
        Ui.add(identity, Ui.heading(c, "Motion FG"), 0);
        Ui.add(identity, Ui.note(c, AppText.get(R.string.frame_generation)), 3);
        top.addView(identity, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = Ui.button(c, "×", false, this::closePanel);
        close.setContentDescription(AppText.get(R.string.close_settings));
        top.addView(close, new LinearLayout.LayoutParams(Ui.dp(c, 44), -2));
        Ui.add(content, top, 0);

        LinearLayout readout = Ui.hero(c);
        readout.setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12));
        LinearLayout stateRow = new LinearLayout(c);
        stateRow.setGravity(Gravity.CENTER_VERTICAL);
        quickStatus = Ui.text(c, "", 11, Ui.LIME, true);
        quickStatus.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6));
        quickStatus.setBackground(Ui.surface(c, Ui.CONTROL, Ui.BORDER, 30));
        stateRow.addView(quickStatus, new LinearLayout.LayoutParams(-2, -2));
        sessionSummary = Ui.note(c, "");
        sessionSummary.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(0, -2, 1f);
        summaryParams.leftMargin = Ui.dp(c, 8);
        stateRow.addView(sessionSummary, summaryParams);
        Ui.add(readout, stateRow, 0);

        LinearLayout metrics = new LinearLayout(c);
        metrics.setGravity(Gravity.CENTER_VERTICAL);
        inputRateValue = metricCell(metrics, c, R.string.game_panel_input);
        outputRateValue = metricCell(metrics, c, R.string.game_panel_output);
        displayRateValue = metricCell(metrics, c, R.string.game_panel_display);
        Ui.add(readout, metrics, 11);
        swapDetails = Ui.note(c, "");
        Ui.add(readout, swapDetails, 9);
        quickColor = Ui.note(c, "");
        Ui.add(readout, quickColor, 9);
        Ui.add(content, readout, 10);
        updateMeter();

        LinearLayout generation = Ui.card(c);
        int cardPad = Ui.dp(c, 13);
        generation.setPadding(cardPad, cardPad, cardPad, cardPad);
        Ui.add(generation, Ui.text(c, AppText.get(R.string.frame_generation), 14, Ui.INK, true), 0);
        Ui.add(generation, Ui.switchRow(c, AppText.get(R.string.show_original),
                AppText.get(R.string.compare_with_the_unprocessed_game),
                Ui.switcher(c, AppText.get(R.string.show_original), comparing, original -> {
                    comparing = original;
                    applyVisibility();
                })), 5);
        Ui.divider(generation, 5);
        Switch adaptiveControl = Ui.switcher(c, AppText.get(R.string.adaptive_generation),
                profile.adaptive, this::selectAdaptive);
        Ui.add(generation, Ui.switchRow(c, AppText.get(R.string.adaptive_generation),
                AppText.get(R.string.adaptive_generation_hint), adaptiveControl), 7);
        multiplierControl = Ui.pills(c, Ui.factorLabels(), Ui.FACTOR_VALUES,
                profile.factor, this::selectFactor);
        Ui.add(generation, multiplierControl, 5);
        multiplierWarning = Ui.note(c, AppText.get(R.string.high_multiplier_load_warning));
        Ui.add(generation, multiplierWarning, 3);
        targetLabel = Ui.text(c, AppText.get(R.string.output_fps_target), 12, Ui.SOFT, true);
        Ui.add(generation, targetLabel, 8);
        targetControl = Ui.pillGrid(c, Ui.outputRateLabels(), Ui.OUTPUT_RATES,
                profile.targetFps, this::selectTargetFps, 4);
        Ui.add(generation, targetControl, 3);
        Ui.add(generation, Ui.switchRow(c, AppText.get(R.string.low_latency),
                AppText.get(R.string.game_panel_low_latency_hint),
                Ui.switcher(c, AppText.get(R.string.low_latency), profile.lowLatency,
                        enabled -> apply(profile.profile, profile.fps, profile.factor,
                                enabled, profile.sdrWhite))), 7);
        updateGenerationControls();
        Ui.add(content, generation, 10);

        LinearLayout quality = Ui.card(c);
        quality.setPadding(cardPad, cardPad, cardPad, cardPad);
        Ui.add(quality, Ui.text(c, AppText.get(R.string.quality), 14, Ui.INK, true), 0);
        Ui.add(quality, Ui.profiles(c, profile.profile, value -> apply(CaptureProfile.at(value),
                profile.fps, profile.factor, profile.lowLatency, profile.sdrWhite)), 7);
        Ui.add(quality, Ui.note(c, AppText.get(R.string.profile_live_hint)), 5);
        Ui.add(content, quality, 10);

        TextView advancedToggle = Ui.button(c,
                AppText.get(panelAdvancedExpanded
                        ? R.string.hide_advanced_controls : R.string.show_advanced_controls),
                false, () -> {
                    panelAdvancedExpanded = !panelAdvancedExpanded;
                    rebuildPanelContents();
                });
        Ui.add(content, advancedToggle, 10);

        if (panelAdvancedExpanded) {
            LinearLayout advanced = Ui.card(c);
            advanced.setPadding(cardPad, cardPad, cardPad, cardPad);
            Ui.add(advanced, Ui.text(c, AppText.get(R.string.performance_settings), 14, Ui.INK, true), 0);
            Ui.add(advanced, Ui.text(c, AppText.get(R.string.capture_fps_limit), 12, Ui.SOFT, true), 7);
            Ui.add(advanced, Ui.pills(c,
                    new String[] { AppText.get(R.string.auto), "24", "30", "45", "60", "90", "120" },
                    Ui.INPUT_RATES, profile.fps, value -> apply(profile.profile, value,
                            profile.factor, profile.lowLatency, profile.sdrWhite)), 5);
            Ui.divider(advanced, 8);
            Ui.add(advanced, Ui.switchRow(c, AppText.get(R.string.fps_counter),
                    AppText.get(R.string.game_output_frames),
                    Ui.switcher(c, AppText.get(R.string.fps_counter), profile.counter, this::selectCounter)), 7);
            Ui.add(advanced, Ui.switchRow(c, AppText.get(R.string.force_vsync),
                    AppText.get(R.string.force_vsync_hint),
                    Ui.switcher(c, AppText.get(R.string.force_vsync), profile.vsync, this::selectVsync)), 7);
            Ui.divider(advanced, 8);
            Ui.add(advanced, Ui.note(c,
                    AppText.get(R.string.quality_resolution_changes_apply_next_session)), 7);
            if (profile.hdr == RenderSettings.HDR10) {
                Ui.divider(advanced, 8);
                Ui.add(advanced, Ui.text(c, AppText.get(R.string.sdr_white_in_hdr), 12, Ui.SOFT, true), 7);
                Ui.add(advanced, Ui.pills(c, Ui.sdrWhiteLabels(), Ui.SDR_WHITE_VALUES,
                        profile.sdrWhite, white -> apply(profile.profile, profile.fps,
                                profile.factor, profile.lowLatency, white)), 5);
            }
            if (profile.canvasWidth > 0) {
                Ui.add(advanced, Ui.note(c, AppText.get(R.string.custom_canvas)
                        + profile.canvasWidth + " × " + profile.canvasHeight), 8);
            }
            Ui.add(content, advanced, 8);
        }

        if (stopConfirmationVisible) {
            LinearLayout stopCard = Ui.card(c);
            stopCard.setPadding(cardPad, cardPad, cardPad, cardPad);
            Ui.add(stopCard, Ui.text(c, AppText.get(R.string.game_panel_stop_confirm_title),
                    14, 0xffff8c95, true), 0);
            Ui.add(stopCard, Ui.note(c, AppText.get(R.string.game_panel_stop_confirm_message)), 7);
            LinearLayout actions = new LinearLayout(c);
            TextView cancel = Ui.button(c, AppText.get(R.string.game_panel_keep_running), false, () -> {
                stopConfirmationVisible = false;
                rebuildPanelContents();
            });
            actions.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView stop = Ui.button(c, AppText.get(R.string.game_panel_stop_now), false,
                    this::stopCaptureNow);
            stop.setTextColor(0xffff8c95);
            stop.setBackground(Ui.surface(c, 0x332c1017, 0x887f3d48, 12));
            LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(0, -2, 1f);
            stopParams.leftMargin = Ui.dp(c, 6);
            actions.addView(stop, stopParams);
            Ui.add(stopCard, actions, 8);
            Ui.add(content, stopCard, 10);
        } else {
            TextView stop = Ui.button(c, AppText.get(R.string.game_panel_stop_action), false, () -> {
                stopConfirmationVisible = true;
                rebuildPanelContents();
            });
            stop.setTextColor(0xffff8c95);
            stop.setBackground(Ui.surface(c, 0x332c1017, 0x887f3d48, 12));
            Ui.add(content, stop, 10);
        }
    }

    private void stopCaptureNow() {
        stopConfirmationVisible = false;
        closePanel();
        if (!stopService(new Intent(this, CaptureService.class))) {
            android.util.Log.w("MotionFG", "Capture service was already stopping");
        }
    }

    private void selectFactor(int multiplier) {
        apply(profile.profile, profile.fps, multiplier, profile.lowLatency, profile.sdrWhite);
    }

    private void selectAdaptive(boolean enabled) {
        applyProfile(profile.profile, profile.fps, profile.factor, profile.lowLatency,
                profile.sdrWhite, enabled, profile.targetFps);
        updateGenerationControls();
    }

    private void selectVsync(boolean enabled) {
        RenderSettings previous = profile;
        RenderSettings requested = new RenderSettings(profile.fps, profile.factor, profile.motion,
                profile.hdr, profile.counter, profile.profile, profile.canvasWidth, profile.canvasHeight,
                profile.lowLatency, profile.sdrWhite, profile.adaptive, profile.targetFps,
                enabled, profile.experimentalEngine, profile.spatialSr);
        commitSettings(previous, requested);
    }

    private void selectCounter(boolean enabled) {
        RenderSettings previous = profile;
        RenderSettings requested = new RenderSettings(profile.fps, profile.factor, profile.motion,
                profile.hdr, enabled, profile.profile, profile.canvasWidth, profile.canvasHeight,
                profile.lowLatency, profile.sdrWhite, profile.adaptive, profile.targetFps,
                profile.vsync, profile.experimentalEngine, profile.spatialSr);
        commitSettings(previous, requested);
        applyOutputVisibility();
    }

    private void updateGenerationControls() {
        if (multiplierControl != null) {
            multiplierControl.setVisibility(profile.adaptive ? View.GONE : View.VISIBLE);
        }
        if (multiplierWarning != null) {
            multiplierWarning.setVisibility(profile.adaptive ? View.GONE : View.VISIBLE);
        }
        if (targetControl != null) {
            targetControl.setVisibility(profile.adaptive ? View.VISIBLE : View.GONE);
        }
        // The target grid is hidden in fixed-multiplier mode; its heading must not
        // remain as an orphaned label above the next control.
        if (targetLabel != null) {
            targetLabel.setVisibility(profile.adaptive ? View.VISIBLE : View.GONE);
        }
    }

    private void selectTargetFps(int target) {
        applyProfile(profile.profile, profile.fps, profile.factor, profile.lowLatency,
                profile.sdrWhite, profile.adaptive, target);
    }

    private void apply(CaptureProfile preset, int fps, int factor, boolean lowLatency, int white) {
        applyProfile(preset, fps, factor, lowLatency, white, profile.adaptive, profile.targetFps);
    }

    private void applyProfile(CaptureProfile preset, int fps, int factor, boolean lowLatency,
            int white, boolean adaptive, int target) {
        RenderSettings previous = profile;
        RenderSettings requested = new RenderSettings(fps, factor, profile.motion, profile.hdr, profile.counter, preset, profile.canvasWidth,
                profile.canvasHeight, lowLatency, white, adaptive, target, profile.vsync,
                profile.experimentalEngine, profile.spatialSr);
        commitSettings(previous, requested);
    }

    private void commitSettings(RenderSettings previous, RenderSettings requested) {
        try {
            change.apply(requested);
            profile = requested;
            updateGenerationControls();
            updateMeter();
        } catch (RuntimeException error) {
            profile = previous;
            android.util.Log.e("MotionFG", "Could not apply in-game settings", error);
            if (panel != null) rebuildPanelContents();
            android.widget.Toast.makeText(this, R.string.setting_could_not_be_applied,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void placePanel() {
        Rect b = windows.getCurrentWindowMetrics().getBounds();
        int blank = Ui.dp(this, 10);
        int displayWidth = Math.max(1, b.width()), displayHeight = Math.max(1, b.height());
        int left = clamp(safe.left + blank, 0, displayWidth - 1);
        int right = clamp(displayWidth - safe.right - blank, left + 1, displayWidth);
        int top = clamp(edgeTop + blank, 0, displayHeight - 1);
        int bottom = clamp(displayHeight - edgeBottom - blank, top + 1, displayHeight);
        panelLayout.width = Math.min(Ui.dp(this, 356), Math.max(1, right - left));
        int maxHeight = Math.min(Ui.dp(this, 562), Math.max(1, bottom - top));
        panel.measure(View.MeasureSpec.makeMeasureSpec(panelLayout.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
        panelLayout.height = Math.min(maxHeight, panel.getMeasuredHeight());
        panelLayout.x = clamp(bubbleLayout.x < b.width() / 2 ? left : right - panelLayout.width,
                left, right - panelLayout.width);
        panelLayout.y = clamp(bubbleLayout.y, top, Math.max(top, bottom - panelLayout.height));
        if (panel.isAttachedToWindow()) {
            try { windows.updateViewLayout(panel, panelLayout); }
            catch (RuntimeException error) { android.util.Log.w("MotionFG", "Panel layout update rejected", error); }
        }
    }

    private static int clamp(int value, int low, int high) {
        int safeLow = Math.min(low, high);
        int safeHigh = Math.max(low, high);
        return Math.max(safeLow, Math.min(safeHigh, value));
    }

    private void closePanel() {
        if (panel != null) {
            if (panel.isAttachedToWindow()) {
                try { windows.removeViewImmediate(panel); }
                catch (RuntimeException error) { android.util.Log.w("MotionFG", "Panel detach raced with system window", error); }
            }
            panel = null;
            panelLayout = null;
            quickStatus = inputRateValue = outputRateValue = displayRateValue = sessionSummary = quickColor = swapDetails = null;
            multiplierControl = null;
            multiplierWarning = null;
            targetControl = null;
            targetLabel = null;
            stopConfirmationVisible = false;
            if (bubble != null) bubble.setSelected(false);
            if (engine != null) engine.setPanelMetricsEnabled(false);
        }
    }

    private void openShade() {
        closePanel();
        shadeOpening = true;
        applyVisibility();
        if (!performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)) {
            shadeOpening = false;
            applyVisibility();
            return;
        }
        main.postDelayed(() -> {
            shadeOpening = false;
            applyVisibility();
        }, 900);
    }

    private void applyVisibility() {
        if (screen == null) return;
        // Yield the generated layer and controls to transient Android System UI.
        // Keep MediaProjection and the GPU worker running: only compositor visibility
        // changes, so opening volume/shade never restarts the capture stream.
        applyOutputVisibility();
        // Keep the in-game controls available. Android System UI is already
        // composited above accessibility overlays; only our own shade animation
        // temporarily hides the bubble to avoid fighting the notification gesture.
        if (bubble != null && bubble.getVisibility()
                != (shadeOpening || systemUiVisible ? View.GONE : View.VISIBLE)) {
            bubble.setVisibility(shadeOpening || systemUiVisible ? View.GONE : View.VISIBLE);
        }
        if (shadeOpening || systemUiVisible) closePanel();
        if (engine != null) engine.setSuspended(comparing);
        updateMeter();
    }

    void setOutputReady(boolean ready) {
        if (screen == null || outputReady == ready) return;
        outputReady = ready;
        applyOutputVisibility();
        updateMeter();
    }

    private void showCaptureExclusionWarning() {
        if (Build.VERSION.SDK_INT >= 34 || outputExclusionWarningShown) return;
        outputExclusionWarningShown = true;
        android.util.Log.e("MotionFG", "Android 13 output layer cannot be excluded from screen mirroring");
        Toast.makeText(this, R.string.capture_output_exclusion_unavailable,
                Toast.LENGTH_LONG).show();
    }

    private void applyOutputVisibility() {
        // Keep the SurfaceView alive while capture is active. outputReady must never
        // control its visibility: that would destroy the EGL surface and prevent the
        // next swap. Use a 1x1 layout while waiting/stalled, exposing the game without
        // tearing down the surface; expand only after a successful swap.
        boolean show = !comparing && !systemUiVisible;
        FrameLayout.LayoutParams surfaceParams = (FrameLayout.LayoutParams) surface.getLayoutParams();
        boolean captureSafe = Build.VERSION.SDK_INT >= 34 || outputExcludedFromCapture;
        int dimension = outputReady && captureSafe
                ? FrameLayout.LayoutParams.MATCH_PARENT : 1;
        if (surfaceParams.width != dimension || surfaceParams.height != dimension) {
            surfaceParams.width = dimension;
            surfaceParams.height = dimension;
            surface.setLayoutParams(surfaceParams);
        }
        // Do not resize the host when a system panel, notification or comparison
        // temporarily hides generated output. Resizing invokes surfaceChanged(),
        // which resizes the EGL child and can stall/recreate the render target.
        // SurfaceView alpha changes compositor visibility without detaching EGL.
        if (surface.getVisibility() != View.VISIBLE) surface.setVisibility(View.VISIBLE);
        if (surface.getAlpha() != (show ? 1f : 0f)) surface.setAlpha(show ? 1f : 0f);
        // Android 13 renders EGL into an app-owned child SurfaceControl, so the
        // parent SurfaceView alpha alone is not sufficient on that API level.
        if (excludedOutput != null) excludedOutput.setVisible(show);
        int meterVisibility = show && !shadeOpening && profile.counter
                ? View.VISIBLE : View.GONE;
        if (meter != null && meter.getVisibility() != meterVisibility) {
            meter.setVisibility(meterVisibility);
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || screen == null) return;
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            boolean transientSystemUi = isSystemUiPackage(event.getPackageName())
                    && isTransientSystemUiClass(event.getClassName());
            // Window-state events bracket the system panel lifetime. The debounced
            // window snapshot below verifies this hint and catches OEM volume dialogs
            // whose accessibility class names are not stable across firmware builds.
            systemUiEventHint = transientSystemUi;
            if (transientSystemUi && !systemUiVisible) {
                systemUiVisible = true;
                applyVisibility();
            }
        }
        main.removeCallbacks(inspectSystemUi);
        main.postDelayed(inspectSystemUi, 90L);
    }

    private static boolean isSystemUiPackage(CharSequence packageName) {
        if (packageName == null) return false;
        String value = packageName.toString().toLowerCase(java.util.Locale.ROOT);
        return value.contains("systemui") || value.equals("com.android.system");
    }

    private static boolean isTransientSystemUiClass(CharSequence className) {
        if (className == null) return false;
        String value = className.toString().toLowerCase(java.util.Locale.ROOT);
        return value.contains("volume") || value.contains("notification")
                || value.contains("shade") || value.contains("quicksettings")
                || value.contains("qscontainer") || value.contains("globalactions")
                || value.contains("powerdialog") || value.contains("keyguard");
    }

    private void refreshSystemUiVisibility() {
        if (screen == null) return;
        // The event hint is an immediate handoff only; the debounced window snapshot
        // is authoritative and also clears the hint when a panel is dismissed.
        boolean visible = hasBlockingSystemUiWindow();
        systemUiEventHint = false;
        if (visible == systemUiVisible) return;
        systemUiVisible = visible;
        if (visible) closePanel();
        applyVisibility();
        android.util.Log.d("MotionFG", "Transient Android System UI "
                + (visible ? "visible; yielding EGL output" : "closed; restoring EGL output"));
    }

    private boolean hasBlockingSystemUiWindow() {
        List<AccessibilityWindowInfo> list = null;
        try {
            list = getWindows();
            if (list == null) return false;
            Rect displayBounds = windows == null ? new Rect()
                    : windows.getCurrentWindowMetrics().getBounds();
            for (AccessibilityWindowInfo item : list) {
                if (item == null || item.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                AccessibilityNodeInfo root = null;
                try {
                    root = item.getRoot();
                    CharSequence packageName = root == null ? null : root.getPackageName();
                    if (!isSystemUiPackage(packageName)) continue;

                    // Status/navigation bars are persistent system windows and may
                    // remain focused on some OEM builds. Never classify focus/active
                    // state alone as an open panel: require a transient panel class
                    // or a substantial on-screen window area.
                    CharSequence className = root == null ? null : root.getClassName();
                    if (isTransientSystemUiClass(className)) return true;

                    Rect bounds = new Rect();
                    item.getBoundsInScreen(bounds);
                    int displayHeight = Math.max(1, displayBounds.height());
                    int displayWidth = Math.max(1, displayBounds.width());
                    if (bounds.height() >= displayHeight * 0.30f
                            || (bounds.width() >= displayWidth * 0.55f
                                && bounds.height() >= displayHeight * 0.18f)) {
                        return true;
                    }
                } finally {
                    if (root != null) root.recycle();
                }
            }
            return false;
        } catch (RuntimeException error) {
            android.util.Log.w("MotionFG", "Could not inspect transient System UI windows", error);
            return false;
        } finally {
            if (list != null) {
                for (AccessibilityWindowInfo item : list) {
                    if (item == null) continue;
                    try { item.recycle(); }
                    catch (RuntimeException error) {
                        android.util.Log.w("MotionFG", "System UI window metadata release skipped", error);
                    }
                }
            }
        }
    }

    /**
     * Returns the package belonging to the highest application window.
     * Accessibility overlays, including Motion FG's presentation layer, are excluded.
     */
    String topApplicationPackage() {
        List<AccessibilityWindowInfo> list = null;
        try {
            list = getWindows();
            if (list == null) return null;
            int topLayer = Integer.MIN_VALUE;
            String topPackage = null;
            for (AccessibilityWindowInfo item : list) {
                if (item == null || item.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                int layer = item.getLayer();
                if (layer < topLayer) continue;
                AccessibilityNodeInfo root = null;
                try {
                    root = item.getRoot();
                    if (root == null) continue;
                    CharSequence packageName = root.getPackageName();
                    if (packageName != null && packageName.length() > 0) {
                        topLayer = layer;
                        topPackage = packageName.toString();
                    }
                } finally {
                    if (root != null) root.recycle();
                }
            }
            return topPackage;
        } catch (RuntimeException error) {
            android.util.Log.w("MotionFG", "Could not resolve foreground application window", error);
            return null;
        } finally {
            if (list != null) {
                for (AccessibilityWindowInfo item : list) {
                    if (item == null) continue;
                    try { item.recycle(); }
                    catch (RuntimeException error) {
                        android.util.Log.w("MotionFG", "Foreground window metadata release skipped", error);
                    }
                }
            }
        }
    }

    void hide() {
        // Safe to call from onUnbind(), onDestroy(), and CaptureService.onDestroy().
        // Keep cleanup idempotent because these callbacks can arrive back-to-back.
        if (screen == null && bubble == null && meter == null && panel == null) return;
        closePanel();
        main.removeCallbacksAndMessages(null);
        systemUiVisible = systemUiEventHint = false;
        if (displays != null) {
            try { displays.unregisterDisplayListener(displayChanges); }
            catch (RuntimeException error) { android.util.Log.w("MotionFG", "Display listener already detached", error); }
        }
        if (windows != null && bubble != null && bubble.isAttachedToWindow()) {
            try { windows.removeViewImmediate(bubble); }
            catch (RuntimeException error) { android.util.Log.w("MotionFG", "Bubble detach failed", error); }
        }
        if (excludedOutput != null) {
            excludedOutput.close();
            excludedOutput = null;
        }
        outputSurface = null;
        if (windows != null && meter != null && meter.isAttachedToWindow()) {
            try { windows.removeViewImmediate(meter); }
            catch (RuntimeException error) { android.util.Log.w("MotionFG", "FPS counter detach failed", error); }
        }
        if (windows != null && screen != null && screen.isAttachedToWindow()) {
            try { windows.removeViewImmediate(screen); }
            catch (RuntimeException error) { android.util.Log.w("MotionFG", "Surface window detach failed", error); }
        }
        screen = null;
        bubble = meter = null;
        surface = null;
        panel = null;
        screenLayout = meterLayout = bubbleLayout = panelLayout = null;
        windows = null;
        displays = null;
        multiplierControl = null;
        multiplierWarning = null;
        targetControl = null;
        targetLabel = null;
        quickStatus = inputRateValue = outputRateValue = displayRateValue = sessionSummary = quickColor = swapDetails = null;
        stopConfirmationVisible = false;
        if (engine != null) engine.setPanelMetricsEnabled(false);
        engine = null;
        change = null;
        profile = null;
        comparing = shadeOpening = outputReady = false;
        gameFps = outputFps = 0;
        swapMetrics = null;
        edgeTop = edgeBottom = 0;
        captureGeometry = null;
        safe = Insets.NONE;
        colorStatus = "";
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        applyInsets();
        publishOutput();
        main.post(() -> {
            if (screen == null || windows == null) return;
            if (bubble != null && bubbleLayout != null) {
                placeBubble();
                safeUpdateWindow(bubble, bubbleLayout, "controls bubble");
            }
            placeMeter();
            if (panel != null && panelLayout != null) {
                placePanel();
                safeUpdateWindow(panel, panelLayout, "settings panel");
            }
        });
    }

    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(Intent intent) {
        disconnected();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        disconnected();
        super.onDestroy();
    }

    private void disconnected() {
        boolean wasActive = clearActiveReference();
        hide();
        if (wasActive) stopService(new Intent(this, CaptureService.class));
    }

    private final class DragMeter implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(MotionOverlay.this).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean moving;

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getRawX();
                    downY = event.getRawY();
                    startX = meterLayout.x;
                    startY = meterLayout.y;
                    moving = false;
                    view.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX() - downX);
                    int dy = Math.round(event.getRawY() - downY);
                    if (!moving && Math.max(Math.abs(dx), Math.abs(dy)) > slop) moving = true;
                    if (moving) {
                        meterX = startX + dx;
                        meterY = startY + dy;
                        placeMeter();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    view.setPressed(false);
                    if (moving) getSharedPreferences("overlay_ui", MODE_PRIVATE).edit()
                            .putInt("meter_x", meterX).putInt("meter_y", meterY).apply();
                    else view.performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    view.setPressed(false);
                    return true;
                default:
                    return false;
            }
        }
    }

    private void persistBubblePosition() {
        try {
            getSharedPreferences("overlay_ui", MODE_PRIVATE).edit()
                    .putInt("bubble_x", bubbleX)
                    .putInt("bubble_y", bubbleY)
                    .apply();
        } catch (RuntimeException error) {
            android.util.Log.w("MotionFG", "Could not persist controls position", error);
        }
    }

    private final class DragButton implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(MotionOverlay.this).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean moving;

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getRawX();
                    downY = event.getRawY();
                    startX = bubbleLayout.x;
                    startY = bubbleLayout.y;
                    moving = false;
                    view.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX() - downX);
                    int dy = Math.round(event.getRawY() - downY);
                    if (!moving && Math.max(Math.abs(dx), Math.abs(dy)) > slop) {
                        moving = true;
                        closePanel();
                    }
                    if (moving) {
                        bubbleX = startX + dx;
                        bubbleY = startY + dy;
                        placeBubble();
                        try { windows.updateViewLayout(view, bubbleLayout); }
                        catch (RuntimeException error) { android.util.Log.w("MotionFG", "Bubble drag update rejected", error); }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    view.setPressed(false);
                    if (!moving) view.performClick();
                    else persistBubblePosition();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    view.setPressed(false);
                    if (moving) persistBubblePosition();
                    return true;
                default:
                    return false;
            }
        }
    }
}
