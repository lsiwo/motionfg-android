package dev.lsiwo.motionfg;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.PerformanceHintManager;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public final class CaptureService extends Service {
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLocale.wrap(base));
    }


    static final String CONSENT = "projection_consent";
    static final String CAPTURE_SCOPE = CaptureScope.PREFERENCE;
    static final String FPS = "base_fps";
    static final String COUNTER = "fps_counter";
    private static final String STOP = "dev.lsiwo.motionfg.STOP";
    static final String COUNTER_CHANGED = "dev.lsiwo.motionfg.COUNTER_CHANGED";
    static final String SETTINGS_CHANGED = "dev.lsiwo.motionfg.SETTINGS_CHANGED";
    private static final String CHANNEL = "motion_fg_session";
    private static final int NOTIFICATION = 41;

    static boolean running;
    static volatile int latestGameFps, latestOutputFps;
    static volatile long latestRatesAt;

    private static final String TAG = "MotionFG";

    // Service lifecycle and MediaProjection callbacks are serialized on the main looper.
    // This state object is deliberately main-thread-owned; GPU work remains in MotionEngine.
    private final CaptureSessionState session = new CaptureSessionState();
    private final Handler main = new Handler(Looper.getMainLooper());
    // Serializes the opt-in root hint with restoration so stop cannot race a pending apply.
    private boolean rootPriorityScheduled;
    private final ExecutorService rootScheduler = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "MotionFG Root Scheduler");
        thread.setDaemon(true);
        return thread;
    });
    private PowerManager thermalPowerManager;
    private PowerManager.OnThermalStatusChangedListener thermalStatusListener;
    private boolean thermalListenerRegistered;
    private MotionEngine engine;
    private MediaProjection projection;
    private VirtualDisplay capture;
    private Surface captureSurface;
    private boolean visible, reqHdr, closing, overlayShown, deferredSettingsWarning;
    private boolean fullDisplayCapture = true;
    private String capturedAppPackage;
    private RenderSettings settings;
    private ColorSignal capturedColor;
    private int outputColorMode = -1;
    private String colorStatus = "";
    private int sizeRequest;
    private int density;
    private int contentWidth, contentHeight, captureWidth, captureHeight;
    private CaptureGeometry captureGeometry;
    private final Runnable watchOutput = this::watchOverlayOutput;

    private final MediaProjection.Callback projectionEvents = new MediaProjection.Callback() {
        @Override public void onStop() {
            requestStop(null);
        }

        @Override public void onCapturedContentResize(int width, int height) {
            if (!closing && session.isActive() && width > 0 && height > 0) {
                configureCapture(width, height);
            }
        }

        @Override public void onCapturedContentVisibilityChanged(boolean shown) {
            if (closing || !session.isActive()) return;
            if (fullDisplayCapture) {
                visible = true;
                if (engine != null) engine.setSuspended(false);
                if (capture != null && session.current() != CaptureSessionState.State.RESIZING) {
                    transitionTo(CaptureSessionState.State.CAPTURING,
                            "whole-display capture ignores app visibility");
                }
                updateOverlay();
                return;
            }
            MotionOverlay overlay = MotionOverlay.getActive();
            String foregroundPackage = overlay == null ? null : overlay.topApplicationPackage();
            if (shown) {
                if (foregroundPackage != null && !foregroundPackage.isEmpty()
                        && !getPackageName().equals(foregroundPackage)) {
                    capturedAppPackage = foregroundPackage;
                }
                visible = true;
                if (engine != null) engine.setSuspended(false);
                if (capture != null && session.current() != CaptureSessionState.State.RESIZING) {
                    transitionTo(CaptureSessionState.State.CAPTURING, "captured app visible");
                }
                Log.i(TAG, "Captured app visible; selected=" + capturedAppPackage
                        + ", foreground=" + foregroundPackage);
                updateOverlay();
                return;
            }
            // Keep the capture SurfaceTexture and EGL output attached when our own
            // fullscreen accessibility overlay is the only reason the app is hidden.
            if (isSelectedAppStillForeground(capturedAppPackage, foregroundPackage)) {
                Log.i(TAG, "Ignoring hidden callback: selected app remains foreground ("
                        + capturedAppPackage + "); keeping capture and EGL surfaces attached");
                visible = true;
                if (engine != null) engine.setSuspended(false);
                if (capture != null && session.current() != CaptureSessionState.State.RESIZING) {
                    transitionTo(CaptureSessionState.State.CAPTURING,
                            "selected app remains foreground under Motion FG accessibility overlay");
                }
                updateOverlay();
                return;
            }
            Log.i(TAG, "Captured app is no longer foreground; selected=" + capturedAppPackage
                    + ", foreground=" + foregroundPackage);
            visible = false;
            if (engine != null) engine.setSuspended(true);
            if (capture != null && session.current() != CaptureSessionState.State.RESIZING) {
                transitionTo(CaptureSessionState.State.SUSPENDED, "captured content hidden");
            }
            updateOverlay();
        }
    };

    @Override
    public int onStartCommand(Intent request, int flags, int startId) {
        if (request == null || STOP.equals(request.getAction())) {
            requestStop(null);
            return START_NOT_STICKY;
        }
        if (closing || session.isStopping()) return START_NOT_STICKY;
        if (COUNTER_CHANGED.equals(request.getAction())) {
            updateCounter(request.getBooleanExtra(COUNTER, settings != null && settings.counter));
            return START_NOT_STICKY;
        }
        if (SETTINGS_CHANGED.equals(request.getAction())) {
            if (engine != null && !closing) {
                updateLiveSettings(RenderSettings.read(getSharedPreferences("settings", MODE_PRIVATE)), true);
            }
            return START_NOT_STICKY;
        }
        if (session.current() != CaptureSessionState.State.IDLE || engine != null) {
            return START_NOT_STICKY;
        }
        try {
            latestGameFps = latestOutputFps = 0;
            latestRatesAt = 0L;
            getSharedPreferences("root_session", MODE_PRIVATE).edit().clear().commit();
            launchNotification();
            if (!transitionTo(CaptureSessionState.State.CONSENT, "MediaProjection consent token received")) {
                requestStop(null);
                return START_NOT_STICKY;
            }
            Intent permission = Build.VERSION.SDK_INT >= 33
                    ? Api33.intentExtra(request, CONSENT)
                    : request.getParcelableExtra(CONSENT);
            if (permission == null || MotionOverlay.getActive() == null) {
                stopWithMessage(AppText.get(R.string.enable_the_overlay_service_and_select_the_game_again));
                return START_NOT_STICKY;
            }
            fullDisplayCapture = CaptureScope.isFullDisplay(Build.VERSION.SDK_INT,
                    request.getIntExtra(CAPTURE_SCOPE, CaptureScope.defaultFor(Build.VERSION.SDK_INT)));
            Log.i(TAG, "Capture source: " + (fullDisplayCapture ? "full display" : "Android user choice"));
            MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
            projection = manager.getMediaProjection(Activity.RESULT_OK, permission);
            if (projection == null) throw new IllegalStateException(AppText.get(R.string.android_denied_screen_capture));
            projection.registerCallback(projectionEvents, main);

            settings = RenderSettings.fromIntent(request);
            reqHdr = settings.hdr == RenderSettings.HDR10;
            Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            density = getResources().getConfiguration().densityDpi;
            engine = new MotionEngine(getAssets(), settings, false, ColorSignal.displayHdr10(display),
                    new MotionEngine.Listener() {
                @Override public void failed(String reason) {
                    main.post(() -> stopWithMessage(reason));
                }
                @Override public void rates(int game, int output) {
                    latestGameFps = game;
                    latestOutputFps = output;
                    latestRatesAt = System.currentTimeMillis();
                    main.post(() -> {
                        MotionOverlay overlay = MotionOverlay.getActive();
                        if (!closing && overlay != null) overlay.updateRates(game, output);
                    });
                }
                @Override public void outputChanged() {
                    main.post(CaptureService.this::updateOverlayOutput);
                }
                @Override public void colorMode(int mode) {
                    main.post(() -> {
                        if (closing) return;
                        outputColorMode = mode;
                        updateColorStatus();
                    });
                }

                @Override public void inputColor(ColorSignal signal) {
                    main.post(() -> {
                        if (closing) return;
                        capturedColor = signal;
                        updateColorStatus();
                    });
                }
                @Override public void degraded(String message) {
                    main.post(() -> {
                        if (!closing) Toast.makeText(CaptureService.this, message, Toast.LENGTH_LONG).show();
                    });
                }
            }, getSystemService(PerformanceHintManager.class),
                    getSystemService(android.app.ActivityManager.class) != null
                            ? getSystemService(android.app.ActivityManager.class).getMemoryClass() : 128,
                    getSystemService(android.app.ActivityManager.class) != null
                            && getSystemService(android.app.ActivityManager.class).isLowRamDevice());
            scheduleRootRenderPriority();
            registerThermalStatusListener();
            android.graphics.Rect bounds = getSystemService(android.view.WindowManager.class)
                    .getMaximumWindowMetrics().getBounds();
            // MediaProjection does not guarantee an initial visibility callback on every
            // Android/OEM build. Assume the selected app is visible until told otherwise.
            visible = true;
            if (!transitionTo(CaptureSessionState.State.RESIZING, "initial capture allocation")) {
                throw new IllegalStateException("Illegal capture-session transition before initial resize");
            }
            configureCapture(bounds.width(), bounds.height());
            running = true;
            setStatus("");
            updateOverlay();
        } catch (RuntimeException error) {
            Log.e("MotionFG", "Cannot start capture", error);
            stopWithMessage(AppText.get(R.string.could_not_start_capture_select_the_app_again));
        }
        return START_NOT_STICKY;
    }

    /** Android reports a coarse device-wide thermal state; no polling or vendor-specific sensors are used. */
    private void registerThermalStatusListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || engine == null) return;
        PowerManager manager = getSystemService(PowerManager.class);
        if (manager == null) return;
        PowerManager.OnThermalStatusChangedListener listener = status -> {
            MotionEngine active = engine;
            if (!closing && active != null) active.setThermalStatus(status);
        };
        try {
            manager.addThermalStatusListener(listener);
            thermalPowerManager = manager;
            thermalStatusListener = listener;
            thermalListenerRegistered = true;
            // Read after registration so a transition racing startup is not missed.
            int current = manager.getCurrentThermalStatus();
            MotionEngine active = engine;
            if (!closing && active != null) active.setThermalStatus(current);
            Log.i(TAG, "Android thermal status listener registered; current status=" + current);
        } catch (RuntimeException error) {
            Log.w(TAG, "Android thermal status is unavailable; GPU-only adaptive quality remains active", error);
            unregisterThermalStatusListener();
        }
    }

    private void unregisterThermalStatusListener() {
        PowerManager manager = thermalPowerManager;
        PowerManager.OnThermalStatusChangedListener listener = thermalStatusListener;
        thermalPowerManager = null;
        thermalStatusListener = null;
        boolean registered = thermalListenerRegistered;
        thermalListenerRegistered = false;
        if (!registered || manager == null || listener == null) return;
        try {
            manager.removeThermalStatusListener(listener);
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not unregister Android thermal status listener", error);
        }
    }

    private void updateColorStatus() {
        if (outputColorMode < 0) return;
        String from = capturedColor == null ? "" : capturedColor.label() + " → ";
        String line = from + ColorSignal.outputLabel(outputColorMode);
        if (reqHdr && outputColorMode == GlContext.SDR) line += AppText.get(R.string.hdr_output_unavailable);
        if (line.equals(colorStatus)) return;
        colorStatus = line;
        MotionOverlay overlay = MotionOverlay.getActive();
        if (overlay != null) overlay.updateColorStatus(line);
        setStatus(reqHdr ? line : "");
    }

    private void configureCapture(int width, int height) {
        if (closing || !session.isActive() || engine == null || projection == null
                || width <= 0 || height <= 0) return;
        if (!transitionTo(CaptureSessionState.State.RESIZING, "capture content resize " + width + "x" + height)) {
            return;
        }
        contentWidth = width;
        contentHeight = height;
        int request = ++sizeRequest;
        engine.setSourceSize(width, height, (surface, size, resized) -> main.post(() -> {
            if (closing || !session.isActive() || request != sizeRequest || projection == null) return;
            if (surface == null || !surface.isValid()) {
                stopWithMessage(AppText.get(R.string.android_could_not_create_the_capture_display_select_the_app_again));
                return;
            }
            try {
                int w = size.bufferWidth, h = size.bufferHeight;
                if (capture == null) {
                    capture = projection.createVirtualDisplay("Motion FG", w, h, density,
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, main);
                    if (capture == null) throw new IllegalStateException(AppText.get(R.string.no_virtual_display));
                } else {
                    if (w != captureWidth || h != captureHeight) capture.resize(w, h, density);
                    if (captureSurface != surface) capture.setSurface(surface);
                }
                captureSurface = surface;
                captureWidth = w;
                captureHeight = h;
                captureGeometry = size;
                resized.run();
                CaptureSessionState.State settled = visible
                        ? CaptureSessionState.State.CAPTURING : CaptureSessionState.State.SUSPENDED;
                if (!transitionTo(settled, "VirtualDisplay attached at " + w + "x" + h)) {
                    requestStop(null);
                    return;
                }
                engine.setSuspended(!visible);
                MotionOverlay overlay = MotionOverlay.getActive();
                if (overlayShown && overlay != null) overlay.updateCaptureSize(size);
            } catch (RuntimeException error) {
                Log.e("MotionFG", "Cannot attach virtual display", error);
                stopWithMessage(AppText.get(R.string.android_could_not_create_the_capture_display_select_the_app_again));
            }
        }));
    }

    static boolean isSelectedAppStillForeground(String selectedPackage, String foregroundPackage) {
        return selectedPackage != null && !selectedPackage.isEmpty()
                && foregroundPackage != null && selectedPackage.equals(foregroundPackage);
    }

    private void updateCounter(boolean enabled) {
        if (closing || !session.isActive() || engine == null || settings == null || settings.counter == enabled) return;
        settings = new RenderSettings(settings.fps, settings.factor, settings.motion, settings.hdr, enabled, settings.profile,
                settings.canvasWidth, settings.canvasHeight, settings.lowLatency, settings.sdrWhite,
                settings.adaptive, settings.targetFps, settings.vsync);
        engine.setLiveSettings(settings);
        MotionOverlay overlay = MotionOverlay.getActive();
        if (overlay != null) overlay.setCounterEnabled(enabled);
    }

    private void updateLiveSettings(RenderSettings changed, boolean refreshOverlay) {
        if (closing || !session.isActive() || engine == null || changed == null) return;
        boolean resourceChange = changed.hdr != settings.hdr
                || changed.canvasWidth != settings.canvasWidth
                || changed.canvasHeight != settings.canvasHeight;
        // Persist the user's requested values for the next start before creating the
        // active-session snapshot. Recreating the capture SurfaceTexture and all GPU
        // targets while MediaProjection is streaming is a major source of driver/OOM
        // crashes on mobile devices, so resource-layout changes are deferred.
        SharedPreferences.Editor p = getSharedPreferences("settings", MODE_PRIVATE).edit();
        p.putInt(RenderSettings.PROFILE, changed.profile.persistedId()).putInt(FPS, changed.fps)
                .putInt(RenderSettings.MOTION, changed.motion).putInt(RenderSettings.HDR, changed.hdr)
                .putInt(RenderSettings.FACTOR, changed.factor)
                .putInt(RenderSettings.CANVAS_WIDTH, changed.canvasWidth)
                .putInt(RenderSettings.CANVAS_HEIGHT, changed.canvasHeight)
                .putBoolean(RenderSettings.LOW_LATENCY, changed.lowLatency)
                .putInt(RenderSettings.SDR_WHITE, changed.sdrWhite)
                .putBoolean(RenderSettings.ADAPTIVE, changed.adaptive)
                .putInt(RenderSettings.TARGET_FPS, changed.targetFps)
                .putBoolean(RenderSettings.VSYNC, changed.vsync).apply();
        if (resourceChange) {
            changed = new RenderSettings(changed.fps, changed.factor, changed.motion, settings.hdr, changed.counter, changed.profile,
                    settings.canvasWidth, settings.canvasHeight, changed.lowLatency,
                    changed.sdrWhite, changed.adaptive, changed.targetFps, changed.vsync);
            if (!deferredSettingsWarning) {
                Toast.makeText(this, R.string.quality_resolution_changes_apply_next_session,
                        Toast.LENGTH_SHORT).show();
            }
            deferredSettingsWarning = true;
        } else {
            deferredSettingsWarning = false;
        }
        settings = changed;
        engine.setLiveSettings(settings);
        MotionOverlay overlay = MotionOverlay.getActive();
        if (refreshOverlay && overlay != null) {
            // The in-game controls apply settings on the accessibility-service main
            // thread. Post the effective snapshot back after the click handler has
            // committed its requested value; resource changes are the only case that
            // needs a panel rebuild (HDR/canvas changes are deferred to next session).
            RenderSettings effectiveSettings = settings;
            boolean rebuildPanel = resourceChange;
            main.post(() -> {
                MotionOverlay current = MotionOverlay.getActive();
                if (!closing && overlayShown && current == overlay) {
                    current.syncSettings(effectiveSettings, rebuildPanel);
                }
            });
        }
    }

    private void updateOverlay() {
        if (closing || !session.isActive() || engine == null) return;
        MotionOverlay overlay = MotionOverlay.getActive();
        if (overlay == null) {
            stopWithMessage(AppText.get(R.string.the_overlay_service_has_been_disabled));
            return;
        }
        try {
            if (visible && !overlayShown) {
                overlay.show(engine, settings, changed -> updateLiveSettings(changed, true));
                if (captureGeometry != null) overlay.updateCaptureSize(captureGeometry);
                overlay.updateColorStatus(colorStatus);
                overlayShown = true;
                watchOverlayOutput();
            } else if (!visible && overlayShown) {
                main.removeCallbacks(watchOutput);
                overlay.hide();
                overlayShown = false;
            }
        } catch (RuntimeException error) {
            Log.e("MotionFG", "Cannot show overlay", error);
            stopWithMessage(AppText.get(R.string.the_system_did_not_allow_the_overlay));
        }
    }

    private void watchOverlayOutput() {
        if (closing || !session.isActive() || !overlayShown) return;
        updateOverlayOutput();
        main.postDelayed(watchOutput, 100);
    }

    private void updateOverlayOutput() {
        MotionOverlay overlay = MotionOverlay.getActive();
        if (!closing && session.isActive() && overlayShown && engine != null && overlay != null) {
            overlay.setOutputReady(engine.outputUsable());
        }
    }

    private void launchNotification() {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, AppText.get(R.string.frame_generation), NotificationManager.IMPORTANCE_LOW));
        int pendingFlags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class), pendingFlags);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, CaptureService.class).setAction(STOP), pendingFlags);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_motion)
                .setContentTitle(AppText.get(R.string.motion_fg_is_running))
                .setContentText(AppText.get(R.string.frames_are_processed_on_this_device))
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, AppText.get(R.string.stop), stop).build())
                .setOnlyAlertOnce(true).setOngoing(true).build();
        startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
    }

    private boolean transitionTo(CaptureSessionState.State next, String reason) {
        CaptureSessionState.State previous = session.current();
        if (!session.transition(next)) {
            Log.w(TAG, "Rejected capture-session transition " + previous + " -> " + next + " (" + reason + ")");
            return false;
        }
        if (previous != next) Log.i(TAG, "Capture session " + previous + " -> " + next + " (" + reason + ")");
        return true;
    }

    /**
     * Optional root hint: adjust only MotionFG's own GL worker. Game threads and
     * device-wide governors/frequencies are never touched. The original nice value
     * is persisted before session teardown so it can be restored on every stop path.
     */
    private void scheduleRootRenderPriority() {
        SharedPreferences rootPrefs = getSharedPreferences("root_settings", MODE_PRIVATE);
        if (!rootPrefs.getBoolean("root_access_granted", false)
                || !rootPrefs.getBoolean("root_render_priority", false) || engine == null) return;
        final int pid = android.os.Process.myPid();
        final int tid = engine.gpuWorkerThreadId();
        if (tid <= 0) {
            Log.w(TAG, "Root render priority skipped: MotionFG GPU worker TID is unavailable");
            return;
        }
        rootPriorityScheduled = true;
        rootScheduler.execute(() -> {
            String result = RootAccess.boostRenderThread(pid, tid);
            int previousNice = RootAccess.outputValue(result, "OLD_NICE", Integer.MIN_VALUE);
            if (result.contains("APPLIED=1") && previousNice >= -20 && previousNice <= 19) {
                getSharedPreferences("root_session", MODE_PRIVATE).edit()
                        .putInt("pid", pid).putInt("tid", tid).putInt("old_nice", previousNice)
                        .putBoolean("applied", true).commit();
                Log.i(TAG, "Applied opt-in MotionFG GPU worker nice=-4; previous nice=" + previousNice);
            } else {
                Log.w(TAG, "Root render priority was not applied; capture continues unchanged: " + result);
            }
        });
    }

    /** Runs after a queued apply on the same executor and restores before the GL worker is closed. */
    private void restoreRootRenderPriority() {
        if (!rootPriorityScheduled) {
            rootScheduler.shutdown();
            return;
        }
        Future<?> restore = rootScheduler.submit(() -> {
            SharedPreferences saved = getSharedPreferences("root_session", MODE_PRIVATE);
            int pid = saved.getInt("pid", -1);
            int tid = saved.getInt("tid", -1);
            int oldNice = saved.getInt("old_nice", Integer.MIN_VALUE);
            if (pid > 0 && tid > 0 && oldNice >= -20 && oldNice <= 19) {
                String result = RootAccess.restoreRenderThread(pid, tid, oldNice);
                Log.i(TAG, "MotionFG GPU worker priority restore: " + result);
            }
            saved.edit().clear().commit();
        });
        try {
            restore.get(8, TimeUnit.SECONDS);
        } catch (Exception error) {
            Log.w(TAG, "Root priority restore did not finish before capture teardown", error);
        } finally {
            // If a root command is still finishing, orderly shutdown lets the queued restore run.
            rootScheduler.shutdown();
        }
    }

    private void beginStopping(String reason) {
        if (session.isStopping()) {
            closing = true;
            running = false;
            unregisterThermalStatusListener();
            return;
        }
        transitionTo(CaptureSessionState.State.STOPPING, reason);
        closing = true;
        running = false;
        unregisterThermalStatusListener();
        ++sizeRequest; // invalidate every outstanding InputReady callback
        main.removeCallbacks(watchOutput);
    }

    private void requestStop(String message) {
        if (closing) return;
        beginStopping("stop requested");
        if (message != null && !message.isEmpty()) {
            setStatus(message);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }
        stopSelf();
    }

    private void stopWithMessage(String message) {
        requestStop(message);
    }

    private void setStatus(String message) {
        getSharedPreferences("session", MODE_PRIVATE).edit().putString("status", message).apply();
    }

    @Override
    public void onDestroy() {
        beginStopping("service destroyed");
        main.removeCallbacksAndMessages(null);

        MotionOverlay overlay = MotionOverlay.getActive();
        if (overlay != null) {
            try { overlay.hide(); }
            catch (RuntimeException error) { Log.w(TAG, "Overlay cleanup failed during capture stop", error); }
        }
        overlayShown = false;

        VirtualDisplay oldCapture = capture;
        capture = null;
        captureSurface = null; // Surface ownership remains with the GL engine.
        if (oldCapture != null) {
            try { oldCapture.release(); }
            catch (RuntimeException error) { Log.w(TAG, "VirtualDisplay release failed", error); }
        }
        captureWidth = captureHeight = contentWidth = contentHeight = 0;
        captureGeometry = null;

        MediaProjection oldProjection = projection;
        projection = null;
        if (oldProjection != null) {
            try { oldProjection.unregisterCallback(projectionEvents); }
            catch (RuntimeException error) { Log.w(TAG, "MediaProjection callback was already detached", error); }
            try { oldProjection.stop(); }
            catch (RuntimeException error) { Log.w(TAG, "MediaProjection was already stopped", error); }
        }

        // Restore the exact previous per-thread nice value while the GPU worker still exists.
        restoreRootRenderPriority();
        MotionEngine oldEngine = engine;
        engine = null;
        if (oldEngine != null) {
            try { oldEngine.close(); }
            catch (RuntimeException error) { Log.e(TAG, "MotionEngine close failed", error); }
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private static final class Api33 {
        static Intent intentExtra(Intent request, String key) {
            return request.getParcelableExtra(key, Intent.class);
        }
    }
}
