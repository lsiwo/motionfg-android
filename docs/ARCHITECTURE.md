# Motion FG architecture

## Runtime overview

```text
Android app picker / MediaProjection consent
                 |
                 v
      CaptureService (foreground)
                 |
       VirtualDisplay / Surface
                 |
                 v
      MotionEngine (GPU worker)
        |              |
        |              +--> FramePacer / output deadlines
        |
        +--> OpenGL ES motion estimation
               |-- multi-scale matching
               |-- forward/backward confidence
               |-- scene-cut / occlusion guards
               |-- screen-space HUD protection
               |-- temporal interpolation
               |-- linear output sampling
                 |
                 v
        EGL output SurfaceView
                 |
                 v
        AccessibilityService overlay
```

## Ownership and threading

- `CaptureService` owns the MediaProjection session, `VirtualDisplay`, foreground notification, capture lifecycle state and persisted settings.
- `MotionEngine` owns EGL/GL resources and runs render work on its dedicated handler thread. UI changes are coalesced before being applied on that worker.
- `MotionOverlay` is an `AccessibilityService`. It owns only the presentation window, compact FG bubble, quick-settings panel, display listeners and window-visibility policy.
- Compose screens in `app/kotlin` are the main app UI. `Ui.java` contains the compact in-game controls used by the overlay.

## Live settings path

1. A control in `MotionOverlay` constructs a new immutable `RenderSettings` snapshot.
2. Its `ProfileChange` callback updates `CaptureService` preferences and the active render engine.
3. `MotionEngine.setLiveSettings()` coalesces rapid changes and applies them on the GPU worker.
4. `CaptureService` posts the effective settings snapshot back to the active overlay. Normal changes update panel state without rebuilding the window; HDR/canvas resource-layout changes are deferred to the next session and may rebuild the panel to show the effective values.

The overlay `SurfaceView` must remain attached while capture is active. Hiding it by setting `INVISIBLE` can destroy its EGL surface on some Android versions. The implementation uses a 1×1 surface while no processed output is ready, and expands it only after a successful swap.

## Overlay and Android System UI

The presentation window is a non-touchable `TYPE_ACCESSIBILITY_OVERLAY`; it is not intended to intercept game input. The draggable bubble and quick-settings panel are separate, compact touchable accessibility windows. They are non-focusable and non-touch-modal, so touches outside their bounds are left to the game or system UI. Bubble placement respects display cutout and system-bar insets.

Android system UI remains owned by Android. The quick panel uses the accessibility global action to open notifications. Accessibility window-change events are coalesced before querying system-window metadata. Large system windows suspend rendering while they cover the game; small controls such as the volume panel are expected to remain above the app without being treated as a full-screen shade.

## Capture path and output cadence

A captured frame now reaches the scheduler on the same worker pass that latches it:

```text
SurfaceTexture.onFrameAvailable
  -> MotionEngine.consumeInput (GPU worker)
       -> GlVideo.latch          (updateTexImage + crop transform)
       -> GlVideo.capture        (external texture -> colour slot)
       -> FramePacer.submit      (scheduler owns the frame)
       -> GlVideo.submitProbe    (async: black / unchanged classification)
       -> GlVideo.prefetchLuma   (motion-analysis pyramid for this slot)
```

`GlVideo.pollProbe()` is advisory. A pending or unfinished `GL_ANY_SAMPLES_PASSED`
query must never delay the latch/capture path: waiting for that verdict previously
cost a whole capture interval, so reconstructed output was built from content two
source frames old before it was presented. `BLACK` still restarts an unusable
stream, and only one signature pass is in flight at a time.

Adaptive mode is driven by a carried content clock (`FramePacer.contentTime`), not
by the instant a capture happened to be consumed:

- the presented source instant advances by exactly one target period per frame that
  actually reached the display (`presented()`); a dropped submission repeats its
  instant instead of skipping content;
- the clock selects the source interval, so a capture consumed one timer tick late
  does not lose an output phase;
- a fractional remainder carries into the next pair, which keeps awkward source and
  target ratios free of accumulated duplicate or skipped phases;
- when no newer capture exists the newest genuine frame is held and the clock pauses,
  so a stalled source cannot accumulate unbounded presentation delay;
- an interval with a non-positive span or a capture-clock discontinuity is shown as a
  genuine frame rather than synthesised across the gap.

Fixed-multiplier mode keeps its original pair/phase scheduler; only the adaptive
branch uses the content clock.

## Frame-generation limitations

The input is a completed image from MediaProjection, not game-engine data. Motion FG cannot access per-object motion vectors, depth, camera matrices, or temporal jitter. Static HUD text over moving backgrounds, particles, transparency, blur, disocclusion and scene transitions can therefore remain difficult. Confidence-aware nearest-frame fallback reduces some failures but cannot prove artifact-free interpolation.

M5.10 uses one screen-space HUD structure guard from both bidirectional interpolation and predictive reconstruction. It preserves stable same-coordinate pixels, and evaluates all eight neighbours in a 3×3 source-pixel window for changing UI. Translucent boundaries also need consistent Sobel-like gradient orientation and magnitude. Animated UI is selected from the nearer real capture rather than cross-faded. This reduces duplicate glyphs but may step fast UI animation. MediaProjection returns a flattened image; separate UI/game layers, depth and engine motion vectors are unavailable, so perfect segmentation is impossible.

## Output sampling

The active renderer contains no vendor-specific spatial upscaler, temporal upscale history, or sharpening pass. Captured and interpolated frames are presented with one ordinary GLES `GL_LINEAR` sample to match the output surface dimensions. Capture profiles control only the input buffer resolution and motion-analysis workload. This deliberately avoids extra reconstruction passes that can soften, ring, or destabilize HUD pixels; it also means the renderer does not restore detail lost by a reduced capture profile.

The displayed output rate is bounded by GPU throughput, Android composition and the physical display mode. The FPS counter is not a panel scan-out measurement. PerformanceHintManager is advisory and does not set GPU clocks.

## Source layout

The project intentionally uses its established source layout:

- `app/java` — Java runtime, capture, overlay, renderer and export code.
- `app/kotlin` — Compose activities and screens.
- `app/res` — Android resources.
- `app/assets` — shaders and rendering assets.
- `legacy` and `tools` — parity/build tooling retained for regression verification.
- `tests` — host-side Java/Python smoke tests.
- `THIRD_PARTY_NOTICES.md` — disclosure for external dependencies; no vendor upscaler implementation is shipped in the runtime.
