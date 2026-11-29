# Archived README milestone notes

This file preserves earlier milestone and release-candidate notes for traceability. It is historical material, not a description of the current runtime or a replacement for the current build instructions.

## Historical milestone notes

Milestone notes below are retained as development history. References to FSR, SGSR2, EASU, RCAS, bicubic/temporal scalers, or their fallback paths describe earlier experimental revisions only; those implementations, shaders, vendor source and UI selectors are not part of the current runtime. The current pipeline is frame generation plus ordinary output sampling and the M5.10 screen-space HUD guard.

## M3.1 — thermal adaptation

During capture, Android thermal status is an additional adaptive-quality signal. MODERATE/SEVERE reduce optical-flow analysis density; after cooling, quality recovers gradually. GPU and thermal limits are combined without changing capture resolution, FPS, HDR, or SoC clocks. See `M3.1-ANDROID-THERMAL-ADAPTIVE-QUALITY.md`. This is the device-wide system status, not a direct CPU/GPU temperature reading.

## M5.10 — screen-space HUD structure guard

The active renderer now has one frame-generation path and no vendor-specific spatial upscaler or sharpening pipeline. Static HUD pixels are kept at their screen coordinates when the underlying scene moves. Animated HUD pixels are detected from all eight neighbours in a 3×3 window; semi-transparent edges use Sobel-like orientation and magnitude agreement. When the UI state changes, the renderer uses the nearer real capture instead of blending two glyph states into a ghost. The heuristic also protects changing UI when the game scene is stationary. MediaProjection still provides a flattened image, so game UI layers cannot be isolated perfectly. See `M5.10-HUD-STRUCTURE-GUARD-RU.md`.

---

## Older notes after the former build section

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

See [BUILD_MIGRATION.md](../../BUILD_MIGRATION.md) for the pinned versions, CI details and parity-test scope. [BUILD_TROUBLESHOOTING.md](../../BUILD_TROUBLESHOOTING.md) contains build diagnostics. For the Windows release/signing workflow and the 1.1.1 validation checklist, see [CHECKLIST-EXECUTION-2026-11-25-RU.md](reports/CHECKLIST-EXECUTION-2026-11-25-RU.md).

## Release-candidate status

M1 Gradle/legacy parity was confirmed by the user before M2.5. The M2.5 Compose migration has passed the local source regression suite, but this authoring environment cannot run the Android Gradle/Kotlin compiler because it has no Android SDK or Gradle distribution cache and no outbound build dependency access. A fresh M2.5 `assembleDebug`, `lintDebug`, and `verifyBuildParity` run plus POCO F4 GT lifecycle validation remain required.

## Beta feedback

Use **Open test scene** to check frame generation without starting screen capture. For GitHub issues, include the Motion FG version, device and Android build, game or video format, capture profile, generation mode, target FPS, HDR setting, and steps to reproduce.


**Note:** M3.1 includes the Android device-wide thermal-status listener. It changes only motion-analysis density; it does not read proprietary thermal zones or control governors, clocks, or voltage. Native / Quality / Balanced / Performance remain processing/capture presets, not direct temperature readings.


Only the independently implemented ×6 generation ceiling from the compatibility review is retained. The unlicensed Windows DLSSG DLL and opaque NRX runtime payload have been removed from the redistributable source tree and are not part of the APK. See [APEX_INTEGRATION.ru.md](reports/APEX_INTEGRATION.ru.md).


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
