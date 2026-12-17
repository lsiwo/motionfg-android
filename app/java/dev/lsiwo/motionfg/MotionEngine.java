package dev.lsiwo.motionfg;

import android.content.res.AssetManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Build;
import android.os.PerformanceHintManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.Surface;

import java.io.IOException;

final class MotionEngine {
    interface Listener {
        void failed(String message);
        void rates(int capture, int gpuCompleted);
        default void swapMetrics(RenderPipelineProfiler.SwapSnapshot snapshot) { }
        void colorMode(int mode);
        default void outputChanged() { }
        default void inputColor(ColorSignal signal) { }
        default void degraded(String message) { }
    }

    interface InputReady {
        void accept(Surface surface, CaptureGeometry geometry, Runnable resizeComplete);
    }

    private static final long STALL_MILLIS = 220;
    private static final long SECOND = 1_000_000_000L, DEMO_INTERVAL = SECOND / 30;
    private static final String TAG = "MotionFG";
    private final HandlerThread worker = new HandlerThread("MotionFG GPU");
    private final Handler handler;
    private final PerformanceHintManager performanceHintManager;
    // Owned exclusively by the GPU HandlerThread. Null means unsupported/disabled.
    private PerformanceHintManager.Session performanceHintSession;
    private long performanceHintTargetNs;
    private final Object liveSettingsLock = new Object();
    private RenderSettings pendingLiveSettings;
    private volatile boolean closed, outputReady, sourceFrameUsable;
    private final Runnable applyPendingLiveSettings = () -> {
        RenderSettings changed;
        synchronized (liveSettingsLock) {
            changed = pendingLiveSettings;
            pendingLiveSettings = null;
        }
        if (changed == null || closed) return;
        try {
            applyLiveSettingsOnGpu(changed);
        } catch (RuntimeException error) {
            handleFailure(error);
        }
    };
    private final AssetManager assets;
    private final Listener listener;
    private final int memoryClassMb;
    private final boolean lowRamDevice;
    private final int slotCount;
    private DeviceRenderBudget deviceBudget;
    private int motionQuality;
    private final FramePacer pacer;
    private final GpuBudgetController gpuBudget = new GpuBudgetController();
    private final ThermalBudgetController thermalBudget = new ThermalBudgetController();
    private final RenderPipelineProfiler pipelineProfiler = new RenderPipelineProfiler();
    private final SwapBackpressurePolicy swapBackpressure = new SwapBackpressurePolicy();
    private int appliedAdaptiveTier;
    private int pendingAdaptiveTier = -1;
    private final boolean demo;
    private boolean showFps, adaptive, experimentalEngineEnabled, spatialSrEnabled;
    private int targetFps;
    private final Choreographer.FrameCallback displayFrame = ignored -> presentLatest();
    // Adaptive output is clocked from the display's vsync callbacks rather than
    // Handler's millisecond timer, avoiding cadence jitter at 30->60 and 15->60.
    private boolean adaptiveFrameQueued;
    private final Choreographer.FrameCallback adaptiveFrame = frameTimeNanos -> {
        adaptiveFrameQueued = false;
        drawTick(frameTimeNanos);
    };
    private final Runnable freeTick = () -> drawTick(System.nanoTime());
    private final Runnable probePoll = this::checkProbe;
    private final Runnable meter = this::reportRates;
    private final Runnable fencePoll = () -> pollGpuCompletion(true);
    private final Runnable pipelineProfileHeartbeat = this::reportPipelineHeartbeat;
    private final Runnable thermalRecovery = this::refreshThermalStatusRecovery;
    private Choreographer choreographer;
    private GlVideo gpu;
    private Surface window;
    private int outputWidth, outputHeight, factor, captureFps;
    private int sourceWidth, sourceHeight, canvasWidth, canvasHeight, sdrWhite;
    private int outputMode;
    private CaptureProfile profile;
    private InputReady sourceReady;
    private int inputFrames, outputFrames;
    private long candidateTime, statsStart;
    private long reportedPeriod = SECOND / 60;
    private long demoStart, demoNext, lastLatched;
    private long timerDue;
    private long lastAdaptiveVsyncNs, lastPresentedSwapNs;
    private int stagedOutputKind = RenderPipelineProfiler.FRAME_SOURCE;
    private long stagedSourceArrivalNs, stagedOldestSourceNs, stagedDeadlineNs, stagedMaxSourceAgeNs;
    private RenderPipelineProfiler.FallbackCause stagedFallbackCause = RenderPipelineProfiler.FallbackCause.NONE;
    private final RenderPipelineProfiler.SwapWindow swapWindowMetrics = new RenderPipelineProfiler.SwapWindow();
    private float capacity;
    private boolean requested, blackInput, pendingPoll, fencePollPending, inputQueued, probing, suspended, repaint;
    private boolean reportFps, panelMetrics;
    private boolean sourceOnlyFallback;
    private boolean lowLatency, vsyncEnabled, stageFree, swapIntervalFree, displayQueued, stageDirty, inputResizing;
    private int captureRevision;
    private ColorSignal lastColor;
    private volatile boolean surfaceActive;
    private volatile Surface requestedOutput;
    private volatile int requestedWidth, requestedHeight;
    private volatile float requestedRefreshRate = 60f, requestedMaxRefreshRate = 120f;
    private int contextRecoveryAttempts;
    private static final int MAX_CONTEXT_RECOVERY_ATTEMPTS = 2;
    private volatile long gpuBusySince, probeSince;

    MotionEngine(AssetManager assets, RenderSettings settings, boolean demo, boolean hdrSupported,
            Listener listener, PerformanceHintManager performanceHintManager) {
        this(assets, settings, demo, hdrSupported, listener, performanceHintManager, 256, false);
    }

    MotionEngine(AssetManager assets, RenderSettings settings, boolean demo, boolean hdrSupported,
            Listener listener, PerformanceHintManager performanceHintManager,
            int memoryClassMb, boolean lowRamDevice) {
        this.assets = assets;
        this.memoryClassMb = Math.max(0, memoryClassMb);
        this.lowRamDevice = lowRamDevice;
        this.deviceBudget = DeviceRenderBudget.detect(this.memoryClassMb, this.lowRamDevice,
                Runtime.getRuntime().availableProcessors(), 0, null);
        this.slotCount = this.deviceBudget.frameSlots(settings.profile);
        this.performanceHintManager = performanceHintManager;
        motionQuality = GenerationModePolicy.motionQuality(settings.profile);
        this.demo = demo;
        showFps = demo || settings.counter;
        outputMode = settings.hdr == RenderSettings.HDR10 && hdrSupported ? GlContext.PQ : GlContext.SDR;
        this.listener = listener;
        factor = settings.factor;
        profile = settings.profile;
        canvasWidth = settings.canvasWidth;
        canvasHeight = settings.canvasHeight;
        sdrWhite = settings.sdrWhite;
        captureFps = settings.fps;
        adaptive = settings.adaptive;
        targetFps = settings.targetFps;
        lowLatency = settings.lowLatency;
        vsyncEnabled = settings.vsync;
        experimentalEngineEnabled = settings.experimentalEngine && !demo;
        spatialSrEnabled = settings.spatialSr && !demo;
        pacer = new FramePacer(demo ? 30 : settings.fps);
        pacer.setLowLatency(lowLatency);
        pacer.setAdaptive(adaptive, targetFps);
        worker.start();
        handler = new Handler(worker.getLooper());
        handler.post(this::initializePerformanceHintSession);
        configureMeter();
        // Keep diagnostics observable even while the capture/output path is idle.
        handler.postDelayed(pipelineProfileHeartbeat, 5_000L);
    }

    void setSourceSize(int sourceWidth, int sourceHeight, InputReady ready) {
        enqueue(() -> {
            ensure();
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
            sourceOnlyFallback = false;
            sourceReady = ready;
            configureSource();
            requestDraw();
        });
    }

    private void configureSource() {
        if (sourceWidth <= 0 || sourceHeight <= 0) return;
        CaptureGeometry size = null;
        boolean changed = false;
        GlVideo.AllocationException lastAllocation = null;
        int lastPercent = -1;
        final int[] reductions = { 100, 86, 74, 62, 50, 40, 32, 25 };
        int basePercent = deviceBudget.capturePercent(profile);
        long pixelBudget = deviceBudget.capturePixelBudget(profile);
        for (int attempt = 0; attempt < reductions.length; attempt++) {
            // Device-class scale is applied to both the regular and custom-canvas paths.
            // Subsequent attempts progressively lower memory/ALU cost without changing
            // the selected public mode or the output surface size.
            int percent = Math.max(20, Math.round(basePercent * reductions[attempt] / 100f));
            if (percent == lastPercent) continue;
            lastPercent = percent;
            int fixedW = canvasWidth > 0 ? Math.max(96, Math.round(canvasWidth * percent / 100f)) : 0;
            int fixedH = canvasHeight > 0 ? Math.max(96, Math.round(canvasHeight * percent / 100f)) : 0;
            CaptureGeometry candidate = CaptureGeometry.source(sourceWidth, sourceHeight, percent,
                    fixedW, fixedH, gpu.maxTextureSize(), pixelBudget);
            try {
                changed = gpu.setGeometry(candidate);
                if (experimentalEngineEnabled && !gpu.experimentalEngineActive()) {
                    experimentalEngineEnabled = false;
                    Log.w(TAG, "Motion FG 1.4 unavailable for this capture size; using the stable renderer");
                    if (listener != null) listener.degraded(AppText.get(R.string.experimental_engine_unavailable));
                }
                boolean motionReady = gpu.hasMotionAnalysis();
                if (!motionReady && attempt < reductions.length - 1) {
                    throw new GlVideo.AllocationException("Optical-flow buffers did not fit at "
                            + candidate.width + " × " + candidate.height);
                }
                size = candidate;
                if (!motionReady) {
                    sourceOnlyFallback = true;
                    Log.w(TAG, "Using source-frame-only safety mode at minimum capture scale; "
                            + deviceBudget.summary());
                    if (listener != null) listener.degraded(AppText.get(R.string.interpolation_fell_back_to_source_frames));
                } else {
                    sourceOnlyFallback = false;
                }
                break;
            } catch (GlVideo.AllocationException allocation) {
                lastAllocation = allocation;
                Log.w(TAG, "GPU memory/flow budget exceeded at " + candidate.width + " × " + candidate.height
                        + "; retrying at a lower capture scale", allocation);
            }
        }
        if (size == null) {
            if (lastAllocation != null) throw lastAllocation;
            throw new IllegalStateException(AppText.get(R.string.gpu_error));
        }
        if (changed) {
            restartStream();
            if (!demo) listenToInput();
        }
        // Apply the combined device/GPU/thermal floor only after the capture geometry
        // has prepared its actual motion grids. Applying it earlier (during ensure())
        // sees an empty grid range and can falsely log/apply tier zero on startup.
        applyCombinedAdaptiveTier(true, "capture geometry configured");
        if (sourceReady != null) {
            int revision = ++captureRevision;
            inputResizing |= changed;
            sourceReady.accept(gpu.input(), size, () -> enqueue(() -> {
                if (revision == captureRevision) inputResizing = false;
            }));
        }
    }

    void setOutput(Surface surface, float currentRate, float maxRate) {
        requestedOutput = surface;
        requestedWidth = requestedHeight = 0;
        requestedRefreshRate = currentRate;
        requestedMaxRefreshRate = maxRate;
        surfaceActive = surface != null;
        enqueue(() -> {
            ensure();
            if (window == surface) return;
            detach();
            if (surface == null || !surface.isValid()) return;
            if (!attachOutput(surface)) return;
            window = surface;
            capacity = maxRate > 1f ? maxRate : 120f;
            updateDisplayPeriod(currentRate);
            pacer.setAdaptive(adaptive, effectiveTargetFps());
            updateSwapMode();
            refreshHint();
            listener.colorMode(outputMode);
            requestDraw();
        });
    }

    void resizeOutput(Surface surface, int w, int h, float refreshRate) {
        if (requestedOutput != null && requestedOutput != surface) return;
        requestedWidth = w;
        requestedHeight = h;
        if (refreshRate > 1f) requestedRefreshRate = refreshRate;
        enqueue(() -> {
            if (surface != window) return;
            boolean refreshChanged = updateDisplayPeriod(refreshRate);
            if (refreshChanged && adaptive) pacer.setAdaptive(true, effectiveTargetFps());
            updatePresentationMode(Math.max(1, pacer.factor()));
            if (w == outputWidth && h == outputHeight) {
                refreshHint();
                requestDraw();
                return;
            }
            cancelDisplayFrame();
            outputWidth = w;
            outputHeight = h;
            repaint = true;
            requestDraw();
        });
    }

    private boolean updateDisplayPeriod(float rate) {
        if (!Float.isFinite(rate) || rate <= 1f) return false;
        long period = Math.round((double) SECOND / rate);
        if (period == reportedPeriod) return false;
        reportedPeriod = period;
        lastAdaptiveVsyncNs = lastPresentedSwapNs = 0L;
        return true;
    }

    void setDemoSettings(int multiplier) {
        enqueue(() -> updatePlayback(multiplier));
    }

    void setDemoOutputMode(boolean adaptiveMode, int requestedTargetFps) {
        enqueue(() -> {
            adaptive = adaptiveMode;
            targetFps = Math.max(RenderSettings.MIN_TARGET_FPS,
                    Math.min(RenderSettings.MAX_TARGET_FPS, requestedTargetFps));
            pacer.setAdaptive(adaptive, effectiveTargetFps());
            repaint = true;
            refreshHint();
            requestDraw();
        });
    }

    void setLiveSettings(RenderSettings changed) {
        if (changed == null || closed) return;
        synchronized (liveSettingsLock) {
            pendingLiveSettings = changed;
        }
        // Multiple taps in the game overlay often arrive in one UI frame. Coalesce
        // them so the GPU rebuilds its analysis grid once using the latest settings.
        handler.removeCallbacks(applyPendingLiveSettings);
        handler.postDelayed(applyPendingLiveSettings, 16L);
    }

    private void applyLiveSettingsOnGpu(RenderSettings changed) {
        boolean profileChanged = profile != changed.profile;
        boolean canvasChanged = canvasWidth != changed.canvasWidth || canvasHeight != changed.canvasHeight;
        profile = changed.profile;
        canvasWidth = changed.canvasWidth;
        canvasHeight = changed.canvasHeight;
        showFps = demo || changed.counter;
        motionQuality = GenerationModePolicy.motionQuality(profile);
        if (profileChanged) {
            // A direct user choice resets automatic load shedding to that profile's
            // device-safe baseline. Defer motion-grid allocation until the selected
            // capture canvas has been resized, avoiding duplicate full-grid allocation.
            int deviceFloor = deviceBudget == null ? 0 : deviceBudget.initialTier(profile);
            gpuBudget.resetToFloor(deviceFloor);
            thermalBudget.resetToFloor(deviceFloor);
            pacer.reschedule();
            if (gpu != null) {
                gpu.setProcessingMode(motionQuality, profile, sourceWidth <= 0);
            }
        }
        if (gpu != null && sourceWidth > 0 && (profileChanged || canvasChanged)) {
            configureSource();
        }
        if (profileChanged && gpu != null) {
            applyCombinedAdaptiveTier(true, "user profile changed");
        }
        if (sdrWhite != changed.sdrWhite) {
            sdrWhite = changed.sdrWhite;
            if (gpu != null) {
                gpu.setSdrWhite(sdrWhite);
                if (outputMode != GlContext.SDR) restartStream();
            }
        }
        lowLatency = changed.lowLatency;
        pacer.setLowLatency(lowLatency);
        adaptive = changed.adaptive;
        targetFps = changed.targetFps;
        pacer.setAdaptive(adaptive, effectiveTargetFps());
        boolean vsyncChanged = vsyncEnabled != changed.vsync;
        vsyncEnabled = changed.vsync;
        boolean experimentalEngineChanged = experimentalEngineEnabled != (changed.experimentalEngine && !demo);
        experimentalEngineEnabled = changed.experimentalEngine && !demo;
        if (experimentalEngineChanged && gpu != null) {
            boolean accepted = gpu.setExperimentalEngineEnabled(experimentalEngineEnabled);
            if (experimentalEngineEnabled && !accepted) {
                experimentalEngineEnabled = false;
                Log.w(TAG, "Motion FG 1.4 is unavailable on the active GPU; using the stable renderer");
                if (listener != null) listener.degraded(AppText.get(R.string.experimental_engine_unavailable));
            }
        }
        spatialSrEnabled=changed.spatialSr&&!demo;
        if(gpu!=null)gpu.setSpatialSrEnabled(spatialSrEnabled);
        if (vsyncChanged && gpu != null && window != null) {
            updateSwapMode();
            updatePresentationMode(Math.max(1, pacer.factor()));
        }
        refreshHint();
        if (captureFps != changed.fps) {
            captureFps = changed.fps;
            pacer.setLimit(captureFps);
        }
        updatePlayback(changed.factor);
    }

    private void updatePlayback(int multiplier) {
        if (!adaptive && factor != multiplier) pacer.reschedule();
        factor = multiplier;
        repaint = true;
        configureMeter();
        refreshHint();
        requestDraw();
    }

    void setSuspended(boolean pause) {
        enqueue(() -> {
            if (suspended == pause) return;
            boolean hasLatched = lastLatched != 0;
            suspended = pause;
            restartStream();
            refreshHint();
            if (!pause) {
                if (hasLatched && !demo && gpu != null) {
                    inputQueued = true;
                    consumeInput();
                }
                requestDraw();
            }
        });
    }

    private int currentDisplayRefreshFps() {
        if (reportedPeriod <= 0L) return AdaptiveBudgetPolicy.FALLBACK_DISPLAY_MAX_FPS;
        return Math.max(1, Math.round((float) SECOND / reportedPeriod));
    }

    private int effectiveTargetFps() {
        // Ask SurfaceFlinger for the requested supported mode, but do not schedule
        // more generated frames than the currently active mode can present. When
        // the display changes modes, resizeOutput() re-anchors the pacer.
        return AdaptiveBudgetPolicy.activeTargetFps(targetFps, currentDisplayRefreshFps(), capacity);
    }

    private void updateSwapMode() {
        cancelDisplayFrame();
        if (gpu == null || window == null) return;
        gpu.discardStage();
        // VSync is opt-in: the default interval 0 avoids an intentional EGL refresh wait.
        // SurfaceFlinger still owns final scanout; adaptive generation is scheduled from
        // display callbacks independently of EGL's swap interval.
        swapBackpressure.reset();
        boolean intervalApplied = gpu.egl.swapInterval(vsyncEnabled ? 1 : 0);
        swapIntervalFree = !vsyncEnabled && intervalApplied;
        stageFree = !vsyncEnabled && !intervalApplied;
        if (vsyncEnabled && !intervalApplied) {
            Log.w(TAG, "EGL driver did not accept swap interval 1; VSync cannot be forced on this surface");
        } else if (!vsyncEnabled && !intervalApplied) {
            Log.i(TAG, "EGL swap interval 0 unavailable; using display-paced fallback");
        }
    }

    private void updatePresentationMode(int multiplier) {
        if (gpu == null || window == null) return;
        boolean required = (!vsyncEnabled && !swapIntervalFree)
                || swapBackpressure.requiresStaging()
                || pacer.outrunsDisplay(reportedPeriod, multiplier);
        if (required == stageFree) return;
        cancelDisplayFrame();
        gpu.discardStage();
        stageDirty = false;
        stageFree = required;
    }

    private void initializePerformanceHintSession() {
        if (closed || performanceHintManager == null || performanceHintSession != null) return;
        int tid = worker.getThreadId();
        if (tid <= 0) return;
        long target = expectedWorkDurationNs();
        try {
            performanceHintSession = performanceHintManager.createHintSession(new int[] { tid }, target);
            if (performanceHintSession != null) {
                performanceHintTargetNs = target;
                Log.i(TAG, "ADPF performance hint session attached to GPU worker");
            } else {
                Log.i(TAG, "ADPF hint sessions unsupported; continuing with frame-pacer/GPU feedback");
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not create ADPF hint session; continuing without it", error);
            performanceHintSession = null;
        }
    }

    private long expectedWorkDurationNs() {
        int expected = adaptive ? AdaptiveBudgetPolicy.hintFps(targetFps, capacity)
                : (demo || captureFps == 0 ? 30 : captureFps) * Math.max(1, factor);
        float rate = Math.min(capacity > 1f ? capacity : 60f, Math.max(1, expected));
        return Math.max(1L, Math.round((double) SECOND / rate));
    }

    private void updatePerformanceHintTarget(float rate) {
        PerformanceHintManager.Session session = performanceHintSession;
        if (session == null || !Float.isFinite(rate) || rate <= 0f) return;
        long target = Math.max(1L, Math.round((double) SECOND / rate));
        if (target == performanceHintTargetNs) return;
        try {
            session.updateTargetWorkDuration(target);
            performanceHintTargetNs = target;
        } catch (RuntimeException error) {
            disablePerformanceHintSession("target update failed", error);
        }
    }

    private void reportPerformanceHintDuration(long actualDurationNs) {
        PerformanceHintManager.Session session = performanceHintSession;
        if (session == null || actualDurationNs <= 0L) return;
        try {
            session.reportActualWorkDuration(actualDurationNs);
        } catch (RuntimeException error) {
            disablePerformanceHintSession("work-duration report failed", error);
        }
    }

    private void disablePerformanceHintSession(String reason, RuntimeException failure) {
        PerformanceHintManager.Session session = performanceHintSession;
        performanceHintSession = null;
        performanceHintTargetNs = 0L;
        if (session != null) {
            try { session.close(); }
            catch (RuntimeException closeError) {
                Log.w(TAG, "ADPF session cleanup failed after " + reason, closeError);
            }
        }
        Log.w(TAG, "ADPF disabled after " + reason + "; renderer policy remains active", failure);
    }

    private void closePerformanceHintSession() {
        PerformanceHintManager.Session session = performanceHintSession;
        performanceHintSession = null;
        performanceHintTargetNs = 0L;
        if (session != null) {
            try { session.close(); }
            catch (RuntimeException error) { Log.w(TAG, "ADPF session close failed", error); }
        }
    }

    private void refreshHint() {
        if (window == null) return;
        try {
            int expected = adaptive ? AdaptiveBudgetPolicy.hintFps(targetFps, capacity)
                    : (demo || captureFps == 0 ? 30 : captureFps) * Math.max(1, factor);
            float rate = suspended ? 0f : Math.min(capacity, expected);
            updatePerformanceHintTarget(rate);
            if (Build.VERSION.SDK_INT >= 31) {
                Api31.setFrameRate(window, rate);
            } else {
                // The 3-argument overload was added in API 31. API 30 has the 2-argument form.
                window.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            }
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // A rotation can invalidate the window before the display hint is applied.
        }
    }

    void detachOutput() {
        requestedOutput = null;
        requestedWidth = requestedHeight = 0;
        // SurfaceHolder callbacks run on the UI thread. Do not wait here for the
        // GPU worker: a busy frame or driver stall must not block the main looper.
        // surfaceActive is volatile, so drawTick()/presentLatest() stop submitting
        // work immediately; EGL detachment remains serialized on the GPU thread.
        surfaceActive = false;
        if (closed) return;
        boolean accepted = handler.post(() -> {
            if (closed) return;
            try {
                detach();
            } catch (RuntimeException error) {
                handleFailure(error);
            }
        });
        if (!accepted) {
            Log.w(TAG, "GPU worker rejected output detach because it is shutting down");
        }
    }

    private void ensure() throws IOException {
        if (gpu != null) return;
        while (gpu == null) {
            try {
                boolean useProbe = !demo && !deviceBudget.skipFrameProbe(profile);
                gpu = new GlVideo(assets, outputMode, false, motionQuality, slotCount, !demo, useProbe);
                deviceBudget = DeviceRenderBudget.detect(memoryClassMb, lowRamDevice,
                        Runtime.getRuntime().availableProcessors(), gpu.maxTextureSize(), gpu.rendererName());
                gpu.setDeviceBudget(deviceBudget);
                gpu.setProcessingMode(motionQuality, profile);
                gpu.setSpatialSrEnabled(spatialSrEnabled);
                if (experimentalEngineEnabled && !gpu.setExperimentalEngineEnabled(true)) {
                    experimentalEngineEnabled = false;
                    Log.w(TAG, "Motion FG 1.4 could not be enabled; retaining the stable renderer");
                    if (listener != null) listener.degraded(AppText.get(R.string.experimental_engine_unavailable));
                }
                int floor = deviceBudget.initialTier(profile);
                gpuBudget.resetToFloor(floor);
                thermalBudget.resetToFloor(floor);
                Log.i(TAG, "Selected renderer budget: " + deviceBudget.summary()
                        + ", mode=" + profile);
            } catch (IllegalStateException e) {
                useFallback(e);
            }
        }
        gpu.setSdrWhite(sdrWhite);
        if (!demo) listenToInput();
        if (choreographer == null) choreographer = Choreographer.getInstance();
        Log.i(TAG, "OpenGL renderer: " + android.opengl.GLES30.glGetString(android.opengl.GLES30.GL_RENDERER));
    }

    private void listenToInput() {
        GlVideo binding = gpu;
        binding.onInput(t -> { if (gpu == binding) onFrame(); }, handler);
    }

    private boolean attachOutput(Surface surface) throws IOException {
        if (!surface.isValid()) {
            requestedOutput = null;
            surfaceActive = false;
            return false;
        }
        while (surface.isValid()) {
            try {
                gpu.egl.attach(surface);
                return true;
            } catch (IllegalStateException e) {
                if (e instanceof GlContext.EglException) {
                    GlContext.EglException eglError = (GlContext.EglException) e;
                    if (eglError.isContextLost()) throw e;
                    if (eglError.isSurfaceLost()) {
                        Log.w(TAG, "EGL rejected the current native output surface", e);
                        requestedOutput = null;
                        surfaceActive = false;
                        gpu.egl.detach();
                        return false;
                    }
                }
                if (!surface.isValid()) {
                    gpu.egl.detach();
                    return false;
                }
                useFallback(e);
                gpu.close();
                gpu = null;
                ensure();
                configureSource();
            }
        }
        return false;
    }

    private void useFallback(IllegalStateException cause) {
        if (outputMode == GlContext.SDR) throw cause;
        Log.w(TAG, "HDR surface mode " + outputMode + " unavailable", cause);
        outputMode = outputMode == GlContext.PQ ? GlContext.SCRGB : GlContext.SDR;
    }

    private void requestDraw() {
        if (!surfaceActive || suspended || window == null || outputWidth <= 0 || outputHeight <= 0 || gpu.width() == 0) return;
        if (adaptive && choreographer != null) {
            if (requested) handler.removeCallbacks(freeTick);
            requested = false;
            timerDue = 0L;
            if (!adaptiveFrameQueued) {
                adaptiveFrameQueued = true;
                choreographer.postFrameCallback(adaptiveFrame);
            }
            return;
        }
        if (adaptiveFrameQueued && choreographer != null) {
            choreographer.removeFrameCallback(adaptiveFrame);
            adaptiveFrameQueued = false;
        }
        long now = System.nanoTime();
        long due = pacer.nextFreePhase(now);
        if (demo) due = Math.min(due, demoNext == 0 ? now : demoNext);
        if (repaint && pacer.front != FramePacer.NONE && !pacer.hasWork()) due = now;
        if (due == Long.MAX_VALUE) return;
        if (requested && due >= timerDue) return;
        if (requested) handler.removeCallbacks(freeTick);
        requested = true;
        timerDue = due;
        long delay = Math.max(0L, (due - now + 500_000L) / 1_000_000L);
        handler.postDelayed(freeTick, delay);
    }

    private void cancelDraw() {
        if (requested) handler.removeCallbacks(freeTick);
        requested = false;
        if (adaptiveFrameQueued && choreographer != null) {
            choreographer.removeFrameCallback(adaptiveFrame);
            adaptiveFrameQueued = false;
        }
    }

    private void cancelDisplayFrame() {
        if (displayQueued && choreographer != null) choreographer.removeFrameCallback(displayFrame);
        if (stageDirty) pipelineProfiler.recordStageDiscard();
        displayQueued = stageDirty = false;
        stagedSourceArrivalNs = stagedOldestSourceNs = stagedDeadlineNs = stagedMaxSourceAgeNs = 0L;
    }

    private void onFrame() {
        if (closed) return;
        inputQueued = true;
        checkInput();
    }

    private void consumeInput() {
        // A probe result is advisory: it only classifies the captured stream as black
        // or unchanged. It must never gate the capture path. Waiting for the GPU to
        // finish the signature pass delayed every source frame by a whole capture
        // interval before it could enter the scheduler, so reconstructed frames were
        // built from content that was already one source frame old.
        if (probing) {
            int outcome = gpu.pollProbe();
            if (outcome != GlVideo.NO_RESULT) {
                probing = false;
                probeSince = 0;
                if (outcome == GlVideo.BLACK) {
                    sourceFrameUsable = false;
                    if (!blackInput) {
                        boolean next = inputQueued;
                        restartStream();
                        inputQueued = next;
                        blackInput = true;
                    }
                } else if (outcome == GlVideo.NEW_FRAME) {
                    blackInput = false;
                    sourceFrameUsable = true;
                    gpu.acceptProbe();
                }
            }
        }

        if (inputQueued) {
            inputQueued = false;
            long latchStartedNs = System.nanoTime();
            long timestamp = gpu.latch();
            pipelineProfiler.recordNs(RenderPipelineProfiler.CAPTURE_LATCH,
                    System.nanoTime() - latchStartedNs);
            if (timestamp <= 0) timestamp = System.nanoTime();
            if (!suspended && !inputResizing && window != null && gpu.width() > 0
                    && timestamp != lastLatched && pacer.accepts(timestamp)) {
                candidateTime = timestamp;
                int slot = pacer.captureSlot(slotCount);
                if (slot != FramePacer.NONE) {
                    long captureStartedNs = System.nanoTime();
                    gpu.capture(slot, null, false);
                    boolean canProbe = gpu.probeSupported();
                    if (!canProbe) sourceFrameUsable = true;
                    pipelineProfiler.recordNs(RenderPipelineProfiler.CAPTURE_SUBMIT,
                            System.nanoTime() - captureStartedNs);
                    ColorSignal signal = gpu.captureSignal();
                    if (signal != lastColor) {
                        lastColor = signal;
                        listener.inputColor(signal);
                    }
                    accept(slot, candidateTime, System.nanoTime());
                    // Queue the change signature after the frame already reached the
                    // scheduler. Its verdict is read on a later tick and can only
                    // restart an unusable stream, never delay a usable frame.
                    if (!probing && canProbe) {
                        long probeStartedNs = System.nanoTime();
                        gpu.submitProbe();
                        pipelineProfiler.recordNs(RenderPipelineProfiler.PROBE_SUBMIT,
                                System.nanoTime() - probeStartedNs);
                        probing = true;
                        probeSince = SystemClock.uptimeMillis();
                        scheduleProbePoll(lowLatency);
                    }
                    // The 1.4 backend builds its own pyramid from the color pair.
                    // Prefetch legacy luma only when the legacy motion path needs it.
                    // A legacy fallback builds both source pyramids on demand.
                    if (!sourceOnlyFallback && !gpu.experimentalEngineActive()
                            && pacer.needsMotionAnalysis(factor)) {
                        long motionStartedNs = System.nanoTime();
                        int reference = pacer.motionReferenceSlot();
                        if (reference != FramePacer.NONE && reference != slot) {
                            gpu.prefetchLuma(reference);
                        }
                        gpu.prefetchLuma(slot);
                        pipelineProfiler.recordNs(RenderPipelineProfiler.LUMA_PREFETCH,
                                System.nanoTime() - motionStartedNs);
                    }
                }
            }
            lastLatched = timestamp;
        }
    }

    private void scheduleProbePoll(boolean immediate) {
        if (pendingPoll || !probing) return;
        pendingPoll = true;
        long wait = SystemClock.uptimeMillis() - probeSince;
        handler.postDelayed(probePoll, immediate ? 0 : wait < 8 ? 1 : 4);
    }

    private void checkProbe() {
        pendingPoll = false;
        if (closed || !probing) return;
        checkInput();
        if (!closed) scheduleProbePoll(false);
    }

    private void checkInput() {
        boolean wasBusy = markGpuBusy();
        try {
            consumeInput();
            if (pacer.hasWork()) requestDraw();
        } catch (RuntimeException e) {
            handleFailure(e);
        } finally {
            if (!wasBusy) gpuBusySince = 0;
        }
    }

    private void accept(int slot, long sourceNs, long now) {
        pacer.submit(slot, sourceNs, now);
        if (reportFps) {
            beginMeter(now);
            inputFrames++;
        }
    }

    private void beginMeter(long now) {
        if (statsStart != 0) return;
        statsStart = now;
        handler.postDelayed(meter, 1000);
    }

    private void configureMeter() {
        // The in-game panel shows input/output/display diagnostics independently of
        // the optional floating counter, so an open panel keeps the 1 Hz meter alive.
        reportFps = showFps || panelMetrics;
        if (!reportFps && statsStart != 0) {
            handler.removeCallbacks(meter);
            statsStart = 0;
            inputFrames = outputFrames = 0;
            swapWindowMetrics.reset();
            listener.swapMetrics(null);
            if (gpu != null) gpu.takeCompletedRenderFrames();
        }
    }

    /** Enable panel diagnostics while the in-game quick settings window is open. */
    void setPanelMetricsEnabled(boolean enabled) {
        if (closed) return;
        enqueue(() -> {
            if (panelMetrics == enabled) return;
            panelMetrics = enabled;
            configureMeter();
        });
    }

    private void reportRates() {
        if (closed || suspended || window == null || statsStart == 0) return;
        if (gpu != null) {
            // Share the render-fence poll with the frame scheduler and the idle
            // completion callback; never issue a second driver poll for the same tick.
            pollGpuCompletionNow(true);
            if (gpu != null) {
                if (reportFps) outputFrames += gpu.takeCompletedRenderFrames();
                else gpu.takeCompletedRenderFrames();
            }
        }
        long now = System.nanoTime();
        long elapsed = Math.max(1, now - statsStart);
        boolean active = inputFrames != 0 || outputFrames != 0 || swapWindowMetrics.hasSwaps();
        listener.swapMetrics(active ? swapWindowMetrics.drain(elapsed) : null);
        if (active) {
            listener.rates(Math.round(inputFrames * (float) SECOND / elapsed),
                    Math.round(outputFrames * (float) SECOND / elapsed));
        } else {
            // Do not leave an old FPS value on screen after the captured app stops
            // producing frames or capture loses its source.
            listener.rates(0, 0);
        }
        inputFrames = outputFrames = 0;
        statsStart = active ? now : 0;
        if (active) handler.postDelayed(meter, 1000);
    }

    private void drawTick(long now) {
        long adpfStartedNs = System.nanoTime();
        long tickStartedNs = System.nanoTime();
        if (adaptive && now > 0L) {
            long dispatchNs = tickStartedNs - now;
            if (dispatchNs > 0L && dispatchNs <= 500_000_000L) {
                pipelineProfiler.recordNs(RenderPipelineProfiler.VSYNC_DISPATCH, dispatchNs);
            }
            if (lastAdaptiveVsyncNs > 0L && now > lastAdaptiveVsyncNs) {
                long intervalNs = now - lastAdaptiveVsyncNs;
                if (intervalNs <= 500_000_000L) {
                    pipelineProfiler.recordNs(RenderPipelineProfiler.VSYNC_PERIOD, intervalNs);
                }
            }
            lastAdaptiveVsyncNs = now;
        }
        if (timerDue > 0L && tickStartedNs > timerDue) {
            pipelineProfiler.recordNs(RenderPipelineProfiler.SCHEDULER_LATENESS,
                    tickStartedNs - timerDue);
        }
        requested = false;
        if (closed || !surfaceActive || suspended || window == null || gpu.width() == 0
                || outputWidth <= 0 || outputHeight <= 0) return;
        markGpuBusy();
        boolean waiting = false;
        try {
            if (demo) offerDemo(now); else consumeInput();
            boolean redraw = repaint && pacer.front != FramePacer.NONE;
            pollGpuCompletionNow(false);
            if (closed || gpu == null) return;
            // renderAvailable() is a pure state check after the shared non-blocking
            // poll above; it never asks the driver to wait on the same fence twice.
            boolean renderReady = !(pacer.hasWork() || redraw) || gpu.renderAvailable();
            int completedRenders = gpu.takeCompletedRenderFrames();
            if (reportFps && completedRenders > 0) outputFrames += completedRenders;
            if (!renderReady) {
                // Shared fence polling resumes scheduling when the render slot becomes reusable.
                // Avoid a competing 1–2 ms Handler retry while the GPU still owns this slot.
                waiting = true;
                return;
            }
                boolean draw = pacer.advanceFree(now, factor);
            if (draw) applyPendingAdaptiveTierAtBoundary();
            if (draw || redraw && !pacer.hasWork()) {
                int pacingFactor = Math.max(1, pacer.factor());
                updatePresentationMode(pacingFactor);
                boolean staged = stageFree && gpu.ensureStage(outputWidth, outputHeight);
                int motionTarget = pacer.motionPairTarget();
                if (draw && !sourceOnlyFallback && motionTarget != FramePacer.NONE) {
                    long motionStartedNs = System.nanoTime();
                    gpu.estimate(pacer.front, motionTarget);
                    pipelineProfiler.recordNs(RenderPipelineProfiler.FLOW_ESTIMATE,
                            System.nanoTime() - motionStartedNs);
                    pipelineProfiler.recordNs(RenderPipelineProfiler.FLOW_COARSE_SUBMIT,
                            gpu.takeEstimateStageNs(0));
                    pipelineProfiler.recordNs(RenderPipelineProfiler.SCENE_CUT_SUBMIT,
                            gpu.takeEstimateStageNs(1));
                    pipelineProfiler.recordNs(RenderPipelineProfiler.FLOW_FINE_SUBMIT,
                            gpu.takeEstimateStageNs(2));
                    pipelineProfiler.recordNs(RenderPipelineProfiler.MOTION_VALIDATE_SUBMIT,
                            gpu.takeEstimateStageNs(3));
                }
                if (draw) {
                    int previous = pacer.holdFrame ? FramePacer.NONE : pacer.front;
                    if (!present(previous, pacer.target, pacer.time, staged)) return;
                    pacer.presented();
                    // The output counter is advanced only after a GPU fence confirms
                    // completion; a successful command submission alone is not a frame.
                    if (reportFps) beginMeter(System.nanoTime());
                } else if (!present(FramePacer.NONE, pacer.front, 1f, staged)) return;
                repaint = false;
            }
            if (demo || pacer.hasWork()) requestDraw();
        } catch (IOException | RuntimeException e) {
            handleFailure(e);
        } finally {
            pipelineProfiler.recordNs(RenderPipelineProfiler.DRAW_TICK, System.nanoTime() - tickStartedNs);
            reportPerformanceHintDuration(System.nanoTime() - adpfStartedNs);
            if (!waiting) gpuBusySince = 0;
        }
    }

    /**
     * Emits bounded pipeline telemetry on a fixed cadence, including an explicit
     * heartbeat when no rendering samples exist. This distinguishes an idle or
     * unattached engine from a missing logcat stream without forcing GL work.
     */
    private void reportPipelineHeartbeat() {
        if (closed) return;
        String summary = pipelineProfiler.drainSummary();
        String textureSummary = gpu != null ? gpu.drainTextureStateSummary() : null;
        StringBuilder line;
        if (summary != null) {
            line = new StringBuilder("Pipeline profile (5s, CPU call times except gpuComplete): ");
            line.append(summary);
            if (textureSummary != null) line.append(' ').append(textureSummary);
        } else {
            line = new StringBuilder("Pipeline heartbeat (5s): ");
            if (textureSummary != null) line.append("texture{").append(textureSummary).append("} ");
        }
        line.append(" engine{surface=").append(surfaceActive ? 1 : 0)
                .append(",window=").append(window != null ? 1 : 0)
                .append(",gpu=").append(gpu != null ? 1 : 0)
                .append(",suspended=").append(suspended ? 1 : 0)
                .append(",sourceFrame=").append(sourceFrameUsable ? 1 : 0)
                .append(",black=").append(blackInput ? 1 : 0)
                .append(",probing=").append(probing ? 1 : 0)
                .append(",demo=").append(demo ? 1 : 0)
                .append(",size=").append(outputWidth).append('x').append(outputHeight)
                .append(",source=").append(sourceWidth).append('x').append(sourceHeight)
                .append(",adaptiveTier=").append(gpu != null ? gpu.adaptiveTier() : -1)
                .append(",preparedTiers=").append(gpu != null
                        ? gpu.minPreparedAdaptiveTier() + ".." + gpu.maxPreparedAdaptiveTier() : "none")
                .append(",engine14=").append(gpu != null && gpu.experimentalEngineActive() ? 1 : 0)
                .append(",gpuBudget=").append(gpuBudget.tier())
                .append(",thermalBudget=").append(thermalBudget.tier())
                .append(",staged=").append(stageFree ? 1 : 0)
                .append(",vsync=").append(vsyncEnabled ? 1 : 0)
                .append(",swapIntervalFree=").append(swapIntervalFree ? 1 : 0)
                .append('}');
        Log.i(TAG, line.toString());
        if (!closed) handler.postDelayed(pipelineProfileHeartbeat, 5_000L);
    }

    private void updateAdaptiveMotionDensity(float completionLatencyMs, long missedDeadlines,
            long replacedSourceFrames) {
        int inputRate = demo ? 30 : captureFps > 0 ? captureFps : 60;
        int budgetFps = AdaptiveBudgetPolicy.budgetFps(adaptive, targetFps, inputRate, factor,
                currentDisplayRefreshFps(), capacity);
        float budgetMs = AdaptiveBudgetPolicy.frameBudgetMs(budgetFps);
        int nextTier = gpuBudget.observe(completionLatencyMs, budgetMs, missedDeadlines,
                replacedSourceFrames, SystemClock.uptimeMillis());
        if (nextTier == GpuBudgetController.NO_CHANGE || gpu == null) return;
        Log.i(TAG, "Adaptive pressure: completion="
                + String.format(java.util.Locale.US, "%.2f", completionLatencyMs)
                + " ms, budget=" + String.format(java.util.Locale.US, "%.2f", budgetMs)
                + " ms @ " + budgetFps + " Hz, missed deadlines=" + missedDeadlines
                + ", replaced source frames=" + replacedSourceFrames);
        applyCombinedAdaptiveTier(false, "combined GPU completion/deadline pressure");
    }

    /** Called from the service's main-thread ThermalStatusListener; GL changes stay on the GPU worker. */
    void setThermalStatus(int status) {
        if (closed) return;
        enqueue(() -> {
            int changed = thermalBudget.observeStatus(status, SystemClock.uptimeMillis());
            if (changed != ThermalBudgetController.NO_CHANGE) {
                applyCombinedAdaptiveTier(false, "Android thermal status=" + status + ", thermal tier=" + changed);
            }
            scheduleThermalRecovery();
        });
    }

    private void refreshThermalStatusRecovery() {
        if (closed) return;
        int changed = thermalBudget.refresh(SystemClock.uptimeMillis());
        if (changed != ThermalBudgetController.NO_CHANGE) {
            applyCombinedAdaptiveTier(false, "thermal recovery, tier=" + changed);
        }
        scheduleThermalRecovery();
    }

    private void scheduleThermalRecovery() {
        handler.removeCallbacks(thermalRecovery);
        long delayMs = thermalBudget.millisUntilNextRecovery(SystemClock.uptimeMillis());
        if (delayMs > 0L && !closed) handler.postDelayed(thermalRecovery, delayMs);
    }

    private void applyCombinedAdaptiveTier(boolean force, String reason) {
        int combined = Math.max(gpuBudget.tier(), thermalBudget.tier());
        // SR must shed optional work immediately on a pressure event. A motion
        // grid tier may be clamped or postponed until the next source pair.
        if (gpu != null) gpu.setSpatialSrPressure(gpuBudget.tier(), thermalBudget.tier());
        if (gpu != null) combined = Math.max(gpu.minPreparedAdaptiveTier(),
                Math.min(combined, gpu.maxPreparedAdaptiveTier()));
        if (!force && combined == appliedAdaptiveTier && pendingAdaptiveTier < 0) return;
        if (!force && gpu != null && pacer.hasActivePair()) {
            pendingAdaptiveTier = combined;
            Log.i(TAG, "Adaptive quality tier=" + combined
                    + " queued for the next source-pair boundary: " + reason);
            return;
        }
        pendingAdaptiveTier = -1;
        int selected = gpu != null ? gpu.setAdaptiveTier(combined) : combined;
        appliedAdaptiveTier = selected;
        Log.i(TAG, "Adaptive quality tier=" + selected + " (requested=" + combined
                + ", GPU=" + gpuBudget.tier() + ", thermal=" + thermalBudget.tier()
                + "): " + reason);
    }

    /** Applies a queued density change before the next pair's flow estimate starts. */
    private void applyPendingAdaptiveTierAtBoundary() {
        if (pendingAdaptiveTier < 0 || gpu == null) return;
        if (pacer.hasActivePair() && !pacer.startPair) return;
        int requested = pendingAdaptiveTier;
        pendingAdaptiveTier = -1;
        int selected = gpu.setAdaptiveTier(requested);
        appliedAdaptiveTier = selected;
        Log.i(TAG, "Applied queued motion grid tier=" + selected + " (requested=" + requested + ")");
    }

    private void scheduleGpuFencePoll() {
        if (fencePollPending || closed || gpu == null || !gpu.hasPendingRenderFences()) return;
        fencePollPending = true;
        // Poll often enough to observe completion within a fraction of the output
        // budget, while avoiding a fixed high-frequency wakeup on slower displays.
        long budgetQuarterMs = Math.round(
                AdaptiveBudgetPolicy.frameBudgetMs(effectiveTargetFps()) * 0.25f);
        long pollDelayMs = Math.max(2L, Math.min(4L, budgetQuarterMs));
        handler.postDelayed(fencePoll, pollDelayMs);
    }

    /**
     * Coalesces GPU completion checks across draw ticks, the FPS meter and the
     * independent low-latency fence timer. All callers run on the GPU worker.
     */
    private void pollGpuCompletionNow(boolean resumeWhenReady) {
        if (fencePollPending) {
            handler.removeCallbacks(fencePoll);
            fencePollPending = false;
        }
        pollGpuCompletion(resumeWhenReady);
    }

    /**
     * Shares one non-blocking fence poll between frame ticks, FPS reporting and the
     * bounded completion timer. Only asynchronous polls resume a blocked producer:
     * drawTick checks slot readiness immediately after its own poll.
     */
    private void pollGpuCompletion(boolean resumeWhenReady) {
        fencePollPending = false;
        if (closed || gpu == null) return;
        try {
            boolean renderWasBlocked = !gpu.renderAvailable();
            long fencePollStartedNs = System.nanoTime();
            gpu.pollCompletedRenderFrames(pipelineProfiler);
            pipelineProfiler.recordNs(RenderPipelineProfiler.FENCE_POLL,
                    System.nanoTime() - fencePollStartedNs);
            boolean renderAvailable = gpu.renderAvailable();
            float completionLatencyMs = gpu.takeRenderCompletionLatencyMs();
            pipelineProfiler.recordMillis(RenderPipelineProfiler.GPU_COMPLETION, completionLatencyMs);
            pipelineProfiler.recordPendingFences(gpu.pendingRenderFenceCount());
            pipelineProfiler.recordNs(RenderPipelineProfiler.GPU_PENDING_AGE,
                    gpu.oldestPendingRenderFenceAgeNs(System.nanoTime()));
            long missedDeadlines = pacer.takeMissedOutputDeadlines();
            long replacedSourceFrames = pacer.takeReplacedPendingSourceFrames();
            pipelineProfiler.recordPressure(missedDeadlines, replacedSourceFrames);
            if (!sourceOnlyFallback && (completionLatencyMs > 0f || missedDeadlines > 0L
                    || replacedSourceFrames > 0L)) {
                updateAdaptiveMotionDensity(completionLatencyMs, missedDeadlines, replacedSourceFrames);
            }
            if (resumeWhenReady && renderWasBlocked && renderAvailable
                    && (pacer.hasWork() || repaint)) {
                requestDraw();
            }
            scheduleGpuFencePoll();
        } catch (RuntimeException error) {
            handleFailure(error);
        }
    }

    private boolean present(int previous, int current, float phase, boolean staged) {
        long renderStartedNs = System.nanoTime();
        long frameBudgetNs = SECOND / Math.max(15, effectiveTargetFps());
        int inputRate = captureFps > 0 ? captureFps : 30;
        long inputIntervalNs = SECOND / Math.max(10, inputRate);
        long maxSourceAgeNs = Math.min(250_000_000L, Math.max(120_000_000L, inputIntervalNs * 3L));
        long deadlineNs = renderStartedNs + frameBudgetNs;
        long sourceArrivalNs = gpu.frameArrivalForMetrics(current);
        long oldestSourceNs = Math.min(sourceArrivalNs, gpu.frameArrivalForMetrics(previous));
        if (sourceOnlyFallback) {
            gpu.outputSourceOnly(current, outputWidth, outputHeight, staged);
        } else {
            try {
                // Predicting beyond the newest captured frame creates large silhouette
                // ghosts on camera pans, particles and occlusions. Low-latency mode now
                // changes scheduling only; reconstruction always stays between two real frames.
                gpu.output(previous, current, phase, outputWidth, outputHeight, staged, false,
                        deadlineNs, maxSourceAgeNs);
            } catch (RuntimeException generationFailure) {
                sourceOnlyFallback = true;
                gpu.disableMotionForSession();
                Log.e(TAG, "Interpolation pass failed; switching to safe source-frame output", generationFailure);
                listener.degraded(AppText.get(R.string.interpolation_fell_back_to_source_frames));
                gpu.outputSourceOnly(current, outputWidth, outputHeight, staged);
            }
        }
        pipelineProfiler.recordNs(RenderPipelineProfiler.WARP_SUBMIT, gpu.takeWarpSubmitNs());
        pipelineProfiler.recordNs(RenderPipelineProfiler.RENDER_SUBMIT,
                System.nanoTime() - renderStartedNs);
        int outputKind = gpu.lastOutputKind();
        RenderPipelineProfiler.FallbackCause fallbackCause = gpu.lastFallbackCause();
        // Queue age is measured from the newest contributing captured frame on
        // the app's monotonic clock, not the capture signal or physical display.
        pipelineProfiler.recordFrameSubmission(outputKind);
        if (!staged) {
            if (syntheticExpired(outputKind, deadlineNs, oldestSourceNs, maxSourceAgeNs)) {
                gpu.outputSourceOnly(current, outputWidth, outputHeight, false);
                outputKind = RenderPipelineProfiler.FRAME_FALLBACK;
                fallbackCause = RenderPipelineProfiler.FallbackCause.LATE_OR_STALE;
                pipelineProfiler.recordFrameSubmission(outputKind);
            }
            // Put the fence after eglSwapBuffers so a blocking vsync wait is not
            // misclassified as GPU completion latency.
            long swapStartedNs = System.nanoTime();
            boolean swapped = swapWindow();
            long swapDurationNs = System.nanoTime() - swapStartedNs;
            pipelineProfiler.recordNs(RenderPipelineProfiler.SWAP_CALL, swapDurationNs);
            if (!swapped) { pipelineProfiler.recordSwapFailure(); return false; }
            recordSuccessfulSwap(outputKind, fallbackCause, sourceArrivalNs);
            recordPresentedInterval();
            gpu.frameDrawn(outputKind, pipelineProfiler);
            scheduleGpuFencePoll();
            observeSwapBackpressure(swapDurationNs);
            return true;
        }
        if (stageDirty) pipelineProfiler.recordStageReplacement();
        stagedOutputKind = outputKind;
        stagedFallbackCause = fallbackCause;
        stagedSourceArrivalNs = sourceArrivalNs;
        stagedOldestSourceNs = oldestSourceNs;
        stagedDeadlineNs = deadlineNs;
        stagedMaxSourceAgeNs = maxSourceAgeNs;
        stageDirty = true;
        if (!displayQueued) {
            displayQueued = true;
            choreographer.postFrameCallback(displayFrame);
        }
        return true;
    }

    private static boolean syntheticExpired(int kind, long deadlineNs, long oldestSourceNs,
            long maxSourceAgeNs) {
        return (kind == RenderPipelineProfiler.FRAME_EXPERIMENTAL
                || kind == RenderPipelineProfiler.FRAME_LEGACY)
                && !EngineDeadlineScheduler.presentationStillAdmissible(System.nanoTime(),
                        deadlineNs, oldestSourceNs, maxSourceAgeNs, 1L);
    }

    private void presentLatest() {
        displayQueued = false;
        if (closed || !surfaceActive || suspended || window == null || !stageDirty) return;
        // A staged callback runs independently of drawTick. Do not overwrite an
        // outstanding fence; keep the latest stage and retry on the next display tick.
        if (!gpu.renderAvailable()) {
            scheduleGpuFencePoll();
            displayQueued = true;
            choreographer.postFrameCallback(displayFrame);
            return;
        }
        int outputKind = stagedOutputKind;
        RenderPipelineProfiler.FallbackCause fallbackCause = stagedFallbackCause;
        long sourceArrivalNs = stagedSourceArrivalNs;
        stageDirty = false;
        markGpuBusy();
        try {
            boolean expired = syntheticExpired(outputKind, stagedDeadlineNs,
                    stagedOldestSourceNs, stagedMaxSourceAgeNs);
            if (!expired) {
                long copyStartedNs = System.nanoTime();
                gpu.copyStage();
                pipelineProfiler.recordNs(RenderPipelineProfiler.STAGE_COPY_SUBMIT,
                        System.nanoTime() - copyStartedNs);
                expired = syntheticExpired(outputKind, stagedDeadlineNs,
                        stagedOldestSourceNs, stagedMaxSourceAgeNs);
            }
            if (expired) {
                pipelineProfiler.recordStageDiscard();
                int original = pacer.newestSourceSlot();
                if (original == FramePacer.NONE) return;
                // Read a retained genuine slot, never the source slot of a
                // discarded stage: that slot may already have been replaced.
                gpu.outputSourceOnly(original, outputWidth, outputHeight, false);
                outputKind = RenderPipelineProfiler.FRAME_FALLBACK;
                fallbackCause = RenderPipelineProfiler.FallbackCause.LATE_OR_STALE;
                sourceArrivalNs = gpu.frameArrivalForMetrics(original);
                pipelineProfiler.recordFrameSubmission(outputKind);
            }
            long swapStartedNs = System.nanoTime();
            boolean swapped = swapWindow();
            long swapDurationNs = System.nanoTime() - swapStartedNs;
            pipelineProfiler.recordNs(RenderPipelineProfiler.SWAP_CALL, swapDurationNs);
            if (swapped) {
                recordSuccessfulSwap(outputKind, fallbackCause, sourceArrivalNs);
                recordPresentedInterval();
                // Include the staged presentation copy, but exclude eglSwapBuffers'
                // possible vsync wait from the completion-latency signal.
                gpu.frameDrawn(outputKind, pipelineProfiler);
                scheduleGpuFencePoll();
                observeSwapBackpressure(swapDurationNs);
            } else {
                pipelineProfiler.recordSwapFailure();
            }
        } catch (RuntimeException e) {
            handleFailure(e);
        } finally {
            gpuBusySince = 0;
        }
    }

    private void recordSuccessfulSwap(int kind, RenderPipelineProfiler.FallbackCause cause,
            long sourceArrivalNs) {
        pipelineProfiler.recordFrameSwap(kind);
        long now = System.nanoTime();
        long queueAge = sourceArrivalNs > 0L && now > sourceArrivalNs ? now - sourceArrivalNs : 0L;
        pipelineProfiler.recordNs(RenderPipelineProfiler.CAPTURE_TO_QUEUE, queueAge);
        if (reportFps) {
            beginMeter(now);
            swapWindowMetrics.record(kind, cause, queueAge);
        }
    }

    private void recordPresentedInterval() {
        long presentedAtNs = System.nanoTime();
        if (lastPresentedSwapNs > 0L && presentedAtNs > lastPresentedSwapNs) {
            long intervalNs = presentedAtNs - lastPresentedSwapNs;
            // Keep long gaps too. This is a successful-swap interval, not physical
            // scanout cadence: a long gap can also mean the source was idle.
            pipelineProfiler.recordNs(RenderPipelineProfiler.PRESENT_INTERVAL, intervalNs);
        }
        lastPresentedSwapNs = presentedAtNs;
    }

    /**
     * Switches to Choreographer-paced staging after sustained eglSwapBuffers
     * backpressure. This prevents the timer-driven producer from repeatedly
     * entering a blocked BufferQueue path when the compositor cannot consume
     * buffers at the requested cadence.
     */
    private void observeSwapBackpressure(long swapDurationNs) {
        boolean wasStaging = swapBackpressure.requiresStaging();
        boolean requiresStaging = swapBackpressure.observe(
                swapDurationNs, reportedPeriod, SystemClock.uptimeMillis());
        if (requiresStaging != wasStaging) {
            Log.i(TAG, requiresStaging
                    ? "Swap backpressure detected; switching to display-paced staging"
                    : "Swap backpressure cleared; returning to direct EGL presentation");
            updatePresentationMode(Math.max(1, pacer.factor()));
        }
    }

    private boolean markGpuBusy() {
        if (gpuBusySince != 0) return true;
        gpuBusySince = SystemClock.uptimeMillis();
        return false;
    }

    boolean outputUsable() {
        if (!outputReady || !surfaceActive) return false;
        long now = SystemClock.uptimeMillis(), busy = gpuBusySince, probe = probeSince;
        return sourceFrameUsable
                && (busy == 0 || now - busy < STALL_MILLIS)
                && (probe == 0 || now - probe < STALL_MILLIS);
    }

    private void setOutputReady(boolean ready) {
        if (outputReady == ready) return;
        outputReady = ready;
        listener.outputChanged();
    }

    private boolean swapWindow() {
        if (!surfaceActive || window == null) return false;
        try {
            if (gpu.egl.swap(-1)) {
                contextRecoveryAttempts = 0;
                setOutputReady(true);
                return true;
            }
        } catch (GlContext.EglException error) {
            if (error.isContextLost()) {
                if (recoverEglContext(error)) return false;
                throw error;
            }
            if (!error.isSurfaceLost()) throw error;
            Log.w(TAG, "EGL output surface was lost; waiting for SurfaceHolder recreation", error);
            requestedOutput = null;
            surfaceActive = false;
            detach();
            return false;
        }
        if (window != null && window.isValid()) {
            throw new IllegalStateException(AppText.get(R.string.egl_could_not_present_the_frame));
        }
        requestedOutput = null;
        surfaceActive = false;
        detach();
        return false;
    }

    /**
     * Rebuilds the complete EGL/GL graph after EGL_CONTEXT_LOST. GL object names,
     * SurfaceTexture external textures, shader programs, FBOs and temporal history
     * are context-owned and must not be reused. This method runs only on the GPU
     * HandlerThread, the sole owner of GlVideo and GlContext.
     */
    private boolean recoverEglContext(GlContext.EglException cause) {
        if (!cause.isContextLost() || closed) return false;
        if (++contextRecoveryAttempts > MAX_CONTEXT_RECOVERY_ATTEMPTS) {
            Log.e(TAG, "EGL context recovery limit reached", cause);
            return false;
        }

        Surface desired = requestedOutput;
        if (desired == null && surfaceActive && window != null && window.isValid()) desired = window;
        if (desired != null && !desired.isValid()) desired = null;
        final boolean restoreOutput = surfaceActive && desired != null;
        final int restoreWidth = requestedWidth > 0 ? requestedWidth : outputWidth;
        final int restoreHeight = requestedHeight > 0 ? requestedHeight : outputHeight;
        final float restoreCapacity = requestedMaxRefreshRate > 1f ? requestedMaxRefreshRate : 120f;

        Log.w(TAG, "EGL_CONTEXT_LOST; recreating the complete GPU pipeline (attempt "
                + contextRecoveryAttempts + "/" + MAX_CONTEXT_RECOVERY_ATTEMPTS + ")", cause);
        cancelDraw();
        cancelDisplayFrame();
        handler.removeCallbacks(probePoll);
        handler.removeCallbacks(meter);
        GlVideo lost = gpu;
        gpu = null;
        window = null;
        setOutputReady(false);
        if (lost != null) {
            try {
                lost.close();
            } catch (RuntimeException cleanupError) {
                // EGL_CONTEXT_LOST invalidates the old GL objects; do not use them
                // as a reason to abandon creation of a fresh context.
                Log.w(TAG, "Old context cleanup reported an error after context loss", cleanupError);
            }
        }

        try {
            while (gpu == null) {
                try {
                    boolean useProbe = !demo && !deviceBudget.skipFrameProbe(profile);
                    gpu = new GlVideo(assets, outputMode, false, motionQuality, slotCount, !demo, useProbe);
                    deviceBudget = DeviceRenderBudget.detect(memoryClassMb, lowRamDevice,
                            Runtime.getRuntime().availableProcessors(), gpu.maxTextureSize(), gpu.rendererName());
                    gpu.setDeviceBudget(deviceBudget);
                    gpu.setProcessingMode(motionQuality, profile);
                gpu.setSpatialSrEnabled(spatialSrEnabled);
                    if (experimentalEngineEnabled && !gpu.setExperimentalEngineEnabled(true)) {
                        experimentalEngineEnabled = false;
                        Log.w(TAG, "Motion FG 1.4 could not be enabled; retaining the stable renderer");
                        if (listener != null) listener.degraded(AppText.get(R.string.experimental_engine_unavailable));
                    }
                    int floor = deviceBudget.initialTier(profile);
                    gpuBudget.resetToFloor(floor);
                    thermalBudget.resetToFloor(floor);
                    applyCombinedAdaptiveTier(true, "GPU context recovered");
                } catch (IllegalStateException createError) {
                    if (createError instanceof GlContext.EglException
                            && ((GlContext.EglException) createError).isContextLost()) throw createError;
                    useFallback(createError);
                }
            }
            gpu.setSdrWhite(sdrWhite);

            // A new GlVideo owns a new SurfaceTexture and input Surface. Re-submit
            // that Surface to MediaProjection so the VirtualDisplay never writes to
            // the external texture from the destroyed context.
            if (sourceWidth > 0 && sourceHeight > 0) {
                configureSource();
            } else if (!demo) {
                listenToInput();
            }

            if (restoreOutput && desired.isValid()) {
                try {
                    gpu.egl.attach(desired);
                    window = desired;
                    outputWidth = restoreWidth;
                    outputHeight = restoreHeight;
                    capacity = restoreCapacity;
                    updateDisplayPeriod(requestedRefreshRate);
                    pacer.setAdaptive(adaptive, effectiveTargetFps());
                    // Re-apply the user's VSync choice; a fresh context must not silently
                    // drop back to interval 0 while "Force VSync" is still enabled.
                    updateSwapMode();
                    refreshHint();
                } catch (GlContext.EglException surfaceError) {
                    if (!surfaceError.isSurfaceLost()) throw surfaceError;
                    Log.w(TAG, "Output Surface was lost during EGL recovery; waiting for a new holder callback", surfaceError);
                    try {
                        gpu.egl.detach();
                    } catch (GlContext.EglException detachError) {
                        if (!detachError.isSurfaceLost()) throw detachError;
                    }
                    requestedOutput = null;
                    surfaceActive = false;
                    window = null;
                    outputWidth = outputHeight = 0;
                    capacity = 0f;
                    swapIntervalFree = stageFree = false;
                }
            } else {
                requestedOutput = null;
                surfaceActive = false;
                window = null;
                outputWidth = outputHeight = 0;
                capacity = 0f;
                swapIntervalFree = stageFree = false;
            }

            restartStream();
            listener.rates(0, 0);
            if (surfaceActive && window != null && outputWidth > 0 && outputHeight > 0) requestDraw();
            Log.i(TAG, "EGL context and GL resources recreated; temporal history was reset");
            return true;
        } catch (IOException | RuntimeException recoveryError) {
            Log.e(TAG, "Could not recover the EGL context", recoveryError);
            if (gpu != null) {
                try {
                    gpu.close();
                } catch (RuntimeException cleanupError) {
                    recoveryError.addSuppressed(cleanupError);
                }
            }
            gpu = null;
            window = null;
            outputWidth = outputHeight = 0;
            return false;
        }
    }

    private void handleFailure(Exception error) {
        if (error instanceof GlContext.EglException
                && recoverEglContext((GlContext.EglException) error)) return;
        fail(error);
    }

    private void offerDemo(long now) throws IOException {
        if (demoStart == 0) demoStart = demoNext = now;
        if (now + 1_000_000L < demoNext) return;
        int slot = pacer.captureSlot(slotCount);
        if (slot == FramePacer.NONE) return;
        gpu.demo(slot, (demoNext - demoStart) / (float) SECOND);
        accept(slot, demoNext, System.nanoTime());
        demoNext += DEMO_INTERVAL;
        if (demoNext < now - DEMO_INTERVAL) demoNext = now + DEMO_INTERVAL;
    }

    private void restartStream() {
        if (statsStart != 0 || inputFrames != 0 || outputFrames != 0) listener.rates(0, 0);
        cancelDraw();
        cancelDisplayFrame();
        pacer.reset();
        probing = inputQueued = pendingPoll = false;
        probeSince = 0;
        lastColor = null;
        if (gpu != null) {
            gpu.discardProbe();
            gpu.resetSpatialHistory();
        }
        handler.removeCallbacks(meter);
        handler.removeCallbacks(probePoll);
        candidateTime = lastLatched = 0;
        lastAdaptiveVsyncNs = lastPresentedSwapNs = 0L;
        sourceFrameUsable = false;
        demoStart = demoNext = statsStart = 0;
        inputFrames = outputFrames = 0;
        swapWindowMetrics.reset();
        listener.swapMetrics(null);
        blackInput = false;
        setOutputReady(false);
        repaint = false;
    }

    private void detach() {
        if (gpu != null) {
            gpu.discardStage();
            gpu.egl.detach();
        }
        window = null;
        outputWidth = outputHeight = 0;
        restartStream();
    }

    // Isolate the API-31-only Surface overload from the API-30 runtime verifier.
    private static final class Api31 {
        static void setFrameRate(Surface surface, float rate) {
            surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
        }
    }

    private interface Task {
        void run() throws IOException;
    }

    private void enqueue(Task task) {
        if (closed) return;
        handler.post(() -> {
            if (closed) return;
            try {
                task.run();
            } catch (IOException | RuntimeException e) {
                handleFailure(e);
            }
        });
    }

    private void fail(Exception e) {
        Log.e(TAG, "GPU pipeline failed", e);
        listener.failed(e.getMessage() == null ? AppText.get(R.string.gpu_error) : e.getMessage());
        close();
    }

    void close() {
        if (closed) return;
        surfaceActive = false;
        requestedOutput = null;
        closed = true;
        boolean accepted = handler.post(() -> {
            try {
                handler.removeCallbacksAndMessages(null);
                cancelDraw();
                cancelDisplayFrame();
                closePerformanceHintSession();
                if (gpu != null) gpu.close();
            } catch (RuntimeException error) {
                // A lost EGL context can make individual GL deletes fail. Still
                // terminate the worker so the app cannot retain a dead GPU thread.
                Log.e(TAG, "GPU cleanup failed while closing MotionEngine", error);
            } finally {
                gpu = null;
                window = null;
                sourceReady = null;
                worker.quitSafely();
            }
        });
        if (!accepted) {
            // The worker normally remains alive until this cleanup runnable runs.
            // Rejection means its looper has already stopped; there is no safe
            // caller-thread fallback for EGL/GL destruction.
            Log.w(TAG, "GPU worker already stopped before MotionEngine cleanup was queued");
        }
    }
}
