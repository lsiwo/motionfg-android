# MotionFG Engine 1.4.0 — Full Custom Architecture (Low-FPS First)

Status: packaged as `1.4.0-rc.1`, a public opt-in device-validation candidate. It is not a stable release: real-driver shader validation, visual A/B, cross-vendor coverage, thermal and sustained-device gates remain open.

## Product commitments

- Develop a new, fully owned generation backend in parallel with the current 1.3.0 renderer.
- Minimum runtime: Android 14 (API 34); support Android 14 and later, including newer API levels without a vendor or model allow-list.
- No root permission, Magisk dependency, privileged service, or root-only optimization.
- Keep the existing renderer selectable and unchanged until the new backend passes parity and device tests.
- Primary target: stable, artifact-resistant interpolation from 20–30 FPS input; secondary target 10–20 FPS with conservative fallback.
- First hardware validation device: POCO F4 GT (Snapdragon 8 Gen 1 / Adreno 730). This is one test-matrix entry, not the reference architecture or a minimum hardware requirement.

"Full custom" means our own pipeline, algorithms, scheduling, and shaders. It does not imply access to hidden game-engine motion vectors, depth, camera transforms, or object geometry. MediaProjection supplies flattened images only. No claim of DLSS equivalence or unprecedented capability is made without evidence.

## Universal platform and hardware contract

- Treat Android API level, EGL capabilities, GLES extensions, maximum texture size, renderable formats, refresh rates, codec support and thermal headroom as runtime capabilities.
- Do not branch generation quality or availability on manufacturer, model name, SoC brand or GPU marketing name. Use measured limits and verified feature support.
- Keep OpenGL ES 3.0 as the baseline path; detect optional extensions and framebuffer renderability before allocating optional formats. Every optional path must have a lower-cost fallback.
- If a required feature is unavailable, keep capture/UI usable and fall back safely to real-frame presentation; never crash, hang or claim synthetic output that was not produced.
- Treat EGL context loss as invalidation of the entire GL object graph: abandon stale names without issuing delete calls through the lost context, increment the context generation, recreate all owners on the replacement context, and reject results tagged with the previous generation.
- Build the experimental pipeline transactionally. If any allocation, format probe, timer-query setup, or owner configuration fails, tear down only resources valid in the current context and keep the legacy renderer active.
- Validate at least two different GPU families before release; POCO F4 GT/Adreno 730 is only the first device in that matrix.
- Keep Android-version-specific behavior behind API-isolated wrappers and test Android 14 plus later supported platform versions.

## Engine pipeline

1. **Frame Ingest** — timestamped frames, colour-space normalization, crop/rotation metadata, duplicate/gap detection, reusable GPU textures.
2. **Scene & Cadence Analysis** — scene cuts, camera pans, flashes, HUD stability, variable frame intervals, confidence.
3. **Hierarchical Motion Solver** — luma pyramid, coarse-to-fine block/patch matching, sub-pixel refinement, forward/backward consistency, confidence map.
4. **Occlusion Reasoner** — disocclusion masks, motion-boundary confidence, foreground/background conflict detection.
5. **Bidirectional Reconstruction** — phase-aware forward/backward warping, confidence-weighted blending, edge-aware hole repair, conservative source-frame fallback.
6. **Temporal Quality Guard** — ghosting suppression, HUD protection, scene-cut reset, flicker control, temporal history validation.
7. **Deadline Scheduler** — per-frame work budget, optional-pass shedding, no blocking readback, no stale synthetic frame when deadline is missed.
8. **Presentation & Telemetry** — existing EGL surface initially; stage timing, p50/p95/p99 latency, missed deadlines, fallback ratio, frame interval variance.

## Low-FPS strategy

The engine must optimize deadline success and temporal stability before algorithm complexity.

- 20–30 FPS: three-level pyramid, coarse motion first, refine only uncertain/high-motion tiles.
- 10–20 FPS: smaller bounded search, stronger confidence thresholds, conservative occlusion handling, fewer optional refinements.
- Below 10 FPS or large timestamp gaps: do not hallucinate across long gaps; prefer a real-frame/hold fallback.
- Scene cuts, flashes, duplicate frames and invalid timestamps reset temporal history.
- If the GPU budget is exceeded, shed refinement and hole-fill passes before delaying presentation.
- A generated frame is not new captured information. Fast motion, particles, transparency, motion blur, disocclusion and animated HUD remain difficult from flattened frames.

## Performance architecture

- Prototype and profile GLES shader passes in the existing EGL context first.
- Evaluate Vulkan Compute only where measurements demonstrate a specific bottleneck and interop costs are included.
- Use persistent textures/buffers, avoid CPU readback and synchronous GPU waits.
- Native C++/NEON is reserved for CPU-side analysis where profiling proves it worthwhile.
- No root, clock forcing, thermal-limit modification, or game-process access.
- Thermal adaptation reduces optional work and preserves device safety; it never disables Android thermal management.

## Quality gates

Every candidate is compared with the unchanged 1.3.0 backend on identical clips, resolution, refresh rate and thermal starting conditions.

Report:
- output frame intervals and achieved presentation cadence;
- p50/p95/p99 capture-to-present latency;
- missed/duplicated output frames;
- motion confidence and fallback/occlusion percentages;
- per-stage CPU/GPU timings;
- thermal status and sustained performance over at least 15 minutes.

Do not use average FPS alone. Do not claim a performance win until physical-device A/B results exist.

## Release 1.4.0 gates

1. Deterministic reference tests for translation, rotation, scaling, occlusion, scene cuts, flashes, duplicate frames, variable cadence and dropped inputs.
2. Shader correctness tests on multiple GLES 3.0 drivers, including GPU timing on Adreno 730 and at least one different GPU family.
3. No regression in capture lifecycle, overlay/system UI, audio/volume overlays or display refresh switching.
4. Sustained device tests at 20–30 FPS and 10–20 FPS input.
5. Battery/thermal and memory pressure checks.
6. Rollback switch to legacy 1.3.0 engine.
7. Signed release build, reproducible artifact hashes, release notes and global rollout only after all gates pass.

## Milestones

- [x] E0: branch isolation and architecture contract.
- [x] E1: deterministic reference motion solver and synthetic test suite.
- [~] E2: GPU luma pyramid, coarse-to-fine flow shader and reusable flow-field dispatch owner (real-driver validation pending).
- [~] E3: CPU reference, bounded bidirectional memory plan and standalone GLES consistency-mask pass; renderer integration and real-driver validation pending.
- [~] E4: CPU reference, isolated GLES bidirectional reconstruction shader, reusable output owner and conservative temporal-history admission policy; motion-compensated history sampling and live renderer integration pending.
- [x] E5: deadline scheduler, rolling GPU-stage cost model, optional-pass shedding, optional GLES timer-query adapter and isolated frame coordinator.
- [x] E6 integration foundation: opt-in `RenderSettings`/Compose control, `CaptureService` preference persistence, `MotionEngine` session wiring, `GlVideo` GPU owner graph, timer-query or zero-timeout GLES fence warm-up, deadline-gated output and 1.3.0 rollback. Linux/Windows CI and source guards pass; hardware runtime correctness remains unverified.
- E7: Cross-vendor device matrix validation, starting with POCO F4 GT, plus shader/image regression and sustained thermal tests.
- E8: signed 1.4.0 release candidate and staged rollout only after all quality gates pass.

## E1 reference solver — current scope

The branch now contains `ReferenceMotionSolver`, a deterministic CPU correctness baseline:

- Builds a bounded luma pyramid (up to four levels) using 2× downsampling.
- Searches a coarse displacement range at the coarsest level, then refines around the propagated vector at each finer level.
- Uses normalized patch SAD and exports tile displacement, best/second-best match costs and a confidence estimate combining match separation with local texture variance.
- Uses previous-to-current displacement convention, integer-pixel search and bounded parabolic sub-pixel refinement at the original resolution.
- Validates dimensions, total pixel count, stride, buffer length, tile size, patch radius and a maximum 64-pixel search bound.

The Java test covers a static image, known translated texture, fractional translation, low-texture ambiguity, configured displacement bounds, padded row stride and invalid buffers. The tests are wired into `verify.sh`.

This is deliberately a **reference implementation**, not the final high-throughput solver. It currently uses 8-bit grayscale and CPU loops; it has no forward/backward consistency, occlusion reasoning, GLES shader implementation or runtime connection to the renderer. The reference stage establishes correctness expectations before a GPU port.

## E2 GPU pyramid foundation — current scope

The branch now contains an isolated GLES 3.0 reduction shader, `engine_pyramid.frag`. It reduces a single-channel luma texture by 2× using a clamped 3×3 binomial footprint (weights 1-2-1 in each axis, normalized by 16). Explicit integer texel fetches make odd-sized borders deterministic and avoid dependence on sampler filtering state.

`EnginePyramidPlan` calculates successively rounded-up level dimensions and enforces texture-size, total-pixel and R8-byte budgets before allocation. The source suite covers odd dimensions, budget truncation, 1×1 termination and invalid requests. A shader source guard checks the GLES version, fixed nine-tap footprint, edge clamping and normalization. Linux and Windows verification scripts both include the new Java and shader tests.

`EngineGpuPyramid` now owns reusable R8 level textures and an off-screen framebuffer, validates framebuffer completeness once during level allocation, then submits the reduction pass without per-frame completeness queries, CPU readback or blocking waits, and invalidates the shared framebuffer-state cache so the legacy `GlVideo` renderer must rebind its own target. The caller supplies the linked program and shared GL state caches; all operations are confined to the same GL thread/EGL context. The source guard checks allocation, pass submission, framebuffer validation, cleanup and absence of blocking readback calls.

The new `engine_flow.frag` is an isolated GLES 3.0 tile matcher. It evaluates bounded SAD candidates on luma levels, optionally samples the coarser flow grid by normalized tile coordinates, doubles and refines the previous coarser flow vector, and writes signed displacement, match confidence and photometric error to a floating-point target. Candidate loops are statically bounded to a radius of eight and patch loops to a radius of two; callers should use a larger tile on mobile hardware and choose the coarse/fine search radius from the frame budget. The accompanying numerical mirror covers known translation, prior refinement, flat-texture ambiguity, displacement bounds and edge clamping.

The GPU flow pass now adds confidence-gated parabolic subpixel refinement around the integer match on both axes. It only samples symmetric neighbors inside the existing search and displacement bounds; flat or concave cost curves produce zero refinement. Synthetic tests cover fractional minima from −0.45 to +0.45 pixels.

## E3 forward/backward consistency reference — current scope

EngineFlowConsistency is a deterministic CPU reference for validating a forward flow field against a backward flow field. For each tile, it projects the tile centre with the forward vector, bilinearly samples the reverse field at that destination, and measures the residual length of F + B. A motion-dependent threshold combines an absolute tolerance (0.5 px) with a small motion-relative term (0.01 × combined vector magnitude). The result carries residual, reliability and a rejection mask.

Tiles are rejected when the projected point leaves the image, the forward/backward residual exceeds the threshold, or either direction's confidence falls below the configured floor. This mask is a conservative screen-space reliability signal; it is not a perfect semantic occlusion label. It is intended as the CPU correctness oracle for the next GLES confidence/occlusion pass.

EngineFlowConsistencyTest covers static content, a consistent translated scene, inconsistent vectors, out-of-frame projection, low confidence and invalid arrays/thresholds. The test is wired into the Linux and Windows verification scripts. The reference is not yet connected to the production renderer. `EngineConsistencyPlan` reserves memory for two conservative RGBA16F flow pyramids plus two directional RGBA8 mask pyramids before allocation. `EngineGpuConsistency` consumes caller-supplied forward/backward flow textures, decodes either half-float or the per-level RGBA8 signed codec, bilinearly samples the reverse field at the projected destination, and writes two coordinate-specific RGBA8 maps (R reliability, G rejection flag, B normalized residual, A combined confidence): one in A coordinates and one in B coordinates, by running the same pass with the flow directions swapped. Its framebuffer targets are validated at allocation time; the frame pass has one trailing GL error poll and no pixel readback or blocking wait. This is a screen-space consistency/reliability estimate, not semantic ground-truth occlusion, and it is not yet wired to either flow producer or the live renderer. Both flow directions must use matching image dimensions, tile size and base-displacement settings.

The pyramid, flow-field and consistency owners are now instantiated by the opt-in 1.4 preview through `EngineGpuFramePipelineFactory`; the stable renderer remains available as rollback. This is application integration, not evidence that the new shaders have passed a vendor driver or visual-quality gate. `EngineFlowPlan` preflights the motion-field memory budget using the eight-byte RGBA16F worst case. `EngineGpuFlow` probes actual framebuffer renderability on the active EGL context using a 1x1 texture/FBO test, allocates RGBA16F when supported, and retries the full allocation in RGBA8 if the preferred format or any full-size target fails. RGBA8 uses a signed per-level codec with an exact zero vector; the coarse-to-fine shader decodes the prior using the previous level's displacement range and encodes the current level with its own range. The fallback has lower motion precision (up to roughly half a quantization step per axis), so it must be quality-tested on physical devices before becoming a production default. Driver-level shader compilation, framebuffer-format validation, output validation and memory/latency profiling on at least two GLES 3.0 GPU families are still release gates.

## E4 bidirectional reconstruction — current scope

E4 now has a deterministic CPU reference (EngineBidirectionalReconstruction) and an isolated GLES 3.0 reconstruction pass (engine_reconstruct.frag). The shader warps the previous frame with the forward field and the next frame with the backward field, decodes either RGBA16F vectors or the per-level signed RGBA8 codec, samples separate consistency/reliability maps in A and B coordinates, and blends valid samples by their directional reliability. If only one direction is valid it uses that sample; if neither is valid it returns the temporally nearest genuine source frame. SDR frames are blended after sRGB-to-linear decoding; HDR working frames are PQ-decoded and blended in linear light before re-encoding. The active EGL output mode selects the transfer path, never a device-model heuristic.

The consistency owner builds both A-coordinate and B-coordinate maps from the forward/backward pair. The memory planner reserves two mask pyramids. The reconstruction owner binds both maps separately, so a confidence value measured in A coordinates is never reused as if it were measured in B coordinates. The flow-grid lookup is aligned to the tile-centre convention used by the flow and consistency shaders. This avoids a half-pixel/tile-grid phase offset during interpolation. The source and numerical guards cover the two-direction blend, one-direction fallback, nearest-source fallback, codec paths, and exact tile-centre addressing.

EngineGpuReconstruction owns one reusable output texture and framebuffer. It probes actual RGBA16F renderability on the active EGL context and falls back to RGBA8 when necessary; it allocates only during configure(), not in build(). The build pass binds two source frames, two directional flow fields and the consistency mask, submits one fullscreen draw, and performs no CPU readback or synchronous GPU wait. The owner exposes the selected output format so the caller can avoid using the RGBA8 path for HDR content where its reduced range/precision would be unsuitable.

The reconstruction shader and owner are now called by the opt-in pipeline from the live renderer, but remain experimental. The application rejects RGBA8 reconstruction for HDR and leaves unsupported scRGB output on the legacy path. The current source checks do not replace shader compilation and visual validation on real GLES drivers. A CPU temporal-history admission gate is present and unit-tested, but motion-compensated history accumulation and per-pixel temporal repair are not yet part of the live frame path; occlusion handling currently comes from the forward/backward reliability maps and deterministic nearest-source fallback. A/B image validation remains pending.


## E4 temporal-history admission guard — current scope

`EngineTemporalHistoryPolicy` is a render-thread-confined CPU policy, not a pixel accumulation pass. It admits history only when capture session, image geometry, rotation and colour-space metadata remain unchanged; timestamps are strictly increasing and the inter-frame gap is at most 120 ms; measured scene-change score is below 0.35; and peak displacement is at most 32 full-resolution pixels. Any failed gate disables history for that frame and re-anchors the next decision to the current frame.

When admitted, the policy returns a per-frame history-weight ceiling no greater than 0.12, reduced further as motion, scene change or cadence gap increases. Its mutable decision object is reused to avoid per-frame allocation. A future GPU consumer must motion-compensate history with the current flow and apply per-pixel reliability/disocclusion rejection; the returned ceiling must not be used for a raw, unwarped whole-frame blend. The policy is unit-tested but not yet connected to a renderer or GPU history texture.


## E5 deadline scheduler and GPU-stage cost model — current scope

`EngineGpuStageCostModel` prefers completed per-pass GPU timer-query durations supplied by an external non-blocking query adapter. On GLES 3.0 drivers without a sufficiently precise timer-query extension, its explicit controlled warm-up can instead record one completed full-pipeline duration after a bounded GLES fence wait; that aggregate value is never mislabeled as a per-pass cost. Realtime generation never blocks on GPU completion. The model does not derive GPU time from CPU command-submission duration or from the existing submit-to-fence telemetry. The rolling window holds 31 samples per stage, requires at least eight valid samples for each mandatory stage, uses the observed p95 with 25% headroom, and treats optional passes as unavailable until their own windows are warm. A disjoint timer interval, any stage duration above 500 ms, resolution/format change or EGL context-generation change clears every sample so stale low estimates cannot survive a severe stall.

`EngineDeadlineScheduler.planMeasured` consumes those per-pass estimates while keeping CPU command-submission reserve and presentation reserve separate from GPU execution costs. It refuses synthetic output while mandatory timing windows are warming up. Once ready, it admits the frame only when bidirectional flow, consistency, reconstruction and both reserves fit before the presentation deadline. Fine refinement and hole filling are considered only from remaining budget. A stale input frame, expired deadline or mandatory-budget miss requires the caller to present a genuine source frame. After GPU submission, the coordinator checks the monotonic completion timestamp and source age again; output that finishes after the presentation deadline or has become stale is withheld.

The cost model and scheduler are bounded, render-thread-confined Java policies with reused result objects. `EngineGlesTimerQueryAdapter` probes `GL_EXT_disjoint_timer_query`, verifies counter precision, and polls a bounded three-slot-per-stage query ring without waiting. The live preview uses per-pass timer-query samples when the extension is present. When it is absent, GLES 3.0 core sync objects provide a conservative aggregate sample: the app submits a fence and checks it on later frame boundaries with `glClientWaitSync(..., 0, 0)`. This is a zero-timeout poll; the gameplay path never waits for GPU completion. `EngineGpuLumaPair` owns two preallocated full-resolution R8 targets and converts the caller's two color textures on GPU without CPU readback or per-frame allocation. For PQ captures it decodes each sampled channel to linear light before computing Rec.2020 luma; legacy 1.3.0 sampling explicitly resets this shader mode. `EngineGpuBidirectionalFlow.buildFromColor` includes luma extraction, both R8 pyramids and A→B/B→A flow solves in one measured stage. The pair owner, pyramids, flow grids, consistency masks and reconstruction output must share one `EngineGpuFrameMemoryPlan` identity; the coordinator rejects mismatched owners before use. `EngineGpuFramePipeline` accepts only the two color-frame textures, combines those owners with rolling cost estimates and the deadline scheduler, and checks deadline/source-age policy before and after submission. Its calibration method executes the full measured pipeline but discards the synthetic image; the application continues presenting a genuine source frame during warm-up. `MotionEngine` passes an absolute output deadline and maximum source age to `GlVideo`; `GlVideo` renders only a ready synthetic texture, otherwise draws the newest genuine source frame. A backend failure disables the preview and routes the current pair through the established 1.3.0 estimator/reconstruction path. This integration is opt-in and disabled by default. It does not claim that CPU command-submission completion proves GPU completion or that the predicted deadline equals actual panel presentation. Physical-device measurement remains mandatory.

`EngineGpuFrameMemoryPlan` performs a pure preflight before GL allocations. It counts two full-resolution R8 luma sources, two independent R8 pyramids, both RGBA16F flow grids, both RGBA8 consistency masks and a conservative RGBA16F reconstruction output. It preserves pyramid depth where possible, then coarsens the tile grid; if 64-pixel tiles and one pyramid level still exceed the limit, it rejects the configuration before any GPU resource allocation. Existing source color textures are owned separately by `GlVideo` and are not double-counted.

## Current implementation state

E0/E1 are complete; E2–E5 have source/numerical implementations; E6 provides the first opt-in live integration. The candidate contains the CPU reference solver, budgeted luma pyramid and coarse-to-fine flow, bidirectional flow and coordinate-specific consistency maps, bidirectional reconstruction, GPU resource ownership and preflight, non-blocking timing warm-up, deadline scheduling, the `RenderSettings`/Compose opt-in switch, startup/live-toggle/EGL-recovery wiring, deadline-aware `GlVideo` output, source-frame fallback, and rollback to the 1.3.0 renderer. The engine is packaged as `1.4.0-rc.1` only for opt-in device validation. The existing Linux/Windows run [#46761133793](https://github.com/lsiwo/motionfg-android/actions/runs/46761133793) passed source/regression tests, Android tests, lint, build parity and debug APK assembly; the release-candidate version bump must pass the same gates again. Neither CI run proves shader execution or visual correctness on physical hardware. Adreno 730 and at least one other GPU family still need physical validation, with image A/B, actual latency, thermal, memory-pressure and 15-minute sustained-session measurements. The candidate makes no FPS/latency/quality gain claims. The 1.3.0 renderer remains the default production baseline and the failover path; stable 1.4.0 publication remains blocked on E7/E8.
