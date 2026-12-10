# Production SR shader GPU probe

## Purpose

Validate the actual SDR spatial-SR shader assets used by GlVideo, rather than treating an independently assembled reference shader as proof of production shader behavior.

## Scope

- Load the production color.glsl functions and the exact assets engine_sr_block.frag, engine_sr_resolve.frag, engine_sr_scene.frag, and engine_sr_temporal.frag.
- Link all four assets in an isolated GLES 3.0 context.
- Execute the production block and resolve passes at scale ×2 on 15 synthetic sRGB cases: five source geometries (1×1, 5×3, 7×5, 16×12, 31×19) × three deterministic RGB patterns.
- Decode input sRGB to linear RGB, evaluate EngineSpatialSrReference, encode the reference result back to sRGB, and compare the GPU readback. The acceptance guard is at most one 8-bit code value per RGB channel; alpha must remain 255.
- The probe is test-only, offscreen, and does not change GlVideo, capture, overlay, frame pacing, or production renderer defaults.

## Explicit limitations

- Historical first probe: scene/temporal assets were link-only. This limitation was superseded by exact-head evidence below.
- The probe uses synthetic sRGB inputs and a software GLES emulator. It does not test MediaProjection, live presentation, temporal history admission, real game content, Adreno performance, energy, thermals, or release stability.
- A passing result validates only the tested shader assets and fixtures. It does not qualify SR for Alpha or release.

## Next step

Complete offscreen guard coverage, including out-of-bounds, conflict, and zero-weight reset inputs, then qualify actual history admission and stale-history/reset behavior in the live runtime. Physical POCO F4 GT/Adreno qualification remains mandatory before any device-performance or release claim.


## OBSERVED — 2026-12-10, exact-head production temporal execution

- HEAD `cbc0523e0ab3573956cbb1094bf46b0fdeabb8f4`; [Android CI run 48613654558](https://github.com/lsiwo/motionfg-android/actions/runs/48613654558), [SR job 149394547321](https://github.com/lsiwo/motionfg-android/actions/runs/48613654558/job/149394547321). Both run and job succeeded. All 22 executed jobs in that workflow succeeded; publish-release skipped.
- Spatial: 15 cases, 29,952 RGB channels, max code error 0. Temporal: adjacent pair, invalid history and scene cut PASS; 180 RGB channels, max code error 1. Instrumentation code -1. These values were read from actual instrumentation output, not inferred from the workflow's grep expressions.
- Offscreen Android 14 software GLES only: no live capture, freshness/deadline, real-world quality, HDR, device performance, or release claim.

## Follow-up guard coverage — implementation pending GPU verification

- Commit [c00cbf16](https://github.com/lsiwo/motionfg-android/commit/c00cbf16b54ef330b700519ce49603dae2a6567c) adds three separate production shader fallback fixtures: packed +16 LR-pixel motion outside the HR target, reciprocal conflict mask, and zero history weight. Each checks exact RGBA agreement with the current spatial frame (720 bytes total). Restores sampler state and uniform defaults before the existing scene-cut fixture.
- The committed source was retrieved and blob identity verified; the new GPU tests have **not** yet been executed at the time of this entry. No runtime source, production shader, stable branch, release or acceptance thresholds changed. Do not equate zero weight with verified live history reset. Gate 5 remains open.
- TTZ v1.2 §§4.4, 10 (Gate 5), 11.1–11.4. Rollback: revert the test-only commit if regression requires it; do not weaken the existing GPU acceptance conditions.
