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

## Related academic methods — comparison only, not integration

| Method | Primary contribution | Difference from DLSS public contract | MotionFG relevance / decision |
|---|---|---|---|
| RAFT (ECCV 2020) [S15] | Optical-flow estimator using per-pixel features, multi-scale all-pairs 4D correlation volumes and recurrent updates | Flow estimator only; does not define game-engine buffers, temporal reconstruction contract, frame presentation or DLSS neural renderer | Useful reference for correspondence quality/cost trade-off; no model/runtime integration authorized |
| RIFE (ECCV 2022) [S16] | IFNet predicts intermediate flows end-to-end; temporal encoding supports arbitrary timestep | Complete VFI research method, not DLSS; paper's performance claims are benchmark/hardware-specific and do not transfer to Android | Compare design ideas and latency methodology only; no pretrained model integration |
| Softmax Splatting (CVPR 2020) [S17] | Forward warping with softmax importance to resolve many-to-one pixel collisions, followed by synthesis | A differentiable warping/synthesis method, not DLSS SR/FG implementation | Candidate reference for occlusion/collision handling; evaluate only after deterministic baseline and resource budget |
| DAIN (CVPR 2019) [S18] | Depth-aware flow projection to prioritize nearer surfaces under occlusion | Requires depth cues and is not an engine-level DLSS resource contract | Illustrates why depth helps visibility ordering; MediaProjection lacks true depth |

These papers are independent research references. Their reported FPS, PSNR, SSIM, model size and hardware results are not MotionFG estimates. Their public code/model repositories have separate licenses and dependencies; no code or weights are copied or integrated in this step.

## Acceptance
No algorithm promotion based on attractive still images alone. Require deterministic scene suite, p50/p95/p99 latency, cadence variance, missed-deadline rate, memory and thermal runs on target devices. Keep all experimental profiles offline until they pass gates.


## Quality-first trainable SR reference (2026-12-07)

Public research [S20] describes learning an LR-to-HR mapping using convolutional networks; [S21] describes learned subpixel upscaling from low-resolution features. These are independent precedents, not a reconstruction of NVIDIA DLSS internals. MotionFG now adds an independently written shared patch MLP with four 2x residual output phases, no imported source/model weights, original procedural training data, separate validation seeds, and the fixed spatial benchmark as a third evaluation set. See [NEURAL_SR_REFERENCE.md](../NEURAL_SR_REFERENCE.md). It is an initial trainable baseline, not a production neural temporal model. Full-quality architecture search, training on licensed natural/game footage, temporal features, color/HDR, backend export and integration remain open. No premature mobile optimization.


## Neural architecture mapping after primary-source review (2026-12-08)

DLSS 4 report [S22] motivates preserving the existing pair/phase division, but a deterministic motion solver plus learned scalar fusion is not equivalent to learned motion. Keep four separate contracts: immutable original pair, reusable motion/features keyed by stream and pair IDs, per-phase synthesis, and presentation admission. A future neural motion backend must produce confidence/validity alongside correspondence and cannot replace original-frame fallback. Training data must include game-like appearance changes, fine UI, particles, large motion and occlusion; split by source scene rather than adjacent samples. Prefer one shared pair encoder with a phase-conditioned decoder; train original weights, never assume a vendor accelerator. Exact architecture and training remain independent design decisions, not statements about NVIDIA internals.

DLSS-NR [S07,S23] is a distinct product scope, not a sharpening filter or an MFG phase. See DLSS5_NEURAL_RENDERING.md. Do not silently add it to the core release scope or claim its feature completeness from capture-only data. Keep open requirements and Alpha gate unchanged.

## First learned correspondence implementation

See tools/motionfg_learned_motion.py. A trainable shared patch scorer replaces the interior matching cost, while deterministic search and reciprocal consistency remain explicit. Its output feeds the existing pair/phase contract and fusion checkpoint; no new renderer or imported model. This is an independently developed component, not DLSS architecture recovery. Further learned subpixel motion, RGB/HDR, held-out real scene quality, deployment format and actual Android runtime integration remain open.

## Separate inverse-gather fusion feature contract

The MFG1 splat feature contract cannot be relabelled as a GPU gather contract: coverage counts do not equal backward-warp validity or sampled flow confidence. The independent `motionfg-pull-fusion-gray-sdr-v1` research candidate uses twelve gather features and the existing residual logistic MLP shape, retains the analytic conflict exclusion, and trains new weights against procedural labels. No deployment export until exact feature producer parity, actual quality evidence and approval. The current reference approximates GLES motion with sampled dense SAD; it is not an exact GPU implementation, an RGB-trained model or a recovered DLSS model.
