> **M5.18 optimization update:** hard per-device capture pixel budgets, triple-buffered source ring in both modes, demand-driven luma pyramids, isolated-stall-safe cadence estimation, and reduced Performance shader sampling. See `M5.18-VALIDATION-REPORT-RU.md` for validation details and limits.

# Motion FG for Android

[Website](https://lsiwo.github.io/motionfg-android/) · [Русский](README.ru.md) · [Release notes](RELEASE_NOTES.md) · [Architecture](docs/ARCHITECTURE.md) · [Frame-generation UI guard](M5.10-HUD-STRUCTURE-GUARD-RU.md) · [Publish source](GITHUB-PUBLISH-RU.md)

Motion FG generates intermediate frames for Android games and videos. It does not ship an AI/spatial upscaler or sharpening stage. Game mode draws generated frames over the selected app; video mode exports an MP4. OpenGL ES runs motion estimation, frame reconstruction and color conversion on the device GPU.

## Install

Download `MotionFG-Android-1.1.1.apk` from the repository's **Releases** page. Motion FG supports Android 13 (API 33) and newer. Real-time graphics processing uses OpenGL ES 3.0; there is no vendor/SoC whitelist or pre-capture hardware gate. Android 14+ provides the single-app capture picker. Android 13 uses the standard MediaProjection screen-capture consent flow, which may capture the full display depending on the OS build. Every capture session requires fresh user consent. If Android hides the accessibility switch after sideloading, open **App info → ⋮ → Allow restricted settings**.

Use **Language** in the app to choose English, Russian, or the system language. **About** links to this project.

## Game mode

1. Open **Game**, tap **Enable overlay**, and enable the Motion FG service in Android accessibility settings.
2. **Adaptive generation** is enabled by default. Choose an output target from 15–240 FPS. Turn it off to use fixed ×1–×6 multipliers. Choose a capture-resolution profile, tap **Select game**. On Android 14+ choose **A single app** in the capture prompt; on Android 13 approve the standard screen-capture flow, which may include the full display.
3. Tap the draggable **FG** button to adjust adaptive mode and target FPS, fixed multiplier (when adaptive mode is off), capture profile, input FPS limit, or low-latency mode. Use **Show original** to compare with the game directly.
4. Stop processing from the Android capture indicator, the notification, or the app.

The input FPS limiter supports Auto, 24, 30, 45, 60, 90 and 120 FPS; Auto follows the measured capture cadence.

The counter shows **game / output FPS**: accepted unique game captures / output frames whose GPU work has completed (confirmed by GPU fences). Adaptive mode keeps a fixed output-timer cadence independent of input cadence, interpolates between available source frames, and holds the latest image when the source stalls. Holding a frame does not invent new motion information. If the selected target exceeds the display mode, the GPU may render faster than the panel can scan out; the counter reports generated render frames, not guaranteed physical scan-out. Visible presentation remains bounded by the display and Android compositor.

The renderer requests `eglSwapInterval(0)` so its EGL swaps do not intentionally wait for VSync. Android SurfaceFlinger still controls physical display scan-out and can limit the visible refresh rate.

Automatic GPU load control watches the time from output submission until the existing GPU fence is observed complete. This is a conservative completion-latency signal, not a measurement of shader execution time. Under sustained pressure it can coarsen the motion-analysis vector grid across up to four preallocated levels from the device's startup tier; it does not allocate textures mid-pair. Recovery is deliberately slower than degradation to avoid oscillation. Choosing a profile resets automatic adjustment to that device's safe startup level.


| Mode | Capture resolution | Motion analysis | Purpose |
| --- | ---: | --- | --- |
| **Native** | 100/88/74/56% by standard/low/constrained/extreme device tier | Precise search; 6/16/24/32 px fine grids and 32/48/64/88 px coarse grids; analysis caps 1080/960/720/540 px | Highest available source detail; starts one tier denser than the detected device floor where allocation permits |
| **Performance** | 85/76/60/42% by device tier | Fast search; 16/22/30/40 px fine grids and 44/60/80/104 px coarse grids; analysis caps 900/800/600/420 px | Lowest compute path; starts at the conservative device floor |

Only these two processing modes are exposed. The independent FAST/Precise selector is removed: Native automatically uses precise motion search, while Performance uses the lighter fast path. Previously saved Quality and Balanced values migrate to Native; the former Performance value is retained. An explicitly configured canvas width/height takes precedence over the mode's capture percentage. Device tier is derived from Android memory class/low-RAM status, CPU cores, GLES maximum texture size and renderer string. If a desired grid cannot be allocated, the renderer moves to the next coarser prepared tier. Re-selecting the active mode restores its available baseline without allocating textures again.

A live profile switch updates capture geometry and motion analysis together on the GL worker. These modes control source capture scale and motion-analysis density; they do not enable a separate spatial upscaler. Output uses ordinary `GL_LINEAR` sampling, which cannot restore details lost when the input capture was reduced. If minimum flow buffers cannot be allocated, the app keeps presenting original source frames and reports degraded mode; that fallback is not generated-frame interpolation. The renderer requires GLES 3.0, so no frame-generation guarantee is possible on devices without it.

The requested custom canvas accepts dimensions from 160 to 16384 pixels. The effective buffer is adapted to the GPU maximum texture size and an 8.29-megapixel memory budget; if allocation fails, the engine retries progressively smaller capture sizes. Motion FG captures the selected game's finished image. At different source and screen aspect ratios, the image scales along each axis to keep all four edges visible.

**×1** disables frame generation. **×2**, **×3**, **×4**, **×5**, and **×6** set target multipliers. Low-latency mode changes scheduling so a fresh source pair can replace stale phases sooner. Reconstruction itself stays between two real captured frames and does not extrapolate beyond the newest source frame. During GPU overload, the renderer drops expired phases. The overlay can temporarily reveal the original game and recover automatically.

### M5.17 — device-aware Native/Performance budgets

- Classify hardware conservatively from Android memory class/low-RAM, CPU cores, GLES maximum texture size and GL renderer string.
- Native starts one grid tier denser than the detected class when resources allow; Performance starts at the conservative floor and skips optional frame-probe queries.
- Capture scales are adjusted by device tier; four motion-grid levels are prepared before rendering and switched without mid-pair allocation.
- Capture enters the scheduler without waiting for the optional probe; luminance pyramids are prefetched on capture. Live profile changes rebuild capture geometry and flow grids in one GPU-thread transaction.
- When the minimum flow buffers still cannot be allocated, the app retains source-frame output with a degraded-mode notification. This is not frame generation. GLES 3.0 remains a hard renderer requirement.

### Frame generation method

Motion FG does not currently use a neural model. It receives completed frames through Android MediaProjection and estimates motion on the GPU. A two-scale search matches local image patches; forward/backward consistency and a reliability map reject uncertain motion. Native uses the denser motion grid. When renderable RGBA16F is unavailable, M5.15 stores motion vectors in RGBA8 with reversible nonlinear quantization, giving small and medium displacements more representable codes while retaining the direct half-float path on supported GPUs. RC9 adds edge-aware motion-field reconstruction: near high-contrast boundaries it favors vectors whose warped samples and confidence agree, rather than blindly averaging foreground and background motion. When warped samples disagree strongly, it selects one real source observation to avoid doubled contours. The motion grid is denser, at a higher GPU cost. Since MediaProjection does not provide a game's motion vectors or depth buffer, blur, particles, transparency, hard occlusions and scene cuts can still cause errors.
HUD protection uses two conservative signals: same-coordinate stability for fixed elements, and local temporal/edge consistency for changing or translucent elements. Animated digits and icons are selected from the nearest real capture rather than cross-faded; this avoids many doubled glyphs but can make a fast UI animation step instead of smoothly morphing. Fully transparent, rapidly moving or scene-camouflaged UI can still be misclassified.

The fixed ×2–×6 path is not AMD FSR 3 Frame Generation. The ×6 ceiling means up to five inserted frames per source frame; ×5/×6 can overload mobile GPUs. Adaptive mode uses an independent 15–240 FPS timer grid and derives motion phase from source timestamps. When input is slower, the engine synthesizes intermediate phases from the available pair; when the game stalls, it repeats the latest image rather than inventing motion. This stabilizes the scheduler cadence, but does not guarantee that many unique frames or that the panel scans out at the selected rate: GPU capacity, thermal limits, driver behavior, and display refresh all apply.

## Video and HDR

Open **Video**, choose a source, and set the frame multiplier, maximum output size, and color mode. The selected size is a ceiling: the export never enlarges a source video. Export follows the source timing and preserves its orientation and aspect ratio. You can copy the first audio track when MP4 supports its codec.

- Game output can use SDR, HDR10 PQ, or scRGB. The **FG** panel reports the negotiated format and lets you adjust SDR white in HDR mode.
- Video export tries hardware H.264/HEVC first, then compatible software codecs when they support Surface input and the requested format. Software encoding/decoding can be substantially slower. **Auto** follows the input's dynamic range. The available resolution, frame rate, and HDR combinations depend on the device's codecs and GPU driver.

## Historical milestone notes

Milestone notes below are retained as development history. References to FSR, SGSR2, EASU, RCAS, bicubic/temporal scalers, or their fallback paths describe earlier experimental revisions only; those implementations, shaders, vendor source and UI selectors are not part of the current runtime. The current pipeline is frame generation plus ordinary output sampling and the M5.10 screen-space HUD guard.

## M3.1 — thermal adaptation

During capture, Android thermal status is an additional adaptive-quality signal. MODERATE/SEVERE reduce optical-flow analysis density; after cooling, quality recovers gradually. GPU and thermal limits are combined without changing capture resolution, FPS, HDR, or SoC clocks. See `M3.1-ANDROID-THERMAL-ADAPTIVE-QUALITY.md`. This is the device-wide system status, not a direct CPU/GPU temperature reading.

## M5.10 — screen-space HUD structure guard

The active renderer now has one frame-generation path and no vendor-specific spatial upscaler or sharpening pipeline. Static HUD pixels are kept at their screen coordinates when the underlying scene moves. Animated HUD pixels are detected from all eight neighbours in a 3×3 window; semi-transparent edges use Sobel-like orientation and magnitude agreement. When the UI state changes, the renderer uses the nearer real capture instead of blending two glyph states into a ghost. The heuristic also protects changing UI when the game scene is stationary. MediaProjection still provides a flattened image, so game UI layers cannot be isolated perfectly. See `M5.10-HUD-STRUCTURE-GUARD-RU.md`.

## Technical limits and validation status

- Motion FG receives completed app images through MediaProjection. Android does not expose another app’s engine motion vectors, depth buffer, camera matrices, separate HUD layers or temporal jitter. Motion is estimated from image content; this is not DLSS, FSR 3 Frame Generation, or AFMF and cannot provide their engine-level inputs.
- Capture, GPU processing, Android composition, and the overlay add latency (typically at least one or two frame intervals). Low-latency scheduling trades temporal smoothness/phase coverage for fresher source frames; it does not remove capture latency.
- Generated FPS is not physical panel refresh. SurfaceFlinger and the display refresh rate bound visible presentation; requesting a target above the panel mode does not make the panel scan out faster.
- HUD, particles, transparency, motion blur, scene cuts, and disocclusion can produce interpolation artifacts. The current source tree does not include a completed deterministic golden-frame SSIM acceptance suite.
- PerformanceHintManager is advisory. It does not guarantee CPU/GPU clocks or frame time. The current fence-completion profiler is not a per-pass GPU execution timer; no Adreno 730/Mali frame-budget claim is made without matched device measurements.
- Video codec, HDR metadata, audio passthrough, and A/V sync depend on device codec capabilities. The ≤40 ms A/V target and HEVC Main10/HDR10 behavior require device/clip validation before being treated as certified.

The 1.1.1 source release is not a claim that every hardware acceptance target has been met. See `RELEASE_STATUS.ru.md` and the validation reports for explicit outstanding device checks.

## Privacy

Game capture starts after approval in Android's MediaProjection dialog. The accessibility service hosts the overlay and checks system window bounds to give the notification shade space. Video input and export use Android's file picker. Game frames and chosen videos are processed locally. The app requests no internet permission.

## Build

The primary build uses Gradle Kotlin DSL. Use JDK 17+, Android SDK Platform 37 and Build Tools 36.0.0:

```sh
sdkmanager "platforms;android-37" "build-tools;36.0.0"
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. On Windows PowerShell use `\gradlew.bat` in place of `./gradlew`; the verification tasks use native PowerShell scripts rather than WSL Bash. Run the RC9 source regression suite, Android test lifecycle and lint with:

```sh
./gradlew :app:verifySource :app:test :app:lintDebug
```

`:app:test` is registered by the Android Gradle Plugin. The separate `:app:verifySource` task runs RC9's Java/Python/GLSL source regression suite.

The M2.5 UI uses Jetpack Compose Material 3. The three screen Activities and shared composables live in `app/kotlin`; the renderer, capture service, EGL/GLES code, video pipeline and overlay remain Java under `app/java`. `MotionOverlay` and `Ui` remain Views/WindowManager code because the in-game overlay is not part of this Compose migration.

`./gradlew :app:verifyBuildParity` also runs the retained legacy `build.sh` path. The legacy path compiles the previous Java screen implementations from `legacy/java`; the parity comparator checks matching application metadata, permissions, asset bytes, Java renderer/capture class coverage and DEX descriptors, while separately requiring the three Compose Activities and Kotlin runtime in the Gradle APK. The complete UI class sets are intentionally different. `build.sh` is a temporary parity reference, not the preferred build command.

Gradle requires JDK 17. The Android render/capture core remains Java source and uses Java 8-era language/API features; the app bytecode target is JVM 11 so it matches the Compose 1.12.x dependencies. M2.5 adds Kotlin 2.4.10 for Compose only; it does not convert the renderer or shader pipeline to Kotlin.

See [BUILD_MIGRATION.md](BUILD_MIGRATION.md) for the pinned versions, CI details and parity-test scope. `BUILD_TROUBLESHOOTING.md` contains build diagnostics. For the Windows release/signing workflow and the 1.1.1 validation checklist, see [CHECKLIST-EXECUTION-2026-11-25-RU.md](CHECKLIST-EXECUTION-2026-11-25-RU.md).

## Release-candidate status

M1 Gradle/legacy parity was confirmed by the user before M2.5. The M2.5 Compose migration has passed the local source regression suite, but this authoring environment cannot run the Android Gradle/Kotlin compiler because it has no Android SDK or Gradle distribution cache and no outbound build dependency access. A fresh M2.5 `assembleDebug`, `lintDebug`, and `verifyBuildParity` run plus POCO F4 GT lifecycle validation remain required.

## Beta feedback

Use **Open test scene** to check frame generation without starting screen capture. For GitHub issues, include the Motion FG version, device and Android build, game or video format, capture profile, generation mode, target FPS, HDR setting, and steps to reproduce.


**Note:** M3.1 includes the Android device-wide thermal-status listener. It changes only motion-analysis density; it does not read proprietary thermal zones or control governors, clocks, or voltage. Native and Performance are processing modes, not direct temperature readings.


Only the independently implemented ×6 generation ceiling from the compatibility review is retained. The unlicensed Windows DLSSG DLL and opaque NRX runtime payload have been removed from the redistributable source tree and are not part of the APK. See [APEX_INTEGRATION.ru.md](APEX_INTEGRATION.ru.md).


### Historical experiment: Snapdragon GSR 2 (RC8, removed)

An earlier RC8 revision included a Qualcomm SGSR2-derived two-pass fragment upscaler. That experiment is **not part of the current source runtime**: its implementation, shaders, third-party source and selectors were removed in the FG-only cleanup. The active renderer uses optical-flow frame interpolation and one ordinary `GL_LINEAR` output sample; this historical note is retained only to explain older changelog entries.

### M3.2 adaptive budget

M3.2 combines GPU fence-completion latency with skipped scheduler deadlines and replaced pending source frames. Adaptive output cadence follows the currently active display mode while the Surface frame-rate hint may request a higher supported mode. See `M3.2-INTELLIGENT-ADAPTIVE-BUDGET.md`.

## M3.3 — render-pipeline diagnostics

M3.3 adds bounded five-second `MotionFG` log summaries for CPU-side capture, optical-flow submission, rendering, staged copy, EGL swap, fence polling, draw-tick duration and scheduler lateness. GPU submit-to-fence completion remains a separate metric. The profiler is observational only: it does not alter quality, resolution, output cadence or thermal policy. See `M3.3-RENDER-PIPELINE-PROFILING.md` for metric semantics and the device test plan.

## M3.4 — GPU fence scheduling

M3.4 removes a duplicate non-blocking wait on the same render fence within one draw tick. Both fence slots are polled once before the next write slot is checked, so the scheduler uses the current poll result and avoids an unnecessary 1–2 ms retry from a stale readiness value. No shader, quality, capture-size, cadence or thermal policy changed. See `M3.4-RENDER-FENCE-SCHEDULING.md`.

## M3.5 — framebuffer state reuse

M3.5 adds a GL-thread-only cache for the renderer's single off-screen framebuffer. Repeated `target()` calls no longer issue redundant framebuffer binds, color-attachment changes, or viewport updates. Window-framebuffer switches are centralized, and deleting an attached texture invalidates the cached attachment before GL deletion. Existing texture storage remains reused across frames; no additional FBOs or copy passes are introduced. Shaders, HDR, scaling, cadence and adaptive/thermal policy are unchanged. Host regression tests cover state transitions and deletion invalidation; vendor GLES behavior and FPS impact still require on-device measurement. See `M3.5-FRAMEBUFFER-AND-TEXTURE-STATE-REUSE.md`.

## M3.6 — Texture Unit and Sampler Binding Reuse

M3.6 adds a per-context texture-unit cache shared by all shader programs. It avoids redundant active texture selection, same-object texture binding and repeated sampler-unit uniform writes. Texture deletion invalidates cached references before GL deletion. The existing five-second pipeline log reports skipped state calls. This is a command-count diagnostic only; no FPS gain is claimed without device measurements.

## M3.7 — shader-program state reuse

M3.7 shares one active shader-program cache across all `GlProgram` instances in a `GlVideo` EGL context. Redundant `glUseProgram` calls are skipped, while program changes, link-failure deletion and context teardown invalidate the tracked state. The existing five-second diagnostic reports `programState{useSkipped=...}`. Render passes and shader contents are unchanged; host tests pass, while Android/Adreno performance validation remains pending. See `M3.7-SHADER-PROGRAM-STATE-REUSE.md`.
## M3.8 — per-program uniform state cache

M3.8 suppresses unchanged integer/sampler, scalar, `vec2` and `mat4` uniform writes. Values are tracked independently for each linked program; only diagnostic counters are shared by the EGL context. Primitive lookup tables avoid per-frame boxing, and float comparisons use raw IEEE-754 bits. The existing five-second renderer summary can report `uniformState{intSkipped=...,floatSkipped=...,vec2Skipped=...,mat4Skipped=...}`. Shader math and pass ordering are unchanged; Android build and Adreno performance still require device validation. See `M3.8-UNIFORM-STATE-CACHE.md`.

## M3.9 — transactional GL state cache commits

- Hardened the texture-unit and framebuffer caches with two-phase transitions: state is committed only after the corresponding GLES command is issued.
- Added framebuffer bind/attachment/viewport suppression counters to the existing periodic renderer diagnostic.
- Preserved texture deletion and EGL teardown invalidation; no GL queries were added.
- Kept per-texture `glTexParameteri` initialization explicit because sampler parameters belong to each texture object. No shader, pass order, cadence, resolution, HDR or SGSR2 changes.
- Host state/source tests pass; Android build and Adreno device behavior remain to be verified.

## M4.0 — render-pass audit and safety

- Removed the redundant second SGSR2 motion-estimation call; the pre-interpolation flow result is reused by the SGSR2 pass.
- Probe queries now close in `finally`, and temporary color-mask state is restored even if a query draw fails.
- The pipeline audit retained required FSR/SGSR2 passes and asynchronous fence/probe flushes; no safe pass removal was found.
- No shader, reconstruction math, HDR behavior, frame cadence or capture resolution changed.

### M4.1 — texture allocation lifecycle

M4.1 commits render-target size keys only after successful allocation and framebuffer validation, allowing same-size retries after transient FSR/history/stage allocation failures. It adds per-context estimated 2D texture-storage diagnostics. Driver overhead and external SurfaceTexture buffers are excluded; no texture pool or shader/render-pass changes were introduced. See `M4.1-TEXTURE-ALLOCATION-LIFECYCLE.md`.


## M4.2 — shader sample reuse

M4.2 removes redundant shader sampling in three exact-equivalence cases: the already-scored center of the final flow refinement, the source pixel fetched for both presentation detail shaping and temporal history, and the same-coordinate `after` sample when coarse motion is exactly zero. The eight surrounding flow candidates and all reconstruction thresholds remain unchanged. No render pass, output cadence, capture size, HDR policy or SGSR2 contract changed. Device image comparison and Adreno bandwidth/FPS measurements remain pending. See `M4.2-SHADER-SAMPLING-REUSE.md`.

## M4.3 — exact-minimum early exit in optical flow

M4.3 returns from motion search between complete candidate tiers when the current score reaches exactly zero. Because the patch error and motion penalty are non-negative and the winner rule is strict `<`, no later candidate can improve that result. Candidate coordinates/order and all reconstruction math remain unchanged. The guard is outside the nested candidate loops to avoid adding per-candidate branching. See `M4.3-FLOW-EXACT-MATCH-EARLY-EXIT.md`.

### M4.4 — Conservative Optical-Flow Candidate Pruning

M4.4 adds a conservative partial-error lower bound to skip the remaining texture taps for candidates that provably cannot beat the current flow winner. It preserves the exact candidate set and winner rule. See `M4.4-FLOW-CONSERVATIVE-LOWER-BOUND.md` for the bound and validation limits.

### M4.5 — Expanded coarse-flow ring de-duplication

M4.5 skips expanded-ring positions that were already evaluated by the regular coarse search, while retaining every genuinely outward candidate and the existing candidate order. The geometry guard enumerates the full search perimeter; Adreno performance still needs device measurement. See `M4.5-FLOW-COARSE-RING-DEDUP.md`.
### M4.6 — Prior-flow border sample de-duplication

M4.6 removes repeated prior-flow texel reads and candidate scoring where the 3×3 prior window is clamped at texture borders. It preserves the first-occurrence order of every unique clamped address, prior decoding and the motion winner rule. The address regression enumerates 1,936 texture-size/coordinate cases; Adreno timing still requires on-device measurement. See `M4.6-FLOW-PRIOR-BORDER-DEDUP.md`.

### M4.7 — decoded prior-vector de-duplication

M4.7 skips repeated scoring when different prior texels decode to the exact same motion vector. The zero vector is seeded because the baseline candidate was already scored. First occurrence, traversal order, exact matching, score calculation and strict `<` winner semantics are preserved. A synthetic regression covers 3,500 vector sets and 17,759 duplicates; these are model counts, not real-video measurements. The additional local array and comparisons still need Adreno performance validation. See `M4.7-FLOW-PRIOR-VECTOR-DEDUP.md`.

### M4.8 — prior-refinement scored-center skip

M4.8 omits the already-scored center from the local search immediately after prior vectors. The current score already represents that exact base vector, and the strict `<` rule prevents it from winning again. All surrounding offsets and their order are preserved. A deterministic regression compares exhaustive and optimized winner selection across 6,000 cases. This is a model check, not an Adreno performance benchmark. See `M4.8-FLOW-PRIOR-REFINEMENT-CENTER-SKIP.md`.

### M4.9 — subpixel refinement center-score reuse

M4.9 retains the exact unpenalized matching error for the current best motion vector and reuses it as the center value of the parabolic subpixel fit. This removes a repeated full 3×3 center-neighborhood evaluation while retaining all four flank evaluations, the curvature formula, thresholds, search order and strict `<` winner rule. A binary32 regression checks 12,000 deterministic traces and exact equality between the cached error and direct evaluation at the winner. This is not a GPU benchmark; APK and Adreno validation remain device-side tasks. See `M4.9-FLOW-SUBPIXEL-CENTER-SCORE-REUSE.md`.


### M4.10 — subpixel reference-stat reuse

M4.10 computes the source/reference patch mean and contrast once when subpixel fitting is entered, then reuses those exact descriptors across its four flank evaluations. The four distinct flank neighborhoods and all comparison-side statistics remain independently evaluated; no texture fetches are removed or merged. Matching weights, the parabolic formula, thresholds, candidate order and strict `<` winner rule are unchanged. A binary32 regression checks 20,000 FAST/full four-flank fits for bit-identical errors and offsets. This is not an Adreno benchmark; device-side build and performance validation remain required. See `M4.10-FLOW-SUBPIXEL-REFERENCE-STATS-REUSE.md`.

### M4.11 — subpixel centered-reference reuse

- After computing the reference patch mean, build its centered center/edges/corners descriptor once and reuse it across all four subpixel flank scores.
- Removes 27 repeated reference-side mean-subtractions per eligible fit in the source arithmetic model; all four distinct texture samples remain.
- Comparison-side mean/contrast, structural subtraction order, error weights, parabola, clamp, thresholds, search order and strict `<` winner rule are preserved.
- A binary32 regression covers 8,000 FAST/full fits: all 32,000 flank scores and the fitted subpixel offsets are bit-identical to the prior expression.
- No Adreno performance or Android APK claim is made; target-device validation remains required. See `M4.11-FLOW-SUBPIXEL-CENTERED-REFERENCE-REUSE.md`.


### M4.12 — adaptive structural-error gating

- Skip comparison-side contrast calculation when reference contrast is already at/above the `smoothstep` upper edge (`0.075`), because the structural weight is necessarily saturated at `0.72`.
- Return the raw photometric error when effective detail is at/below the lower edge (`0.012`), where structural weight is exactly zero; comparison mean and structural arithmetic are not needed.
- Preserve all texture samples, error formulas, thresholds, candidate order, subpixel calculation and strict `<` winner semantics.
- Add a binary32 regression across 24,000 FAST/full fits and 96,000 flank scores; every score and fitted offset is bit-identical.
- This is arithmetic gating, not a measured Adreno performance result. APK and target-device validation remain required. See `M4.12-FLOW-ADAPTIVE-STRUCTURE-GATING.md`.

### M4.13 — FAST five-tap structural corner reuse

- In FAST refinement, the four diagonal lanes are zero placeholders. After mean-centering, their four structural residuals are identical, so one scalar weighted residual replaces the repeated four-lane calculation. The shared reference mean is passed into the scoring helper.
- The FULL-neighborhood vector expression, five-tap sampling footprint, texture fetches, error weights, M4.12 gates, subpixel math and strict `<` winner rule remain unchanged.
- Binary32 regression covers 24,000 FAST/full four-flank fits: 96,000 scores and 24,000 fitted offsets match the original four-lane expression bit-for-bit. This is not an Adreno benchmark; target-device timing and quality validation remain required. See `M4.13-FLOW-FAST-FIVE-TAP-CORNER-REUSE.md`.

### M4.14 — FAST unused-corner arithmetic elimination

- FAST five-tap raw scoring no longer evaluates the corner dot whose source and comparison lanes are both zero placeholders. FULL raw scoring retains its original vector expression.
- The FAST centered-reference descriptor no longer calculates four corner mean-subtractions that the M4.13 scalar structural path does not read; FULL centered corners remain unchanged.
- No texture sampling, candidate, score weight, threshold or subpixel behavior changed. Binary32 regression covers 32,000 FAST/FULL fits and 128,000 raw plus 128,000 final flank-score comparisons. No Adreno performance gain is claimed. See `M4.14-FLOW-FAST-UNUSED-CORNER-ARITHMETIC.md`.

### M4.15 — motion-wide shared reference descriptor

M4.15 moves source/reference mean, contrast and centered-sample construction from each candidate score to the start of `matchMotion`. The immutable descriptor is shared by the baseline, candidates that pass the partial raw-error bound, and the four subpixel flank evaluations. Progressive lower-bound checks remain ahead of complete candidate scoring; comparison patches and their texture samples remain independent. Error formulas, weights, adaptive gates, traversal order and the strict `<` winner rule are unchanged. Binary32 regression covers 12,000 FAST/FULL fits, 48,000 flank scores and 24,000 offset components with bit-identical results. This is not an Adreno benchmark; descriptor lifetime and register pressure still need measurement on the target GPU. See `M4.15-FLOW-SHARED-REFERENCE-DESCRIPTOR.md`.

### M4.16 — saturated structural weight

The flow shader now assigns the exact `0.72` structure weight directly when reference contrast is at/above `0.075`, avoiding a redundant `smoothstep` evaluation. Lower-contrast gating is unchanged. Binary32 regression covers 64,000 scores with bit-identical results. This is not a GPU benchmark; Adreno timing and Android APK validation remain required. See `M4.16-FLOW-SATURATED-STRUCTURE-WEIGHT.md`.


### M4.17 — bounded-candidate raw-score reuse

The bounded optical-flow candidate path now carries its already accumulated center/edge raw-error prefix into the shared scoring helper. Candidates that survive the lower-bound checks no longer recalculate those same raw terms; FULL appends its corner dot after corner sampling, while FAST retains its zero-corner path. Baseline and subpixel flanks still use the original raw-computing wrapper. Sampling, pruning order, scoring formulas, thresholds and winner semantics are unchanged. Binary32 regression covers 24,000 FAST/FULL raw scores and final blended scores with bit-identical results. Host Mesa GLSL compile/link passed. This is not an Adreno benchmark; Android APK, Windows parity and target-device performance remain unverified. See `M4.17-FLOW-BOUNDED-CANDIDATE-RAW-REUSE.md`.

### M4.18 — post-corner lower-bound pruning

FULL bounded candidates now re-check the conservative raw lower bound after the corner term completes `rawPartial`. Candidates that cannot beat the current winner skip comparison statistics and structural scoring. FAST retains its existing edge-complete path and does not perform a duplicate check. No texture fetch, coordinate or sampling order changes. The additional FULL-only conditional has not been benchmarked on Adreno. Details: `M4.18-FLOW-POST-CORNER-LOWER-BOUND.md`.


### M4.19 — early subpixel curvature rejection

The subpixel parabola helper now returns immediately when either flank has a lower error than the center, before calculating curvature that cannot affect the returned zero offset. For accepted fits, the curvature expression, `0.002` threshold, division and clamp are unchanged. Binary32 differential regression covers 120,000 random triplets plus a threshold/boundary grid with bit-identical offsets. This avoids curvature arithmetic for rejected flank pairs but is not an Adreno FPS measurement. See `M4.19-FLOW-SUBPIXEL-CURVATURE-GATE.md`.


## M5.3 — Static HUD/text preservation

The interpolation shader preserves a same-UV source pixel when it is stable across both captures but the motion-warped samples disagree under confident background motion. This conservative guard targets fixed HUD/text composited over moving scenes without adding render passes or changing the scaler. See `M5.3-STATIC-HUD-PIXEL-PRESERVATION-RU.md`; device visual validation is still required.

