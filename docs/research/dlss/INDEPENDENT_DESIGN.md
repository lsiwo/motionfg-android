# Independent MotionFG Design

Версия 0.1 · 2026-12-06. Независимый план; не утверждение об эквивалентности DLSS.

## Product boundaries
### MediaProjection image-space
Input: flattened captured image, timestamp/arrival metadata, output geometry and available Android capability data.
Missing: true scene depth, engine object/camera MVs, jitter, exposure buffer, camera matrices, ray guides and separate HUD/UI layers.

### Engine SDK/plugin
Optional developer-integrated interface that can provide renderer color/depth/MVs/jitter/exposure/reset/UI layers and synchronization. It must not hook or inject into an arbitrary game process.

## Low-latency pipeline
1. Capture/ingest with source timestamp and geometry.
2. Normalize monotonic timestamps and detect duplicate/freeze/gap.
3. Scene-cut/pause/menu detector; reset temporal state on discontinuity.
4. Luma pyramid and bounded allocations.
5. Bidirectional screen-space flow estimate (clearly named optical flow).
6. Confidence from texture support, best/second-best ambiguity, photometric residual and forward/backward consistency.
7. Occlusion/motion-boundary detection; do not average incompatible object vectors.
8. Timestamp-based intermediate phase reconstruction.
9. Deadline-aware fallback to newest valid real frame.
10. Bounded latest-frame queue and asynchronous stage timing.
11. Separate spatial enhancement / temporal reconstruction only after independent tests.

## Priorities
- P0: capture correctness, stable GLES baseline, source timestamps, bounded queue and original-frame fallback.
- P1: one intermediate frame only when deadline/confidence budget allows; avoid adding latency to the real frame.
- P2: occlusion/HUD/cut robustness and measured visual quality.
- P3: spatial/temporal reconstruction and optional ML after license/backend/device measurements.
- P4: Vulkan/vendor NPU only with demonstrated portability and net benefit.

## Backend rule
Keep GLES 3.0 fallback. Add a backend only behind a narrow interface with runtime capability probe, allocation/interop test, deterministic output test and measured quality/latency/memory/energy benefit. Snapdragon/QNN is an optional vendor path, never a universal requirement.

## Acceptance
No algorithm promotion based on attractive still images alone. Require deterministic scene suite, p50/p95/p99 latency, cadence variance, missed-deadline rate, memory and thermal runs on target devices. Keep all experimental profiles offline until they pass gates.
