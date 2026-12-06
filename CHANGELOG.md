# Motion FG changes

## Unreleased

- Select frame generation and optional spatial upscaling before starting an Android game capture. The launcher continues through Android's application picker and consent.
- Add an SDR GLES presentation filter for smaller capture buffers. It briefly samples a bounded directional cubic kernel on edges, falls back to linear output under GPU or thermal pressure, and allocates no extra render target.

- Restore the presentation framebuffer when experimental GLES generation falls back to a real capture.
- Reject stale source pairs and expired presentation windows before legacy reconstruction, including after experimental fallback and legacy flow refresh. Apply the display deadline to live capture while preserving offline video export timing.

## 1.5.2 — Native engine quality envelope

- Raise the Native processing profile to the maximum useful GLES 3.0 search envelope: five pyramid levels (was three), 64-pixel base displacement (was 48), 8/4 coarse/refinement search radii (was 4/2) and a 5x5 photometric patch (was 3x3).
- Keep the Native full-resolution motion tile at 16 pixels so the wider search remains publishable under the measured presentation deadline; tile 8 would quadruple candidate work and starve synthetic output.
- Add a single validated `EngineQualityPolicy` for both public profiles. `GlVideo` and `EngineGpuFramePipeline` now consume it for memory preflight, warm-up and realtime generation instead of hard-coded level, tile, displacement, radius and patch constants.
- Keep Performance unchanged at three levels, a 32-pixel tile, 32-pixel displacement, 4/2 radii and a 3x3 patch.
- Cover the five-level Native allocation at 1080p with the 32 MB reference GPU budget, including the base-plus-five flow layout, without silent degradation.
- Add `EngineQualityPolicySmokeTest`, extend `EngineGpuFrameMemoryPlanTest`, update the pipeline/integration source contracts and register the new tests in both Linux and Windows suites.
- Record the changed runtime files and the new policy in `POST-M4.28-RUNTIME-SHA256.txt`; the historical M4.28 baseline remains untouched.

Validation: Linux and Windows source suites, Android unit tests, lint, build parity, signed release build and signing-certificate continuity are required. Shader math and render behavior are unchanged; this release raises the parameters actually used within the existing shader limits. No FPS, latency, thermal or power improvement is claimed. A wider Native search may lower generated-frame rate on devices near the deadline; the stable source-frame fallback remains in place. Real-device Native/Performance validation on at least two GPU families remains mandatory.


## 1.5.1 — overlay settings persistence and build/verification repair

- Persist the in-game FPS-counter choice: `CaptureService.updateLiveSettings` omitted `fps_counter`, so panel counter changes were lost on the next session and a later settings sync could revert them mid-session.
- Keep the panel's input/output diagnostics independent of the optional floating counter through an explicit `MotionEngine.setPanelMetricsEnabled` switch driven by panel open/close.
- Re-apply the configured EGL swap mode after `EGL_CONTEXT_LOST` recovery instead of hardcoding interval 0, so "Force VSync" is preserved.
- Re-assert the overlay's "Show original" suspension hold after capture visibility and resize updates, so comparison no longer renders into a hidden surface.
- Reconcile an open panel when the counter is changed externally, hide the target-FPS heading together with its grid in fixed-multiplier mode, keep identical switch-rollback protection on every failed apply, and give the draggable FPS counter a real tap action and accessible label.
- Align the Windows source suite with Linux (three Java tests and ten Python guards were missing) and register the capture-prompt guard in both suites after updating it to the API 34+/37 contract.
- Support non-ASCII checkout paths on Windows: relative wrapper classpath in `gradlew.bat`, relative `javac` source paths and UTF-8 Python I/O in the verification scripts, and `android.overridePathCheck=true` for this NDK-free app.
- Make `:app:verifyBuildParity` work from non-ASCII Windows paths by staging legacy `aapt2` inputs in an ASCII temporary directory and passing relative paths to the Android JDK image builder, `javac`, `jar`, `d8`, `zipalign` and `apksigner`.
- Untrack `gradle/gradle-daemon-jvm.properties`, which pinned a JDK 25 daemon toolchain against the documented JDK 17 baseline.
- Correct the Android 14 (API 34) baseline across docs and the website, describe the two shipping Native/Performance modes instead of retired Quality/Balanced profiles, and refresh stale versions, broken links, CI artifact names and F-Droid draft metadata.
- Add regressions for counter persistence, panel-metric independence, VSync restoration, comparison-hold re-assertion, target-label visibility, switch rollback and `app_release_version`/`versionName` parity.

Validation: Linux and Windows source suites, Android unit tests, lint, build parity, signed release build and signing-certificate continuity are required. The renderer, shaders, capture resolution and motion-search quality are unchanged; no FPS, latency, thermal or power improvement is claimed. Real-device checks of the counter toggle across sessions, panel metrics with the counter off, comparison during app background/foreground, forced VSync after context loss and sustained load remain mandatory.


## 1.5.0 — in-game overlay redesign

- Rebuild the in-game quick panel around live input FPS, generated output FPS, display refresh rate and an explicit waiting/live/original state.
- Replace the target-FPS dialog with an inline non-modal grid so game focus is never handed to a separate picker window.
- Add a two-step Stop Motion FG action, outside-tap dismissal and clearer separation between essential and advanced controls.
- Keep diagnostic FPS metrics visible in the panel even when the optional floating FPS counter is disabled.
- Preserve the experimental-engine preference when changing any live overlay setting.
- Reconcile externally changed settings with the open panel, without rebuilding the window when the active values already match.

Validation: Linux and Windows source suites, Android unit tests, lint, build parity, signed release build and signing-certificate continuity are required. Real-device touch, rotation, scaling and capture pass-through checks remain mandatory.


## 1.4.9 — render-fence pacing optimization

- Remove the duplicate 1–2 ms Handler retry loop that re-entered the frame scheduler while a render-fence write slot remained busy.
- Resume pending rendering from the shared non-blocking GPU completion poll when the slot becomes reusable.
- Keep the existing bounded 2–4 ms fence timer, coalesced completion polling and zero-timeout GLES checks.
- Preserve shader math, Native/Performance quality paths, device budgets, Android 14+/GLES 3.0 compatibility and the 1.3.0 fallback.
- Add a source regression guarding against duplicate short-interval retry scheduling.

Validation: release CI must pass Linux/Windows source regressions, Android tests, lint, build parity and signed release/certificate checks. Real-device FPS, latency, thermal and power changes remain unmeasured.

## 1.4.8 — Compose and GPU completion polling tune-up

- Memoize Compose Dynamic Color and Material palette derivation.
- Avoid redundant visibility/alpha writes in the game overlay while retaining the EGL output surface.
- Coalesce render-fence polling and use a bounded cadence derived from the active frame budget.

Validation: the published 1.4.8 CI run passed Linux, Windows and release jobs. Physical-device benchmarks remain separate.


## 1.4.0 — custom GLES frame-generation engine

- Make the independently developed OpenGL ES 3.0 engine the default frame-generation backend on supported Android 14+ devices: GPU luma extraction and pyramids, bidirectional coarse-to-fine optical flow, forward/backward consistency maps and phase-aware reconstruction.
- Add runtime capability and framebuffer-format probes, a bounded GPU-memory preflight, non-blocking timing warm-up, source-pair freshness checks and measured-cost deadline admission.
- Keep the 1.3.0 renderer as an automatic rollback path. During warm-up, a deadline miss or an unsupported configuration, Motion FG presents genuine source frames or returns to the stable renderer instead of blocking the output queue.
- Enable the 1.4 engine by default for new and upgraded installations unless the user has explicitly switched it off. Keep the setting available for manual fallback.
- Require Android 14 (API 34)+ and OpenGL ES 3.0; no root, Magisk or model-specific allow-list is required.
- The maintainer confirms the planned device-test cycle was completed before this stable release. No fabricated FPS multiplier or universal DLSS-equivalence claim is made.

## 1.4.0-rc.1 — custom GLES engine validation preview

- Publish the first opt-in candidate of the independently owned GLES 3.0 frame-generation backend: luma pyramid, bidirectional coarse-to-fine optical flow, confidence/consistency maps and phase-aware reconstruction.
- Add bounded GPU-memory preflight, runtime framebuffer-format probes, non-blocking timing warm-up and a measured-cost deadline gate. When the pipeline is cold, input is stale or mandatory work cannot fit, preserve real source-frame output.
- Keep the 1.3.0 renderer as the default production path and rollback backend; the 1.4 engine is disabled by default and is enabled explicitly in settings.
- Require Android 14 (API 34)+ and OpenGL ES 3.0; no root or model-specific allow-list is used.
- This is a device-validation preview. Cross-vendor GLES shader execution, visual A/B, sustained thermal/power testing and measured latency/FPS comparisons remain open. No performance uplift or DLSS parity is claimed.

## 1.2.1 — source-bounded frame pacing and stale-queue shedding

- Keep adaptive content time anchored to the last genuine source frame when no valid source pair is available. The scheduler no longer advances beyond known input content while it waits for the next capture, preserving the full future interpolation interval instead of consuming it without a second endpoint.
- Detect input frames that have waited in the engine/render queue longer than the larger of three output periods or half the estimated source cadence. Promote those frames as genuine source images rather than launching a costly optical-flow pass on already-stale input.
- Keep fresh source pairs on the existing bidirectional, confidence-aware reconstruction path; preserve normal phase progression, Native/Performance budgets and target cadence.
- Expand adaptive jitter coverage to 165 source/target combinations, including 8–45 FPS input and 15–45 FPS output, and add a deterministic stale-queue regression.
- No shader, capture-resolution or motion-search quality reductions are introduced without device A/B evidence.

Test device: all physical-device testing and performance profiling are conducted on **POCO F4 GT**. Linux and Windows CI are supplementary and do not replace this handset validation.

Validation: Linux and Windows CI must pass scheduler, queue-age, optical-flow regression, runtime integrity, Android lint and build parity. A POCO F4 GT run is required to establish whether queue shedding reduces visible stutter under real GPU load; no FPS uplift or complete stutter elimination is claimed before measurement.

## 1.2.0 — full interface refresh, overlay input and render stability

- Rebuild the game and video dashboards with a clearer output-target hero, live/standby status, grouped settings and refreshed visual hierarchy.
- Redesign the in-game quick panel into live-status, generation, image-processing and capture sections.
- Move the draggable FPS counter into its own touchable accessibility window while keeping the full-screen presentation host non-touchable for game input pass-through. Persist and clamp its position.
- Debounce accessibility window events and temporarily yield the generated EGL layer to Android System UI (including OEM volume/shade panels). Ignore persistent focused status/navigation windows; keep the in-game controls bubble visible and keep MediaProjection, EGL and the GPU worker running. Only explicit original-frame comparison suspends rendering.
- Drive adaptive output from Choreographer display-vsync callbacks instead of Handler millisecond timers. Commit the content clock and output deadline together only after a successful frame submission, and account for expired output periods after late callbacks.
- Add adaptive EGL swap-backpressure handling using EMA/hysteresis and Choreographer-paced staging; preserve the selected target FPS.
- Preserve device-aware Native/Performance budgets, stall-safe cadence estimation and demand-driven luminance work.
- Add regression coverage for touch routing, system UI coexistence, swap backpressure, runtime integrity and Linux/Windows builds.

Validation: Linux and Windows CI pass. Physical Xiaomi testing remains required. No FPS uplift, latency reduction or thermal improvement is claimed until measured on-device.

## M5.18 — device memory budgets, stall-safe cadence and demand-driven motion work

- Add a hard per-mode source-canvas pixel budget on top of the existing capture-scale and GLES max-texture constraints. Standard, low, constrained and extreme tiers receive progressively smaller Native/Performance budgets; software renderers are capped to 393,216/262,144 source pixels respectively.
- Keep three source slots in both modes. A two-slot ring can hold the current front frame and active interpolation pair simultaneously, leaving no destination for the next capture; the scheduler would drop captures and reduce source cadence. Memory pressure is handled by the pixel budget instead.
- Make luminance-pyramid generation demand-driven. The two downsample passes are skipped when the current source interval has no synthetic presentation phase (1x playback or an adaptive target already met by the source). The first actual interpolated pair still builds missing luma data on demand.
- Stop a single long source-frame gap from retraining the cadence estimator. Faster cadence changes are adopted immediately; a slower cadence is learned only after two consistent long intervals. An isolated stall therefore remains a discontinuity and is shown using a real source frame instead of being warped across a large time gap.
- Reduce Performance interpolation sampling cost: use a four-diagonal edge gate, four-neighbour HUD temporal test and a bounded 2x2 motion-support candidate set. Native retains the denser cardinal/diagonal contour checks, subpixel vector reconstruction and full edge-gradient conflict resolution.
- Treat a zero `GL_MAX_TEXTURE_SIZE` query as unknown rather than as a two-pixel texture limit; the independent pixel budget still bounds the capture canvas.
- Add source/numerical regressions for conditional luma demand, stall handling, capture-ring capacity, pixel budgets, aspect preservation and a 1,152-case simulated device matrix.

Validation: Java scheduler/policy tests, 77 source/target jitter combinations, all 1,152 simulated profile/device combinations, source/lifecycle/UI guards, M4.2–M4.19 optical-flow binary32/equivalence regressions and M4.28 runtime integrity passed in separate or grouped runs. Ten fragment shaders compiled and linked in a headless GLES 3.0 context; `capture_yuv.frag` was skipped because the host Mesa/ANGLE renderer does not expose `GL_EXT_YUV_target`. The one-process `verify.sh` run exceeded its 300-second execution ceiling; the slow groups were completed separately. No fresh APK, physical-device FPS/latency/thermal benchmark or Adreno/Mali image A/B is claimed.

## M5.17 — device-aware profiles, lower latency and memory fallback

- Add four device budget tiers based on Android memory class/low-RAM status, CPU cores, GLES texture limit and GL renderer string. No vendor clock-rate assumptions are made.
- Native starts one motion-grid tier denser than the detected device tier where memory permits; Performance starts at the conservative tier and uses the fast path. Both remain bounded by four preallocated grid levels.
- Per-tier capture scales: Native 100/88/74/56%; Performance 85/76/60/42% for standard/low/constrained/extreme. Capture allocation retries smaller sizes when needed.
- Fine motion-grid steps: Native 6/16/24/32 px; Performance 16/22/30/40 px. Analysis caps also step down with the device class.
- Skip expendable frame-probe queries on Performance, software renderers and constrained hardware. Frames enter the scheduler without waiting for the probe; luma pyramids are prefetched at capture.
- Apply live profile/canvas changes as one GPU-thread reconfiguration; same-mode selection remains allocation-free.
- Keep source-frame output available when no motion grid can be allocated, with an explicit degraded-mode notice. This is not frame generation; renderer requires GLES 3.0.

Validation: Java/Python source and numerical test groups passed separately, including M4.2–M4.19 optical-flow equivalence tests. Aggregate `verify.sh` exceeded the environment execution ceiling in the slow exhaustive section. No Android APK build, physical-device benchmark or Adreno/Mali A/B validation is claimed.

## M5.16 — Two processing modes and reduced GPU reconfiguration

- Consolidate the user-facing quality controls into exactly two modes: **Native** and **Performance**. The separate FAST/Precise selector and the former Quality/Balanced choices are removed from the Compose and retained Java game/video screens, game overlay, and video export UI.
- Native uses 100% capture resolution, precise motion search, a 6-pixel fine grid, a 32-pixel coarse grid, and a 1080-pixel short-axis motion-analysis cap. Performance uses an 85% capture scale, the fast motion path, an 18-pixel fine grid, a 48-pixel coarse grid, and a 900-pixel analysis cap. Explicit custom-canvas dimensions continue to take precedence over profile scaling.
- Keep the existing persisted profile IDs stable: old Quality/Balanced values (1/2) migrate to Native; old Performance (3) remains Performance. The legacy motion-quality preference is retained only as migration metadata and is derived from the selected mode.
- Make re-selecting the active mode allocation-free: if automatic load shedding has moved to a coarser prepared tier, selecting the same mode simply activates the preallocated base tier instead of deleting and rebuilding the motion textures.
- Ensure offline video export explicitly configures the same selected processing mode as live game capture.
- Remove obsolete Quality/Balanced/FAST/Precise labels from active resources, update English/Russian guidance, and add source guards for two-mode persistence, mode migration, and no-reallocation reselection.

### Validation limits
- The complete source regression suite passed when run in groups: scheduler/jitter, GPU/thermal budgeting, interpolation/artifact tests, flow-search equivalence regressions M4.2–M4.19, UI/lifecycle/build-parity guards, and runtime SHA-256 integrity. The single aggregate `verify.sh` run exceeded its 300-second execution ceiling; its slower exhaustive groups were run separately and passed.
- Gradle 9.8.0 could not be downloaded because `services.gradle.org` failed DNS resolution. No Android SDK is installed in this environment, so no fresh APK, Android device test, or Adreno/Mali performance benchmark is claimed.
- Native/Performance are processing profiles, not DLSS/LSFG equivalents. MediaProjection still supplies only the composited image, without game-engine depth or motion vectors.

## M5.15 — Full-resolution Quality profile and higher-precision motion fields

- Raise the Quality capture profile from 67% to 100%; it now retains the complete MediaProjection image instead of discarding source detail before interpolation. Capture-buffer resizing remains deferred until the next capture session to avoid rebuilding live Android/GPU surfaces.
- Densify Quality optical-flow analysis to a 6-pixel fine grid, a 32-pixel coarse grid, and a 1080-pixel short-axis analysis cap. The existing GPU/thermal budget can still move to a preallocated coarser tier when the device cannot sustain the workload.
- Add reversible companding to RGBA8 motion-vector storage when RGBA16F render targets are unavailable. It allocates more 8-bit codes to small/medium motion, then decodes before warping and validation; RGBA16F retains its direct encoding path.
- Improve Quality contour-conflict handling when both competing warped samples are individually high-confidence but disagree photometrically, reducing the chance of blending unrelated foreground/background vectors.
- Add a numerical/source regression for the compact motion-vector codec, including monotonic inverse mapping and quantization-error comparison. This is a precision improvement to the existing optical-flow pipeline, not a neural model or an image-quality certification.

### Validation limits
- Source and host-side tests do not establish parity with DLSS Frame Generation or Lossless Scaling. This renderer still receives only the composited MediaProjection image and has no game-engine depth buffer, engine motion vectors, or separate HUD-less/UI inputs.
- No physical Android device, Adreno/Mali GPU A/B capture set, long-duration thermal run, or golden-frame SSIM benchmark was available in this environment. The full-resolution Quality profile can exceed the budget on lower-end devices; adaptive grid thinning and capture-allocation fallback remain safety mechanisms, not a guarantee of a fixed FPS.
- No APK build is claimed unless the Android SDK and Gradle wrapper are available and the build succeeds.


## M5.14 — Quality reconstruction and allocation-free adaptive grid switching

- Integrated the previously documented 3×3 spatial support into the QUALITY optical-flow reconstruction path. FAST retains its cheaper 2×2 support; endpoint refinements also remain on the lower-cost path.
- Added symmetric contour-gradient checks before resolving competing warped endpoints, with conservative confidence/mismatch thresholds to avoid asymmetric edge decisions.
- New installations now default motion quality to QUALITY; an explicitly saved FAST/QUALITY preference is preserved.
- Preallocate the permitted motion-grid tiers when the capture size or processing profile changes. GPU/thermal tier changes now select prepared textures instead of deleting and reallocating them during a stream.
- Queue automatic tier switches until a source-pair boundary, before the next flow estimate. If the device cannot allocate an additional tier, retain the highest successfully prepared tier; if the base grid cannot be allocated, keep source-frame presentation available.
- Added mode-policy, numerical/source guards and runtime SHA-256 pins for the new policy class and modified render path. Source-level regressions pass; actual GL shader compilation, frame-quality A/B tests and device performance were not available in this environment.

## M5.13 — Android 13 baseline and adaptive 15 FPS floor

- Lowered the packaged minimum SDK from API 34 to API 33 (Android 13) in Gradle and both legacy packaging paths. The Android 14 single-app MediaProjection picker remains API-gated; Android 13 continues to use the standard consent flow.
- Lowered the adaptive output target floor from 24 to 15 FPS across the shared policy and frame scheduler. Added 15 FPS to the main and in-game target selectors.
- Added regression checks for the 15 FPS scheduler deadline, display-aware budget and Android 13/14 capture path separation.
- No motion-estimation shader, interpolation kernel, or GPU algorithm was changed in this compatibility/scheduling increment.

## Unreleased — M9 adaptive cadence and capture latency

- Adaptive generation now runs on a carried content clock: the presented source instant advances by exactly one target period per displayed frame and a fractional remainder carries into the next pair. Duplicate and skipped phases no longer accumulate at any source/target ratio; on the synthetic 13 source x 5 target matrix the duplicate count for a 10 FPS source at a 60 FPS target dropped from 25 to 0, and content jumps across the matrix from up to 234 to 0. Details: `docs/history/milestones/M9-ADAPTIVE-CADENCE-AND-CAPTURE-LATENCY-RU.md`.
- Removed the six-phase quantisation of the adaptive phase. A source slower than target/6 previously reused the same six pictures per interval, which reads as stepped motion.
- Capture no longer waits for the frame-change probe. A captured frame enters the scheduler immediately after `updateTexImage`; the `GL_ANY_SAMPLES_PASSED` verdict is read non-blockingly afterwards and can only restart an unusable stream. Previously every frame arrived one capture interval late, so reconstructed output was built from content two source frames old.
- The luminance pyramid for optical flow is now built at capture time (`GlVideo.prefetchLuma`) instead of on the first tick of a pair, moving two full-resolution downsample passes off the critical path. It touches only its own capture slot, so the motion field used by the displayed frame cannot be disturbed.
- At the M9 stage, `RenderSettings.legalTarget` accepted any integer 24-240 and the UI presets were 48/60/72/90/120/144/165/180/200/240. The later M5.13 compatibility follow-up supersedes that range: the current floor is 15 FPS and the current presets are 15/24/30/45/48/60/72/90/120/144/165/180/200/240.
- Detail capture presets (Native, Quality) analyse motion at up to 900 lines instead of 720, a 1.56x vector-grid increase where moving silhouettes need it most. Balanced and Performance keep 720, and automatic load shedding still reduces density on sustained overload.
- Added `CaptureLatencyPathSourceSmokeTest` and extended `AdaptiveFramePacerSmokeTest` with the full source/target cadence matrix.

## 1.1.1 — FG-only cleanup + M5.10 (2026-11-25)

- Removed the experimental FSR EASU/RCAS, Qualcomm SGSR2, EASU gather, and associated spatial/temporal reconstruction shaders from the active runtime.
- Kept the established optical-flow pipeline: luma pyramid, multi-scale motion estimation, forward/backward reliability, scene-cut guards, bidirectional interpolation, and ordinary `GL_LINEAR` output sampling.
- Refined screen-space HUD protection with eight-neighbour 3×3 temporal support and Sobel-like edge agreement; animated HUD changes use the nearest genuine capture rather than blending two glyph shapes.
- New installations default to Native capture detail; an explicitly saved capture profile remains unchanged. Allocation fallback still reduces capture size only when buffers cannot be allocated.
- No new third-party rendering dependency or native Vulkan backend was introduced.

## 1.1.1 — M5.8

- Added a GLES 3.1+ FSR EASU `textureGather` fast path with the existing GLES 3.0 `texelFetch` path retained as automatic fallback.
- EGL context preference is now GLES 3.2, then 3.1, then 3.0.
- Added a synthetic gather-order equivalence regression test and explicit runtime SHA pins for the two new shader assets.

# Changelog

## M5.7 — FSR1 RCAS reference-conformance correction (2026-11-25)

- Corrected the RCAS clipping limiter to use ring-only min/max and the center-luma lower-limiter multiplier from AMD's 32-bit FSR1 reference.
- Kept the optional M5.6 normalized cross high-pass noise gate opt-in.
- Added finite guards for normalized SDR black/white edge cases and a deterministic 20,000-sample conformance/property test.
- EASU remains on the GLES 3.0 12-fetch path; no unmeasured gather-only GLES 3.1 variant was introduced.


## M5.6 — FSR RCAS noise-aware sharpening (2026-11-25)

- Добавлен отдельный opt-in режим FSR 1 EASU + RCAS с noise-aware ограничением силы RCAS sharpening-lobe.
- Стандартный FSR оставляет gate выключенным; существующие настройки не меняются автоматически.
- Оба FSR-режима сохраняют общий fallback на bicubic; GSR2 и другие фильтры не затронуты.
- Добавлен синтетический smoke test и runtime SHA-256 pin.


## [1.1.1] — 2026-11-24

This maintenance update improves live overlay state synchronization and prepares a cleaner public repository. It is not a device-certified performance release.

### Changed
- Synchronize effective render settings from the capture service back to the active in-game overlay after a live change.
- Avoid rebuilding the quick-settings panel for ordinary preset/FPS changes; reserve panel reconstruction for resource/layout changes.
- Debounce accessibility-window inspection during notification shade, volume panel, and IME transitions.
- Add host-side source guards for live-setting synchronization and system-window coexistence.
- Add a bilingual static project website, GitHub Pages deployment workflow, architecture/validation/security docs, and public-repository hygiene rules.

### Validation limitations
- These source guards do not prove that every Android skin passes notification, volume, gesture, or input-through tests. Physical-device validation is still required.
- No new optical-flow or interpolation thresholds were changed without matched game captures and golden-frame comparisons. HUD ghosting, particles, disocclusion, and scene-cut artifacts remain known capture-based limitations.
- No Android APK build, signed release, Adreno/Mali performance run, or physical-device test is claimed by this source preparation.

## [1.1.0] — 2026-11-24

This release consolidates the RC9 stabilization work and makes the remaining validation limits explicit.

### Changed
- Restrict the adapted SGSR2 pass to original SDR capture frames; generated phases stay on the established temporal/scaler path.
- Add an optional Android PerformanceHintManager session on the render worker, with a fail-closed fallback when the API/session is unavailable.
- Bound per-packet direct audio-buffer allocation during video export and report allocation failure through localized errors.
- Update release documentation to state Android 14+ minimum support, MediaProjection consent behavior, capture/overlay latency, display-refresh limits, and the absence of engine motion/depth inputs.
- Add tag-based signed-release CI, contribution guidance, issue forms, and a draft F-Droid metadata record.

### Validation limitations
- No claim of device-certified crash-free lifecycle, Adreno/Mali GPU budgets, golden-frame SSIM, or ≤40 ms A/V synchronization is made by this source package.
- SGSR2 remains an adapted capture-based path, not a full engine integration. The canonical eight-point upstream integration contract was not present in the supplied source archive.
- Android device tests and physical-device performance/quality measurements remain release gates for a production-quality claim.


## M5.2 — Vulkan decision gate and ANGLE evaluation tooling

- Added a reversible Android 15+ ANGLE selection helper for testing the current GLES renderer through the optional ANGLE/Vulkan layer.
- Profile capture now records the requested graphics path and observed GL renderer identity; ANGLE captures are rejected unless the renderer string confirms ANGLE.
- Matched profile validation reports backend/renderer metadata and rejects mixed backends within a capture set. Legacy profile sets without backend metadata remain comparable only when both sides omit it.
- No production renderer, GLSL, image reconstruction, capture, or upscaling code changed. Native Vulkan migration remains gated on matched device evidence.


## M5.5 — Predictive HUD/text pixel preservation

- Applied the conservative same-UV static-pixel guard to the predictive `forecast()` branch, which previously returned before the regular M5.3 guard.
- The guard requires significant source motion, a mismatching warped sample, sufficient flow confidence and stable same-UV source color.
- Added source and synthetic-gate regression coverage; no extra texture or render pass is introduced.
- Quantitative visual improvement remains subject to matched physical-device captures.


## M5.4 — SGSR2 spatial upscale for generated frames

- Generated/interpolated frames can now use SGSR2 spatial reconstruction after Motion FG completes source-resolution interpolation.
- Added an explicit spatial-only shader mode with a forced history reset; generated images do not reuse capture motion vectors or contaminate SGSR2 temporal history.
- Spatial-only output skips previous-history sampling and temporal box-variance/exponential work while retaining the five-tap spatial filter and local color clamp.
- Genuine captured frames continue using the existing motion-aware SGSR2 temporal path.
- Added source-level regression coverage and kept the existing GLES/bicubic fallback when SGSR2 is unsupported or fails.
- Device image-quality and performance validation is still required; this change makes the path available but does not claim a measured FPS or quality gain.


## M5.3 — Static HUD/text pixel preservation

- Added a conservative same-UV source-pixel guard in the interpolation shader to preserve fixed HUD/text pixels when the background motion warp produces disagreeing samples.
- Added synthetic regression coverage and included the shader in the post-M4.28 exact runtime pin.
- No Vulkan backend or unmeasured upscaler change is claimed; device visual/performance validation remains required.

## M5.7 — FSR1 RCAS reference-conformance correction

The RCAS clipping limiter now uses the four-neighbour ring min/max and AMD's luma-based lower-limiter multiplier, keeping the center sample out of the ring extrema. The optional M5.6 noise gate remains opt-in and follows the reference normalized cross high-pass detector. Safe denominator guards remain for normalized SDR edge cases. EASU is intentionally unchanged: its 12 explicit `texelFetch` samples preserve the GLES 3.0 path; a gather-based fast path is deferred until it can be compiled and measured on GLES 3.1 hardware. See `M5.7-FSR1-RCAS-REFERENCE-CONFORMANCE-RU.md`.
