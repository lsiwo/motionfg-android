# DLSS Frame Generation / MFG / Dynamic MFG

Версия 0.1 · 2026-12-06

## Functional model
CONFIRMED: NVIDIA defines Frame Generation as inferring frames from rendered frames produced by a game engine/rendering pipeline. Streamline coordinates frame generation with the renderer's presentation path; the guide requires resources to be tagged before present [S04].

The public FG integration checklist includes depth, motion vectors and HUD-less color. The guide also documents separate UI resources/recomposition, frame-index matching, resource lifetime through presentation, pause/menu handling, motion-blur considerations and presentation synchronization [S04].

## Input and output concepts
- Rendered backbuffer/color for the current game frame.
- Depth and dense motion vectors covering camera and dynamic-object motion.
- HUD-less scene color and UI alpha or UI color+alpha when separate UI recomposition is used.
- Per-frame constants, frame index, resource extents and lifecycle.
- Output is generated display frame(s) coordinated with original-frame presentation.

Exact required/optional tags and format requirements are version-dependent. Use pinned v2.14.16 guide and headers, not this summary, as normative contract.

## MFG and Dynamic MFG
CONFIRMED: NVIDIA product page states up to five generated frames per rendered frame for supported GeForce RTX 50 Series and RTX PRO Blackwell Generation GPUs with fifth-generation Tensor Cores [S01]. This is up to 6× output cadence relative to rendered frames, not 6× engine simulation/rendering and not an Android capability promise.

CONFIRMED: DLSS 4.5 announcement introduced Dynamic MFG [S08]. Supported multiplier depends on hardware, display, driver and integration state. Do not infer universal multiplier availability.

## Exact v2.14.16 integration details

- The guide defines Final Color as intercepted automatically through the Streamline swapchain API; Depth and Motion Vectors are tagged renderer inputs.
- HUD-less buffer must contain the full viewable scene without HUD/UI, and must match the backbuffer color space and post-processing. UI can be supplied as single-channel UI Alpha (preferred for performance) or UI Color+Alpha. If both are tagged, UI Alpha is used. UI color must be premultiplied; the documented composition is FinalColor = UI + (1 - UIAlpha) × Hudless.
- Tagged resources are consumed at Present. Start with eValidUntilPresent and shorten lifecycle only when resource content/lifetime requires it; dynamic-resolution resources need explicit extents. Invalid/stale tags should be nulled while loading, paused or in menus.
- Optional bidirectional distortion field is for strong post-process distortion; when used, MVs/depth are undistorted while FinalColor is distorted. It is not a universal required input.
- The v2.14.16 header documents generated-frame count mapping: 2× multiplier = 1 generated frame, 3× = 2, 4× = 3. The requested count cannot exceed DLSSGState.numFramesToGenerateMax. Query state/capabilities rather than assuming a multiplier.
- The same header exposes Dynamic mode, actual presentation counts and VSync support state. The guide requires checking VSync support before exposing a VSync control.
- The Streamline guide's Windows FG integration requires Windows 10 20H1+ and Hardware-accelerated GPU Scheduling. It intercepts/coordinates the present path. These requirements confirm that this Windows integration cannot simply be embedded in Android MediaProjection.

## Presentation and latency
FG is not merely an image-space interpolation shader. It participates in frame pacing/present scheduling. Streamline Windows FG integration has explicit Windows/HWS and swapchain requirements [S04]. Those requirements are not directly portable to Android MediaProjection.

## UI/HUD
When engine layers exist, a separate HUD-less scene and UI alpha/color can permit UI recomposition. Flattened MediaProjection frames do not expose those layers. MotionFG may use heuristics to protect screen-space text/UI but cannot claim exact UI decomposition.

## MotionFG rule
First milestone remains one intermediate frame (2×) only when measured deadline/confidence budgets allow. Never queue stale generated frames ahead of a newer real frame. 3×/4× are later gates, not assumptions. No production renderer changes in this research step.


## DLSS 4 technical report — neural work partition (2026-12-08)

CONFIRMED [S22], sections 2.1–2.2: NVIDIA describes a pair-dependent neural stage whose result is reused, followed by a smaller stage evaluated separately for each generated phase. The report identifies learned motion estimation, imperfect geometry vectors on reflections/UI/particles, and hardware flip metering as important aspects of the system. The complete tensor graph, weights and exact feature formats remain undisclosed.

Independent design consequence: represent pair analysis as immutable frame-pair state and synthesize at timestamp-derived phases without feeding generated outputs back as original inputs. If a pair cannot meet its deadline, show the original. Use independent per-phase admission. Treat flow confidence, appearance changes and UI ambiguity as distinct evidence; do not pretend screen-derived motion is engine geometry. Android has no equivalent guarantee of Blackwell display scheduling.

MotionFG already has a pair/phase separation in EngineNeuralFgFrameReference.Pair and native batch research. The current grayscale model is a fusion predictor, not a learned replacement for dense matching; do not mark the DLSS 4 neural motion stage implemented. Next functional gap is a learned, independently trained motion representation shared across phases, with a deployment-authorized model and a real RGB renderer consumer. No imported weights or private tensor layout.
