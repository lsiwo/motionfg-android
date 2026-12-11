# DLSS Input / Output Contract Matrix

Версия: 0.2  
Дата: 6 декабря 2026 года

Матрица фиксирует публичные интеграционные требования и отдельно показывает, какие поля существуют в текущем MotionFG MediaProjection path. Она не описывает закрытый tensor-level интерфейс моделей NVIDIA.

## 1. Контракт подсистем DLSS

| Feature | Input resources / metadata | Temporal / lifetime contract | Output | Доказательность |
|---|---|---|---|---|
| DLSS Super Resolution | Render-resolution input color; final-resolution output; depth; motion vectors; per-frame camera constants; `mvecScale`; pixel-space jitter offset; optional 1×1 exposure resource or auto-exposure; HDR/color metadata | Frame/viewport association; camera reset for scene/view/camera jumps; resources tagged with valid extents and correct lifecycle; inputs must describe the same render frame | High-resolution reconstructed color | CONFIRMED: Streamline SR Programming Guide v2.14.16 + official checklist |
| DLAA | SR-type input set at native output resolution; motion/depth/camera temporal metadata | Same history/reset correctness concerns as SR | Native-resolution AI anti-aliased image | CONFIRMED: NVIDIA DLSS overview; details inherited from SR integration |
| Frame Generation | Backbuffer; depth; dense camera + dynamic-object motion vectors; optional Hudless scene color; UI Alpha (preferred) or UI Color+Alpha; optional bidirectional distortion field | Frame-indexed resources/constants must agree; Hudless and UI resources match backbuffer geometry/color contract; tagged resources remain valid through declared use/Present; capability/state queries before exposing optional controls | One or more generated display frames and original application frame | CONFIRMED: Streamline DLSS-G Programming Guide v2.14.16 |
| Multi Frame Generation | FG inputs + configured frames-to-generate count + capability/state query | Supported count depends on hardware/configuration; presentation cadence and display target matter | Multiple intermediate frames per application-rendered frame | CONFIRMED: Streamline guide; current DLSS 4.5 page describes up to 5 generated frames on supported RTX 50 Series |
| Dynamic MFG | FG inputs + dynamic mode + target frame rate/refresh policy; compatibility query | Dynamic multiplier changes with scene/performance and display goal; compatible limiter/presentation path required | Dynamically selected generated-frame count | CONFIRMED: Streamline FG guide and DLSS 4.5 page |
| Reflex Low Latency | Game-side CPU/GPU submission and frame markers/latency integration; not merely a color texture | Coordinates application CPU scheduling and GPU work just-in-time; cannot be reconstructed from a screenshot alone | Lower queueing/back-pressure and latency metrics | CONFIRMED: NVIDIA Reflex developer page |
| Ray Reconstruction | Ray-traced scene/sample context; exact public resource contract not fully established by sources in this dossier | Renderer-specific ray-tracing pipeline and denoising history | Denoised/reconstructed ray-traced image samples | CONFIRMED only at product-level; exact resources remain OPEN |

## 2. Unit and semantic details

### Motion vectors

- **CONFIRMED:** Streamline SR guide v2.14.16 specifies `mvecScale = {1/renderWidth, 1/renderHeight}` for pixel-space vectors and `{1,1}` for normalized [-1,1] vectors. This scale contract does not by itself define a universal sign/direction convention for every engine/API path.
- **CONFIRMED:** Streamline FG guide requires dense vectors with both camera and dynamic object motion.
- **CONFIRMED:** jitter offsets are provided in pixel space; camera matrices supplied through the SR contract must not already include the jitter offset.
- **OPEN:** sign/direction conventions must be checked against the exact SDK version and renderer integration; do not assume one convention for all pipelines without a round-trip test.
- **MotionFG internal contract:** the existing engine shader documents RG as previous-to-current displacement in pixels of the corresponding pyramid level, B as confidence and A as normalized photometric error. This is a MotionFG contract, not NVIDIA's.

### Depth

- **CONFIRMED:** FG depth must correspond to the same depth data used to produce motion vectors; depth-related constants such as inverted-depth state must be correct.
- **OPEN:** the exact internal depth usage and model feature representation are not public in these guides.
- **MotionFG:** no game depth is available from the active MediaProjection image path.

### Jitter / camera constants

- **CONFIRMED:** matrices and motion scale are per-frame constants; the Streamline SR guide says matrices should not contain jitter offsets and jitter offsets are expressed in pixel units.
- **CONFIRMED:** camera reset signalling is required on scene/view changes and camera jumps according to the official integration checklist.
- **MotionFG:** no camera matrices or engine jitter sequence are available. Scene-cut/clock discontinuity handling is not a substitute for exact camera reset metadata.

### Exposure and color

- **CONFIRMED:** Streamline SR v2.14.16 accepts a 1×1 exposure resource. If the exposure resource is omitted or `useAutoExposure` is true, the guide specifies auto-exposure mode. This is a public input contract; the closed internal estimator is not described.
- **CONFIRMED:** FG Hudless color should match the backbuffer's color space and post-processing effects. UI Alpha is the preferred UI input; UI Color+Alpha is an alternative with the documented blend/premultiplication convention. Resource dimensions must agree with the backbuffer.
- **MotionFG:** source captures are normalized by the current GL color path; current reconstruction handles SDR sRGB and HDR PQ working-color comparisons. This is not equivalent to knowing the game's pre-tone-map scene color or exposure value.

## 3. MotionFG MediaProjection contract (observed in source, not a DLSS contract)

| Field | Current source | Availability | Important limitation |
|---|---|---|---|
| Color input | Captured SurfaceTexture external-OES image copied into owned color slots | Available | Already composited image, post-game UI and effects may be flattened |
| Capture timestamp | SurfaceTexture/frame timestamp and arrival-time tracking in engine/scheduler | Available | Not game simulation time or true rendered-frame timestamp for all apps |
| Source geometry | CaptureGeometry and capture resolution | Available | No engine viewport/camera projection |
| Luma | GPU luma extraction and pyramid | Derived | No original HDR/radiance samples |
| Motion | Tile-based coarse-to-fine matching, separately built A→B and B→A | Derived | Not object motion vectors; ambiguous in flat/blurred/repeated regions |
| Flow confidence | Texture variance, best/second-best matching uniqueness, photometric confidence | Derived | Heuristic confidence, not calibrated ML uncertainty |
| Forward/backward consistency | Flow residual and minimum direction confidence | Derived | Screen-space consistency cannot recover true geometry |
| Occlusion proxy | Flow consistency + motion-compensated color disagreement | Derived | Does not know which object is in front |
| HUD/UI | Screen-space structure guard and nearest-frame selection for animated UI | Heuristic | No independent UI alpha or hudless buffer |
| Depth | None | Unavailable | No per-pixel geometry |
| Camera matrices / jitter | None | Unavailable | No exact camera reprojection |
| Exposure metadata | No game exposure buffer | Unavailable | Sudden exposure shifts can resemble motion |
| Presentation timing | FramePacer content clock, output deadline, Choreographer in adaptive mode | Available | Controls only MotionFG output, not game or SurfaceFlinger internal queues |
| GPU cost | Async timer queries where supported; aggregate sync-fence fallback; rolling cost model | Available | Driver-dependent and needs per-device measurements |

## 4. Resource lifecycle contract for MotionFG

1. MediaProjection consent and session lifecycle remain owned by CaptureService.
2. One projection session feeds one VirtualDisplay; resize/change-surface uses the existing VirtualDisplay lifecycle.
3. MotionEngine owns EGL/GL objects on its worker thread; all GL resources are bound to the context generation that created them.
4. Capture textures and shared shader/state objects are caller-owned by the pipeline coordinator; pipeline resources are released on the same GL context.
5. Timer queries/fences are polled asynchronously; realtime path must not use a blocking CPU readback or unbounded wait.
6. On EGL context loss, do not issue deletes to invalid GL object IDs; invalidate generation-bound resources and reconstruct on a new context.
7. If frame timestamps, geometry, pair identity or source age are invalid, synthetic output must be rejected and genuine source output used.

## 5. Contract changes required before any future SDK/plugin path

The SDK-facing contract must specify, per viewport and frame:
- source and output dimensions, extents and pixel formats;
- color primaries, transfer function, range, HDR metadata and pre/post-tone-map position;
- depth format, convention, inversion, near/far and validity;
- motion-vector direction, coordinate origin, units, scale, jitter inclusion and camera/object coverage;
- current/previous frame IDs and timestamps;
- camera matrices and jitter sample;
- exposure and scene-reset flags;
- hudless scene, UI alpha/color and blend convention;
- resource acquisition/release, GPU fence ownership and validity deadline;
- optional model/backend capability and memory-budget response.

Без этих полей plugin path не имеет однозначного input/output contract и не должен рекламироваться как точная engine integration.


### FG presentation-state contract

- **CONFIRMED — Streamline DLSS-G v2.14.16:** query `bIsVsyncSupportAvailable` before exposing a DLSS-G VSync toggle; do not assume the capability exists on every runtime/device.
- **CONFIRMED — Streamline DLSS-G v2.14.16:** disable FG during pause, loading, menus or when the application is not producing game frames. This is a Windows Streamline integration rule; it does not grant Android MediaProjection code control over a game's internal presentation queue.
- **MotionFG implication — INFERRED:** its UI may present only the actual supported local synchronization state. App-side pacing is not NVIDIA Reflex and cannot change the game's render submission cadence.
