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

Android system UI remains owned by Android. The quick panel uses the accessibility global action to open notifications. Window-state/window-change events are debounced before inspecting accessibility windows; active System UI panels (including OEM volume dialogs and notification shade) temporarily hide the generated EGL layer and compact Motion FG controls. The app-owned child SurfaceControl is alpha-hidden directly because it is not the SurfaceView's own buffer. This is compositor visibility only: MediaProjection, the EGL surface and the GPU worker stay active. Only explicit original-frame comparison suspends the renderer.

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

Adaptive mode is driven by display-vsync callbacks through `Choreographer`, while
fixed-multiplier mode retains its timer-driven scheduler. The target period gates
which display callbacks produce output, so 30→60 and 15→60 targets are aligned to
the active display refresh instead of depending on millisecond Handler wakeups.

The adaptive scheduler carries a content clock (`FramePacer.contentTime`) alongside
the output deadline:

- a late vsync may skip expired output deadlines, but it does not jump the source
  content clock over interpolation phases; each accepted output advances content by
  exactly one target period, while missed display slots remain separate pressure telemetry;
- the content instant and next output deadline are staged together and committed only
  after the renderer accepts the frame; a failed submission retries without consuming
  the next output deadline;
- the source interval selects the interpolation phase, so capture-arrival jitter does
  not re-anchor the timeline on every frame;
- when no newer capture exists the newest genuine frame is held and the content clock
  pauses, while display-vsync pacing remains stable;
- an interval with a non-positive span or a capture-clock discontinuity is shown as a
  genuine frame rather than synthesised across the gap.

Fixed-multiplier mode keeps its original pair/phase scheduler; only the adaptive
branch uses the content clock.

## Frame-generation limitations

The input is a completed image from MediaProjection, not game-engine data. Motion FG cannot access per-object motion vectors, depth, camera matrices, or temporal jitter. Static HUD text over moving backgrounds, particles, transparency, blur, disocclusion and scene transitions can therefore remain difficult. Confidence-aware nearest-frame fallback reduces some failures but cannot prove artifact-free interpolation.

M5.10 uses one screen-space HUD structure guard from both bidirectional interpolation and predictive reconstruction. It preserves stable same-coordinate pixels, and evaluates all eight neighbours in a 3×3 source-pixel window for changing UI. Translucent boundaries also need consistent Sobel-like gradient orientation and magnitude. Animated UI is selected from the nearer real capture rather than cross-faded. This reduces duplicate glyphs but may step fast UI animation. MediaProjection returns a flattened image; separate UI/game layers, depth and engine motion vectors are unavailable, so perfect segmentation is impossible.

## Quality policy

`EngineQualityPolicy` is the single source of truth for the two public processing profiles. `GlVideo` uses it for GPU-memory preflight, warm-up and realtime dispatch, and `EngineGpuFramePipeline` validates it before every submission. Native requests five pyramid levels, a 16-pixel full-resolution tile, 64-pixel base displacement, 8/4 coarse/refinement radii and a 5×5 photometric patch. Performance requests three levels, a 32-pixel tile, 32-pixel displacement, 4/2 radii and a 3×3 patch. Both stay within the shader's fixed 17×17 search loop and 5×5 patch limit. The memory planner may reduce levels or coarsen the tile when a device budget is lower; the measured deadline gate still decides whether a generated frame may be presented.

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
