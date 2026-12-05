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

## Presentation and latency
FG is not merely an image-space interpolation shader. It participates in frame pacing/present scheduling. Streamline Windows FG integration has explicit Windows/HWS and swapchain requirements [S04]. Those requirements are not directly portable to Android MediaProjection.

## UI/HUD
When engine layers exist, a separate HUD-less scene and UI alpha/color can permit UI recomposition. Flattened MediaProjection frames do not expose those layers. MotionFG may use heuristics to protect screen-space text/UI but cannot claim exact UI decomposition.

## MotionFG rule
First milestone remains one intermediate frame (2×) only when measured deadline/confidence budgets allow. Never queue stale generated frames ahead of a newer real frame. 3×/4× are later gates, not assumptions. No production renderer changes in this research step.
