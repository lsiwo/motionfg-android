# DLSS Reverse-Engineering Dossier — MotionFG

**Status:** Research baseline / living document  
**Created:** 2026-12-05  
**Target repository baseline:** `main` at `55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4` (Motion FG 1.5.2)  
**Research branch:** `research/dlss-reverse-engineering`  
**Scope:** Publicly documented DLSS/Streamline contracts, observable behavior, and independent Android implementation design.

> This dossier describes publicly verifiable integration behavior and MotionFG source-code behavior. It does **not** claim access to NVIDIA's private model architecture, weights, training data, or internal implementation. It is not a claim that MotionFG is DLSS.

## 1. Evidence policy

Every technical statement must use one of these labels:

- **CONFIRMED** — stated in official public documentation/API or directly established by inspected source code. The evidence subtype is stated.
- **OBSERVED** — measured in a reproducible experiment with scene, device, software version, settings, and raw data recorded.
- **INFERRED** — best explanation consistent with several independent public observations; not a disclosed NVIDIA implementation detail.
- **HYPOTHESIS** — testable proposal awaiting evidence.

Source-code inspection is not a physical-device performance test. A source-level guard does not prove that the corresponding runtime path works on every driver.

## 2. Research questions and boundaries

The investigation is split into six feature families:

1. **Super Resolution (SR):** low-resolution input reconstruction into a higher-resolution output, temporal inputs, motion-vector conventions, jitter, exposure, reset behavior, and placement in the render pipeline.
2. **DLAA:** native-resolution anti-aliasing/reconstruction behavior and how its input/output scale differs from SR.
3. **Frame Generation (FG):** generation of intermediate images between rendered frames, required resources, frame identity/timing, presentation cadence, and UI treatment.
4. **Multi Frame Generation (MFG):** multiple intermediate temporal phases, supported generation count, dynamic mode, and latency/deadline limits.
5. **Reflex / low latency:** synchronization between rendered frame identity, input/render/present markers, pacing, and queue depth.
6. **Ray Reconstruction (RR):** ray-tracing-specific denoising/reconstruction inputs and why a flattened screen capture cannot reproduce that data contract.

**Legal/technical boundary:** use public documentation, public SDK/API headers and source under their licenses, public patents, scientific literature, and controlled black-box tests on lawfully available systems. Do not extract private binaries/weights, bypass DRM/anti-cheat, or redistribute NVIDIA proprietary components. No black-box RTX experiment has yet been performed in this repository task; do not label any DLSS behavior OBSERVED until raw experiment artifacts exist.

## 3. Publicly confirmed DLSS / Streamline integration model

### 3.1 Frame Generation integration and scheduling

**CONFIRMED — NVIDIA public Streamline programming guide.** DLSS-G is integrated into the host renderer's present path. Streamline's proxy swap-chain/present integration coordinates frame generation and pacing. Required per-frame resources are tagged before present. This is a renderer-integrated system, not a generic post-capture filter.

**CONFIRMED — public resource contract.** DLSS-G requires the presented backbuffer, depth, and motion vectors. NVIDIA recommends/identifies HUD-less color and a UI color/alpha (or alpha-only) resource for UI handling. Resources must correspond to the same frame and remain valid for the specified lifecycle. Resource state and submission ordering matter.

**CONFIRMED — common constants.** Frame index and per-frame camera-related constants are supplied. Public guide specifies row-major matrices without jitter offsets and requires motion-vector scale normalization: values already in [-1,1] use unit scale; pixel-space vectors require inverse render dimensions (or an equivalent explicit scale).

**CONFIRMED — mode semantics.** DLSS-G exposes off/on/dynamic modes. In fixed MFG mode, `numFramesToGenerate = 3` means three generated frames plus one original frame (4× presentation multiplier). Availability is hardware/system dependent and must be queried; the public guide does not imply universal support.

**CONFIRMED — UI recomposition.** When HUD-less and UI resources are both provided, Streamline can interpolate scene and UI separately and composite them later, with additional cost.

**CONFIRMED — Reflex relationship.** The public DLSS-G guide requires Reflex integration in the host application and matching frame indices for relevant present markers/common constants. This establishes an integration dependency for NVIDIA's implementation; it does not mean an external Android overlay can reproduce Reflex's driver/game hooks.

### 3.2 Super Resolution integration

**CONFIRMED — NVIDIA Streamline integration checklist.** SR is placed as early as practical in post-processing. Accurate motion vectors, compatible jitter, per-frame exposure (or auto exposure), camera reset on discontinuities, and proper resource cleanup are required integration concerns. Incorrect motion vectors, jitter, or exposure can cause ghosting, flicker, or temporal instability.

**CONFIRMED — vector scale convention.** Streamline's public FAQ documents different scale factors for pixel-space versus normalized motion vectors. MotionFG must document its own vector direction, units, coordinate origin, and scale at every shader boundary; never assume conventions match NVIDIA.

**Not established:** the public integration contract does not disclose the complete trained network architecture, training corpus, model weights, internal feature representation, or all proprietary temporal heuristics.

### 3.3 Ray Reconstruction

**CONFIRMED — public product/integration framing.** Ray Reconstruction replaces/works with ray-tracing denoising workflows and expects renderer-provided ray-tracing-related resources. It is not equivalent to applying a generic image-space denoiser to a final screenshot.

**MotionFG implication:** the current MediaProjection input is a flattened composited image. It does not expose ray samples, hit-distance data, material/lighting buffers, or engine motion vectors. RR is therefore out of scope for the current capture path; a future renderer SDK path would need a separate data contract and legal/technical feasibility review.

## 4. MotionFG source baseline — inspected, not physically benchmarked

### 4.1 Repository state

- Default branch: `main`.
- Baseline commit: `55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4`.
- Version: 1.5.2 / versionCode 52 per README and BASELINE.
- Android minimum: API 34.
- Current production graphics path: OpenGL ES 3.0.
- Capture source: MediaProjection / composited screen image.
- Primary reference device: POCO F4 GT / Snapdragon 8 Gen 1 / Adreno 730 (not a universal compatibility whitelist).
- Latest baseline commit CI workflow runs inspected: two runs completed successfully. CI success is not a substitute for physical device validation.

### 4.2 Existing algorithmic paths

**CONFIRMED — source inspection of baseline commit.**

The project has two distinct paths that must not be conflated:

1. **Stable renderer path** — current GLES capture/presentation and classical optical-flow implementation used as fallback.
2. **Experimental 1.4 GPU frame-generation path** — isolated GPU pipeline, enabled only when configured and supported; it must not be assumed to be the default production path solely because its classes exist.

Inspected classes and responsibilities:

- `MotionEngine.java`: GPU-thread ownership, capture/output lifecycle, Choreographer-driven adaptive cadence, settings application, GPU/thermal budgeting, fence polling and fallback decisions.
- `GlVideo.java`: GLES resources, capture textures, frame slots, flow resources, renderer integration, optional experimental pipeline ownership.
- `EngineGpuBidirectionalFlow.java`: extracts luma, builds A/B pyramids, computes A→B and B→A flow as one measured stage.
- `EngineGpuFlow.java`: coarse-to-fine flow levels; configurable coarse/refine search radii, photometric patch radius, and displacement bound.
- `EngineGpuConsistency.java`: forward/backward reliability maps in both A/B coordinate systems.
- `EngineGpuReconstruction.java`: reusable output target and bidirectional reconstruction using frame pair, flow fields, and consistency masks.
- `EngineGpuFramePipeline.java`: validates shared memory/timing ownership, performs warm-up, obtains non-blocking timing samples, and only publishes synthetic output when measured cost fits deadline.
- `EngineDeadlineScheduler.java`: rejects invalid/old timestamps, unready cost models, expired deadlines, and mandatory work that cannot fit; optional refinement/hole-fill are admitted only from remaining budget.
- `EngineQualityPolicy.java`: one validated quality policy. At 1.5.2, Native uses five pyramid levels, 16-pixel preferred tile, 64-pixel base displacement, coarse radius 8, refine radius 4, patch radius 2 (5×5); Performance remains bounded at three levels, 32-pixel tile, 32-pixel displacement, refine radius 2 and patch radius 1.

### 4.3 Baseline caveats

- The README describes the product as classical optical flow, not a trained DLSS-equivalent model.
- The post-capture pipeline does not receive game-engine depth, object motion vectors, camera matrices, jitter, exposure, or isolated HUD layers.
- Raising Native search envelope is a source-level quality/cost choice; actual generated-frame rate, latency, thermal impact, and image quality on Adreno 730 remain **UNMEASURED** in this task.
- CI success at baseline does not certify device stability, visual quality, or sustained thermals.
- `RELEASE_STATUS.ru.md` is stale relative to README/BASELINE (1.5.1 vs 1.5.2). Release metadata must be refreshed only after verifying the actual GitHub Release/tag/asset and digest.

## 5. DLSS-to-MotionFG capability mapping

| DLSS feature | Required/important information in public integration | Available to current MediaProjection path | MotionFG direction |
|---|---|---|---|
| SR | Color, motion vectors, jitter, exposure, temporal history/reset semantics | Final color only; no engine vectors/jitter/exposure | Spatial reconstruction first; temporal SR only with explicit confidence/reprojection/reset model. Do not claim game render-cost reduction. |
| DLAA | Native-resolution temporal reconstruction/AA inputs | Flattened image only | Optional image-space AA/reconstruction pass; label as MotionFG AA, not NVIDIA DLAA. |
| FG | Color/backbuffer, depth, motion vectors, frame index/timing; HUD-less/UI improves UI quality | Flattened color and capture timestamps; no depth or separate UI | Bidirectional image-space flow, consistency, confidence/occlusion guards, conservative fallback. |
| MFG | Multiple phases plus reliable motion and adequate present/deadline budget | Possible only by repeated phase reconstruction from same pair; no extra scene state | 2× first; 3×/4× only after per-phase quality/deadline tests. |
| Reflex | Game/driver-side latency markers and pacing integration | Cannot control game's internal submission/input queue | Local bounded queue, source freshness, display-vsync pacing, capture-to-present telemetry; never call it Reflex. |
| RR | Ray-tracing-specific inputs and renderer integration | Not available | Excluded from MediaProjection roadmap. |

## 6. Input/output contract matrix — initial version

| Resource / signal | NVIDIA public integration role | Current MotionFG equivalent | Required MotionFG contract / gap |
|---|---|---|---|
| Color/backbuffer | Current rendered frame for interpolation/presentation | Captured external OES / internal color textures | Specify color primaries, transfer function, dataspace, alpha, HDR handling, dimensions, and exact source timestamp. |
| Depth | Disambiguates surfaces/occlusion | Unavailable | Mark unavailable; never synthesize fake depth and treat it as ground truth. |
| Motion vectors | Per-pixel/engine motion | Estimated image-space flow | Document A→B/B→A direction, units (full-res pixels or normalized), coordinate origin, grid scale, encoding, invalid value and confidence. |
| Jitter | Temporal sampling offset | Unavailable | Explicitly mark absent; do not invent jitter metadata. |
| Exposure | Temporal color/exposure normalization | Not supplied by MediaProjection | Estimate only as an independent optional image statistic; expose uncertainty and avoid claiming engine exposure. |
| Temporal history | Reuse prior frames/features | Captured frame slots and timestamps | Define history age, identity, reset triggers, color/geometry invalidation and maximum gap. |
| HUD-less/UI mask | Separate UI from scene for recomposition | Not generally available | Conservative HUD/text detector may be experimental only; it is not equivalent to a true UI mask. |
| Frame index/time | Align all per-frame resources and present markers | Monotonic capture timestamps and internal sequence | Carry immutable sequence ID + monotonic timestamp through every stage; reject out-of-order/stale results. |
| Output | Generated frame(s) and presentation cadence | GLES output texture + Surface presentation | Track generated phase, target presentation time, source pair IDs, deadline and fallback reason. |

## 7. Initial artifact atlas and reference scenes

The benchmark set must contain deterministic input pairs/sequences with ground-truth intermediate frames wherever synthetic generation permits:

1. Static scene / no motion.
2. Integer and subpixel horizontal/vertical translation.
3. Diagonal motion and rotation.
4. Scale/zoom and camera pan.
5. Fast object crossing a static background.
6. Thin geometry, high-frequency patterns, small text and scrolling text.
7. HUD over moving scene; separate UI alpha where the test harness controls composition.
8. Occlusion and disocclusion with known foreground/background layers.
9. Particles, transparency, smoke/glass and motion blur.
10. Flash, hard scene cut, menu transition, pause and freeze.
11. Duplicate, dropped, reordered and irregularly timed source frames.
12. Low source cadence: 30, 20, 15, 10 and below 10 FPS.

Per-scene metrics: endpoint error for flow where ground truth exists; interpolation PSNR/SSIM and LPIPS where suitable; edge/text preservation; temporal warping/flicker; occlusion error; capture-to-present latency; stage p50/p95/p99; deadline miss/fallback ratio. No numeric acceptance thresholds are invented here: record baseline first, then agree thresholds before optimization.

## 8. Independent MotionFG algorithm design

### 8.1 Immediate path (no ML dependency)

- Keep current GLES solver as the stable reference and universal fallback.
- Make the experimental bidirectional pipeline measurable end-to-end: flow, consistency, reconstruction, optional refinement, optional hole fill, submission and presentation.
- Preserve immutable source pair identity and timestamps through all asynchronous GPU stages.
- Confidence must be based on forward/backward consistency, texture ambiguity, local photometric residual, boundary disagreement and temporal validity; do not equate one metric with certainty.
- Treat disocclusion as unknown content, not a vector extrapolation problem with guaranteed solution. Prefer conservative source-frame fallback or bounded inpainting only when confidence permits.
- Detect scene cuts, flashes, freeze, duplicate frames and long timestamp gaps before starting expensive passes.
- Every generated phase receives its own deadline/quality gate. If one phase misses budget, do not hold the real source frame to wait for it.

### 8.2 Future ML path

No candidate network is selected yet. Before choosing one, compare architecture, model license, training/data provenance, model size, input/output layout, temporal window, quantization behavior, preprocessing cost, runtime operator coverage, memory transfers, thermal cost, and quality on the same golden sequences. ML must be optional behind a runtime interface and must not remove GLES fallback.

### 8.3 SR / temporal reconstruction path

- First define spatial reconstruction baseline and image-quality test patterns.
- Separate resampling, sharpening, edge reconstruction and true detail reconstruction in naming and metrics.
- Temporal accumulation is blocked until reprojection validity, history reset, disocclusion handling, exposure/color stability and ghosting tests are implemented.
- Post-capture SR does not reduce the original game's rendering workload.

## 9. Benchmark and implementation gates

- **Gate A — source audit:** complete key class/shader/test review; baseline tests and build results captured.
- **Gate B — DLSS dossier:** finish SR/DLAA/FG/MFG/Reflex/RR public-contract review; record missing evidence; do not claim hidden internals.
- **Gate C — reference harness:** deterministic scenes, ground truth, metric scripts and timing capture.
- **Gate D — stable engine:** no lifecycle/resource regressions; stable fallback remains.
- **Gate E — experimental pipeline:** measured stage cost model, source freshness, deadline gates and visual artifact regression.
- **Gate F — device matrix:** sustained tests on Adreno plus at least one other GPU family and multiple Android versions. Physical testing is mandatory for release claims.

## 10. Open questions / next experiments

1. Complete exact shader review: luma extraction, pyramid construction, flow search, consistency and reconstruction.
2. Determine how the stable 1.3 renderer and experimental 1.4 pipeline are selected in the 1.5.2 runtime and verify all fallback transitions.
3. Trace frame timestamp origin from MediaProjection/SurfaceTexture through latch, flow, synthesis, scheduler and presentation.
4. Inspect the GPU timing adapter and cost model: sample count, robust estimator, stale sample policy, query disjoint handling, warm-up resets, thermal drift.
5. Compare the source's vector encoding paths (RGBA16F vs RGBA8) and quantify precision/error on golden vectors.
6. Audit scene-cut and HUD/text safeguards in shaders.
7. Build an independent CPU reference for every shader stage before changing the algorithm.
8. Create the first deterministic synthetic benchmark suite and baseline metrics.
9. Verify release 1.5.2 tag, APK asset, digest and CI status; reconcile stale release documentation.
10. No NVIDIA RTX test hardware has been confirmed available; ask the project owner before planning black-box capture experiments.

## 11. Primary sources

- NVIDIA Streamline DLSS-G Programming Guide (public source, current guide version shown in document): https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS_G.md
- NVIDIA Streamline integration checklist / FAQ: https://developer.nvidia.com/rtx/streamline/get-started
- NVIDIA DLSS / feature overview: https://developer.nvidia.com/rtx/dlss
- NVIDIA DLSS 4 integration article (public feature overview and checklist): https://developer.nvidia.com/blog/?p=95492
- Android MediaProjection guide: https://developer.android.com/media/grow/media-projection
- Android 14 foreground service type requirements: https://developer.android.com/about/versions/14/changes/fgs-types-required

## 12. Change log

- 2026-12-05: Initial research dossier created from the MotionFG 1.5.2 repository baseline, NVIDIA public Streamline documentation, and Android MediaProjection documentation. No physical benchmark or RTX black-box experiment claimed.

## 13. Expanded public contract findings — SR, DLAA and Reflex

### 13.1 Super Resolution data contract

**CONFIRMED — NVIDIA public Streamline DLSS Programming Guide (version 2.14.16 shown in the guide).**

The documented DLSS resource set includes render-resolution input color, final-resolution output color, depth, and motion vectors. Exposure may be supplied as a resource; when it is absent or auto-exposure is enabled, Streamline configures auto-exposure behavior. Dynamic-resolution resources require explicit extents. Resource lifetime flags distinguish resources valid only now from those valid until present.

The same public guide specifies that common per-frame constants include camera-related data and motion-vector scaling. Matrices are row-major and must not contain jitter offsets. Motion vectors in normalized [-1,1] space use unit scaling; pixel-space vectors require inverse render dimensions to normalize them. Jitter offsets are supplied in pixel space.

**MotionFG implication:** the current MediaProjection pipeline cannot reproduce this full SR contract. A screenshot-derived image-space flow is not interchangeable with engine motion vectors, and no camera/jitter/depth metadata should be fabricated. Any SR-like feature in the current path must be named and evaluated as independent post-capture image reconstruction.

### 13.2 DLAA distinction

**CONFIRMED — NVIDIA public DLSS product documentation.** DLAA is presented as an AI anti-aliasing mode at native resolution, whereas SR produces a higher-resolution output from a lower-resolution input.

**Not established:** the public product description does not reveal the private network architecture or all temporal sampling details. MotionFG must not claim equivalence based on matching output resolution or sharpening.

### 13.3 Reflex is not merely a frame timer

**CONFIRMED — NVIDIA public Streamline Reflex guide.**

The guide separates Reflex Low Latency (hardware/vendor/driver-dependent) from PC Latency (PCL) statistics, which have broader hardware support. Reflex uses frame tokens, markers and an application sleep point (slReflexSleep) in the host render loop. The guide says the relevant sleep/marker calls remain part of the integration even when the Reflex low-latency mode is disabled.

**MotionFG implication:** an external MediaProjection application cannot insert correct markers into a third-party game's simulation, render submission, driver queue or present path. MotionFG's bounded queue, deadline scheduler, Choreographer cadence and capture-to-present telemetry are useful local low-latency mechanisms, but they are not NVIDIA Reflex and cannot guarantee reduction of the game's internal input-to-render latency.

### 13.4 Frame generation / MFG constraints

**CONFIRMED — NVIDIA public DLSS-G programming guide.**
- The documented plugin is coupled to the host present path and frame resource tagging.
- Depth and motion vectors are required; HUD-less color and UI resources support improved UI treatment.
- The guide defines fixed and dynamic modes, and generation count must be queried against reported capability.
- For a fixed 4× multiplier, three generated frames accompany one original frame.
- UI recomposition can interpolate scene and UI separately when the relevant resources are available, at additional performance/memory cost.
- Frame index, camera constants, resource validity and Reflex integration must remain aligned.

**MotionFG implication:** 2×/3×/4× should be treated as independent workload/quality modes with per-phase deadline checks. The public DLSS multiplier semantics are a useful functional reference, not a guarantee that a MediaProjection pipeline can sustain the same cadence.

### 13.5 Research source additions

- NVIDIA Streamline DLSS programming guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS.md
- NVIDIA Streamline Reflex programming guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideReflex.md
- NVIDIA public DLSS-SR integration checklist: https://developer.nvidia.com/rtx/streamline/get-started
- NVIDIA DLSS product overview: https://developer.nvidia.com/rtx/dlss

**Evidence status:** these are CONFIRMED public integration/product contracts. They do not reveal proprietary internal model architecture. No RTX black-box result has been added.
## 14. MotionFG experimental reconstruction: HUD and image-space limits

A source audit found that the stable `interpolate.frag` already contains a screen-space HUD guard, while the initial experimental `engine_reconstruct.frag` only used flow consistency and warped-colour agreement. This matters because Android MediaProjection receives a composited image: world pixels and UI pixels are already merged, and the capture path does not provide NVIDIA-style HUD-less colour or an independent UI resource.

The research branch now carries a conservative image-space guard into the experimental shader. Performance samples four cardinal neighbours; Native adds the four diagonal neighbours and a Sobel-like persistent translucent-edge test. Dynamic-looking UI is taken from the nearer genuine capture instead of averaging two different glyph states. Fixed screen-space pixels can remain at their original coordinate while the scene moves.

This is not equivalent to NVIDIA's HUD-less/UI resource contract, does not identify all UI correctly, and cannot guarantee perfect handling of animated world objects or HUD. It is a heuristic fallback intended to reduce ghost glyphs without requiring root or game-engine integration.

The CPU reference reconstruction is incomplete relative to the production shader: it does not yet mirror screen-space HUD protection, the shader's photometric disagreement gating, or the full SDR/PQ transfer functions. Treat CPU tests as checks of vector sign, interpolation geometry and fallback semantics—not as a complete shader golden reference.

Next validation should use paired synthetic SDR/PQ sequences with exact ground truth and report:
- world-region reconstruction error;
- HUD glyph edge/character error and ghosting;
- false-positive HUD classifications on animated world elements;
- GPU stage cost and p95/p99 presentation interval for Performance and Native.

No quality gain or performance gain is claimed until GPU shader execution and device captures are measured.