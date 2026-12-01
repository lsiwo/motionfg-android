# MotionFG Hybrid Engine — design 0.1 (Low-FPS first)

Status: design baseline only. This document does not claim that a new renderer, shader, or APK has been implemented.

## Product decision

Build a new, selectable frame-generation backend alongside the current renderer. The current backend remains the default and is not modified by this milestone. The first target is stable interpolation when the captured source cadence is 20–30 FPS on POCO F4 GT (Snapdragon 8 Gen 1 / Adreno 730).

The engine consumes flattened MediaProjection frames. It does not have game-engine depth, object motion vectors, camera matrices, or access to the game's internal render graph. It must not be described as DLSS or as neural frame generation.

## Proposed pipeline

```
MediaProjection frame + monotonic capture timestamp
        |
        v
Input normalizer (crop, colour space, size, timestamp validation)
        |
        +--> scene-cut / discontinuity detector
        |
        v
Low-FPS motion pyramid
  - luma-first coarse-to-fine estimation
  - bounded search at coarse levels
  - confidence and forward/backward consistency
  - edge-aware refinement only where useful
        |
        v
Occlusion + disocclusion classifier
  - forward/backward disagreement
  - uncovered-region detection
  - HUD / stable-overlay protection
        |
        v
Phase-aware reconstruction
  - bidirectional warp for reliable regions
  - nearer-source fallback for uncertain regions
  - edge-aware hole fill with strict spatial bounds
  - no synthesis across scene cuts or timestamp gaps
        |
        v
Temporal stabilizer + output scheduler
        |
        v
Existing EGL presentation surface (integration only after parity tests)
```

## Low-FPS operating policy

The engine must optimize for *deadline success and temporal stability*, not maximum algorithm complexity.

- At 20–30 source FPS: use a 3-level luma pyramid; estimate motion coarsely first; refine only tiles whose confidence or residual requires it.
- At 10–20 source FPS: reduce search radius and refinement work, increase conservative fallback in uncertain/occluded regions, and avoid spending the entire output deadline on a visually risky synthetic frame.
- Below 10 source FPS or after a timestamp discontinuity: prefer a real captured frame/hold policy over inventing motion across a long gap.
- When GPU budget is exceeded: skip optional refinement passes before delaying presentation. Never block the capture/latch path waiting for analysis.
- Do not claim that interpolation creates new temporal information. Long gaps, disocclusion, particles, transparency, motion blur, and animated HUD remain fundamentally ambiguous from flattened frames.

## Core modules

1. `HybridInput`: validates timestamps, dimensions, crop and colour metadata.
2. `MotionPyramid`: multi-scale luma motion estimation with bounded per-level work.
3. `FlowConfidence`: forward/backward consistency, photometric residual and local texture confidence.
4. `OcclusionMap`: identifies disocclusion and uncertain warp regions.
5. `HybridReconstructor`: phase-aware bidirectional warp and conservative fallback.
6. `TemporalGuard`: scene-cut, HUD and temporal-stability protection.
7. `DeadlineController`: per-frame GPU budget and optional-pass shedding.
8. `HybridTelemetry`: per-stage GPU time, input interval, deadline misses, fallback ratio and confidence distribution.

## GPU implementation strategy

- Preserve the existing GLES/EGL context and presentation path initially to avoid introducing a second context or extra frame copies.
- Prototype new passes as isolated GLES shaders and benchmark them on the target Adreno driver.
- Evaluate Vulkan Compute only after the GLES prototype has stage-level measurements showing a concrete bottleneck. A Vulkan port is not automatically faster and can add synchronization, interop and memory-copy costs.
- Reuse textures/buffers; avoid synchronous readbacks and `glFinish` in the frame path.
- Keep shader precision and texture formats explicit; validate on actual Adreno 730 hardware before enabling by default.

## Acceptance criteria for the first implementation

- Old renderer remains selectable and unchanged.
- New engine is behind an explicit experimental feature flag.
- No cross-scene or cross-discontinuity interpolation.
- Every stage has bounded work and reports timing.
- When the deadline is missed, optional passes are shed and a safe real-frame fallback is used.
- Host-side deterministic tests cover static scenes, translation, large motion, occlusion, scene cuts, duplicate frames, jittered timestamps and missing frames.
- Device comparison uses the same scene, capture resolution, refresh rate and thermal starting conditions. Report p50/p95/p99 frame interval and stage time, not only average FPS.
- No performance claim until a physical-device A/B run is recorded.

## Milestones

- H0 — this architecture and test contract.
- H1 — standalone deterministic reference implementation and synthetic test sequences.
- H2 — GLES motion-pyramid prototype, not yet connected to live capture.
- H3 — confidence/occlusion maps and reconstruction prototype.
- H4 — deadline controller and telemetry.
- H5 — opt-in integration behind the renderer selector.
- H6 — POCO F4 GT A/B validation and tuning.

## Safety and scope

Root is not required for the image algorithm. Magisk may later supply optional read-only device telemetry and carefully scoped scheduling hints for MotionFG's own worker. Do not change thermal limits, disable thermal management, force undocumented clocks, or modify game processes. Root cannot grant access to private game motion vectors or depth buffers.

## Current implementation state

Only the design baseline is specified here. The existing `flow.frag` and `interpolate.frag` are part of the current renderer; they are not yet replaced by this proposed pipeline. No APK is produced by this document-only milestone.
