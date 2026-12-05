# DLSS research baseline for MotionFG

**Research snapshot:** 2026-12-06  
**Scope:** public NVIDIA documentation and research; no proprietary reverse engineering.  
**Status vocabulary:** `CONFIRMED`, `OBSERVED`, `DERIVED`, `HYPOTHESIS`, `UNKNOWN`.

This document is a source-backed engineering reference, not a claim that MotionFG implements NVIDIA DLSS. MotionFG is a post-capture Android renderer and has a materially different input contract.

## Executive conclusions

1. **MotionFG cannot reproduce the integrated DLSS pipeline from MediaProjection pixels alone.** The capture is a flattened composited image. It does not expose per-object motion vectors, depth, camera matrices, jitter, material/normal buffers, or engine-controlled HUD masks. This is a hard input-contract difference, not something a larger model can simply infer away. **[DERIVED]**
2. **Post-capture interpolation can improve displayed motion smoothness, but cannot reduce the game's already-incurred rendering workload.** It adds capture, analysis, inference/render, and composition work. **[DERIVED]**
3. **NVIDIA DLSS / Streamline is not a drop-in Android GLES or QNN backend.** The public DLSS-G integration guide describes a renderer/present integration and tagged engine resources. Current public Streamline integration details are PC graphics-pipeline oriented; Android GLES compatibility is not established by these sources. **[CONFIRMED / UNKNOWN for any future NVIDIA SDK support]**
4. **NNAPI must not be treated as the strategic default for new Android ML work.** Android marks NNAPI deprecated starting Android 15 (API 35). Keep it, if at all, behind an optional legacy capability path. **[CONFIRMED]**
5. **QNN is a Qualcomm-specific optional backend, not a universal accelerator.** ONNX Runtime documents QNN EP for Android on supported Snapdragon SoCs. Non-Qualcomm devices need independent backends/fallbacks. **[CONFIRMED]**
6. **The current MotionFG codebase is already at 1.5.2.** Its documented renderer is GLES 3.0 optical flow with Native/Performance profiles and genuine-source-frame fallback; it does not claim DLSS-equivalent reconstruction. **[CONFIRMED from repository README and architecture docs]**

## NVIDIA technology reference

### DLSS Super Resolution (SR)

- **Purpose:** reconstruct a higher-resolution output from a lower-resolution rendered input, using temporal information and engine-provided data. **[CONFIRMED]**
- **Publicly documented inputs:** low-resolution color, motion data, prior-frame feedback and related integration parameters; exact required resources depend on SDK/plugin version and mode. **[CONFIRMED]**
- **Model family:** NVIDIA states DLSS 4.5 SR uses a second-generation Transformer model. Do not infer unpublished layer topology, training data, weights, or tensor shapes. **[CONFIRMED / UNKNOWN]**
- **MotionFG implication:** resizing or filtering a completed MediaProjection frame is not equivalent to SR. Because the game has already rendered at its chosen resolution, post-capture scaling does not create the usual game-render workload savings. **[DERIVED]**

### Deep Learning Anti-Aliasing (DLAA)

- **Purpose:** DLSS-family image reconstruction/anti-aliasing at native output resolution rather than using a lower-resolution input for a performance-oriented upscale. **[CONFIRMED]**
- **MotionFG implication:** a screen-space AA/filter pass may be developed independently, but it must not be named DLAA or presented as equivalent. **[DERIVED]**

### DLSS Frame Generation (FG)

- **Purpose:** infer intermediate frames in an integrated game/render pipeline. Streamline's DLSS-G guide describes a proxy swap-chain/present integration, resource tagging, frame pacing, and engine resources including depth, motion vectors and HUD-less color. **[CONFIRMED]**
- **Latency:** NVIDIA Reflex is a separate low-latency technology that can be integrated with supported FG pipelines; it is not a generic post-capture latency switch. **[CONFIRMED / DERIVED]**
- **MotionFG implication:** use two or more captured images and estimated screen-space flow as a different, explicitly named algorithm. It cannot access the engine inputs used by DLSS-G. **[DERIVED]**

### DLSS Multi Frame Generation (MFG) and Dynamic MFG (DMFG)

- DLSS 4 introduced MFG with up to 4X output on GeForce RTX 50 Series. **[CONFIRMED]**
- NVIDIA's DLSS 4.5 announcement documents up to 6X output on RTX 50 Series: one rendered frame plus up to five generated frames. **[CONFIRMED]**
- Dynamic MFG adapts the multiplier toward a target output rate, balancing smoothness, image quality and responsiveness. **[CONFIRMED]**
- Streamline's current DLSS-G guide exposes runtime state checks for maximum generated-frame count and dynamic-MFG support. Support is hardware, driver and API dependent; the guide notes current Dynamic MFG support limitations including D3D12-specific constraints. **[CONFIRMED]**
- **MotionFG implication:** do not assume that requesting 6X yields six useful, unique, timely frames on Android. A software scheduler must be bounded by source cadence, display cadence, measured GPU completion time, thermal headroom and artifact confidence. **[DERIVED]**

### DLSS Ray Reconstruction

- NVIDIA describes Ray Reconstruction as an AI-based reconstruction/denoising technology integrated with the ray-tracing renderer and its data. It is not a generic screen-image denoiser. **[CONFIRMED]**
- The exact model internals, weights and all internal feature tensors are not public in the sources referenced here. **[UNKNOWN]**
- **MotionFG implication:** a screen-space denoiser can be explored as an independent optional filter, but it must not be described as Ray Reconstruction. **[DERIVED]**

### NVIDIA Reflex

- Reflex is a latency-reduction technology integrated with supported game/render and driver pipelines; it is not frame interpolation and does not create pixels. **[CONFIRMED]**
- The public Streamline changelog documents Vulkan Reflex support through `VK_NV_low_latency2` when exposed, with a fallback path. This does not establish a general Android GLES Reflex API. **[CONFIRMED / UNKNOWN]**
- **MotionFG implication:** implement measurable queue-depth control, bounded in-flight work, non-blocking fence polling, deadline-aware fallback and input-to-presentation telemetry. Do not label these mechanisms "Reflex". **[DERIVED]**

### DLSS 5 — 3D-Guided Neural Rendering

- NVIDIA ADLR's public paper describes a one-step pixel-space diffusion model conditioned at inference on the current rendered frame, engine motion vectors, carried temporal state and artistic-direction values. **[CONFIRMED]**
- It is a renderer-grounded generative stage intended to preserve developer-authored scene content and artistic intent; NVIDIA describes local execution in game pipelines on GeForce RTX 50 Series. **[CONFIRMED]**
- DLSS 5 is not accurately summarized as merely "an upscaler" or "a passive screen filter". Its documented inputs and pipeline position are engine-integrated. **[CONFIRMED]**
- Model weights, complete training recipe and implementation details not disclosed by the cited public paper remain **UNKNOWN**. Do not attempt to extract or reproduce proprietary weights.

## MotionFG input/output contract

### Available post-capture inputs

- A composited frame stream from MediaProjection (typically surfaced through Android graphics buffers).
- Capture timestamps / arrival cadence, output-surface dimensions and runtime device capability data.
- Any additional metadata only where the Android API explicitly exposes it.

### Not available from ordinary MediaProjection capture

- Per-object or engine motion vectors.
- Scene depth, normals, roughness, material IDs, camera matrices or projection jitter.
- Separate game/HUD layers or engine-defined disocclusion masks.
- Internal game render timing and simulation state.

These unavailable inputs must not be fabricated or represented as measured data. **[CONFIRMED from API boundary / DERIVED for pipeline consequences]**

### Output policy

- Present a genuine source frame when confidence is low, the source interval is discontinuous, a deadline is missed, resources are unavailable, or the renderer is warming up.
- Never delay source-frame presentation while waiting synchronously for optical-flow or GPU query results.
- Track capture time, GPU execution time, queue wait, presentation deadline, dropped/held/generated counts and thermal state separately.
- A generated-frame counter is not proof of panel scan-out cadence or lower input-to-photon latency.

## Android and ML backend implications

### MediaProjection

For apps targeting Android 14/API 34+, each capture session requires fresh user consent and each MediaProjection instance is single-use for `createVirtualDisplay`. Handle `MediaProjection.Callback.onStop`, and use `VirtualDisplay.resize` plus `setSurface` for supported configuration changes rather than creating a second display from the same instance. **[CONFIRMED]**

Android 14+ foreground services must declare the appropriate service type and permission. For MediaProjection this is `mediaProjection` and `FOREGROUND_SERVICE_MEDIA_PROJECTION`; obtain consent before starting the service and follow the documented lifecycle. **[CONFIRMED]**

### OpenGL ES

Android supports GLES 3.0 from API 18 at the platform level, but actual support depends on the device GPU/driver. Query the runtime GL version and required extensions; Android version alone does not guarantee GLES 3.0. **[CONFIRMED]**

MotionFG's GLES 3.0 baseline is therefore a capability requirement, not proof that every Android 14+ device supports the renderer. A device without GLES 3.0 needs an explicitly implemented lower-tier path or must be reported unsupported. **[DERIVED]**

### ONNX Runtime / Qualcomm QNN

- ONNX Runtime documents QNN Execution Provider for Android on supported Snapdragon SoCs. It can target QNN CPU, GPU or HTP backends depending on the installed SDK/runtime and hardware. **[CONFIRMED]**
- QNN is not a universal Android backend. A QNN failure or unsupported chipset must fall back to another validated execution provider or the non-ML renderer. **[DERIVED]**
- QNN Android deployment requires an appropriate Android build/package and Qualcomm AI Engine Direct SDK dependencies; do not assume Windows prebuilt-package instructions apply to Android. **[CONFIRMED]**

### NNAPI

Android officially deprecated NNAPI in Android 15/API 35 and recommends migration to alternative on-device ML runtimes. Keep NNAPI optional and capability-gated only if a measured device matrix justifies it; do not make it the core long-term architecture. **[CONFIRMED / DERIVED]**

### Universal backend strategy

Recommended backend order is capability- and benchmark-driven, not a fixed vendor preference:

1. GLES compute/render path for the baseline visual pipeline.
2. Optional ONNX Runtime CPU/XNNPACK or other validated CPU provider for broad compatibility.
3. Optional QNN HTP/GPU on supported Qualcomm devices.
4. Optional vendor/architecture-specific providers only after independent build, license, numerical-correctness and sustained thermal validation.
5. Stable source-frame passthrough when acceleration is unavailable or misses deadlines.

No single NPU provider should be required for app startup or core functionality. **[DERIVED]**

## Repository-specific observations (2026-12-06)

Based on the current `main` branch documentation and Gradle configuration:

- README reports MotionFG 1.5.2, Android minSdk 34, GLES 3.0 and Java/Kotlin production sources under the repository's custom `app/java` and `app/kotlin` source sets. **[CONFIRMED]**
- Architecture documentation describes a dedicated GPU worker, FramePacer, multi-scale optical flow, confidence/occlusion/scene-cut guards and source-frame fallback. **[CONFIRMED as documented; runtime behavior still requires build/device validation]**
- The 1.5.2 release note explicitly states no measured FPS, latency, thermal or power improvement is claimed. **[CONFIRMED]**
- The project should not add DLSS/Streamline runtime dependencies to Android merely because they are relevant research references. Their documented platform and integration model does not match the current Android post-capture renderer. **[DERIVED]**

## Acceptance gates for future MotionFG work

| Gate | Required evidence | Fail-closed behavior |
|---|---|---|
| Input correctness | Timestamp monotonicity, buffer ownership, format/stride validation | Present genuine source frame |
| Motion quality | Forward/backward consistency, photometric residual, occlusion/disocclusion confidence, scene-cut detection | Select nearest real frame |
| Frame pacing | Capture-to-submit, GPU duration, queue wait and presentation-deadline histograms | Drop synthetic output, never block capture |
| Memory | Preflight for all textures/buffers and bounded allocation retries | Keep stable renderer |
| Thermal stability | Sustained tests and thermal-state tracking, not short peak FPS | Reduce work/profile or disable generation |
| Image quality | Matched reference sequences with PSNR/SSIM plus temporal metrics and artifact review | Reject profile/model |
| Device coverage | At least one Adreno, one Mali and one x86/emulator build where supported | Mark unsupported combinations explicitly |
| Release | Linux + Windows source suites, Android build/tests/lint, signed artifact checks, physical-device session | No release claim without evidence |

**Do not claim "no microstutter" based only on source tests.** Report p50/p95/p99 frame intervals, missed deadlines, source-frame fallback ratio and long-session thermal behavior. **[DERIVED]**

## Source registry

All links below were checked for this research snapshot. Recheck versions and dates before relying on them for a release decision.

1. NVIDIA GeForce — DLSS 4.5 / Dynamic MFG / 6X: https://www.nvidia.com/en-us/geforce/campaigns/rtx-50-series-dlss-4-5/
2. NVIDIA GeForce — DLSS 4.5 Dynamic MFG and 6X availability (2026-03-31): https://www.nvidia.com/en-us/geforce/news/dlss-4-5-dynamic-multi-frame-generation-6x-mode-released/
3. NVIDIA Streamline — DLSS Frame Generation Programming Guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS_G.md
4. NVIDIA Streamline — DLSS Programming Guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS.md
5. NVIDIA Streamline — changelog: https://github.com/NVIDIA-RTX/Streamline/blob/main/changelog.txt
6. NVIDIA ADLR — DLSS 5: Generative Neural Rendering (2026-09-01): https://research.nvidia.com/labs/adlr/DLSS5/
7. NVIDIA Developer Blog — DLSS 5 developer details (2026-09-22): https://developer.nvidia.com/blog/whats-new-for-game-developers-dlss-5-with-3d-guided-neural-rendering-nvidia-ace-updates-and-new-rtx-kit-capabilities/
8. ONNX Runtime — QNN Execution Provider: https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html
9. ONNX Runtime — Android build instructions: https://onnxruntime.ai/docs/build/android.html
10. Android Developers — Android 14 behavior changes / MediaProjection consent: https://developer.android.com/about/versions/14/behavior-changes-14
11. Android Developers — MediaProjection foreground service type: https://developer.android.com/develop/background-work/services/fgs/service-types
12. Android Developers — NNAPI migration guide (NNAPI deprecated in Android 15): https://developer.android.com/ndk/guides/neuralnetworks/migration-guide
13. Android Developers — OpenGL ES: https://developer.android.com/develop/ui/views/graphics/opengl/about-opengl

## Questions the agent must answer before proposing a DLSS-inspired feature

1. What engine-provided inputs does the NVIDIA integration guide require for DLSS-G, and which of them does MediaProjection expose?
2. Why can post-capture upscaling not reduce the game's original rendering workload?
3. What is the difference between DLSS FG, MFG and Dynamic MFG?
4. Which RTX generation and runtime capability checks are required for MFG/DMFG?
5. What does the public DLSS 5 paper say are the inference-time conditioning inputs?
6. Why is Reflex not equivalent to lowering MotionFG's internal queue depth?
7. Why is NNAPI not a recommended primary backend for new Android 15+ development?
8. Which ONNX Runtime QNN backends can be used, and why is QNN not universal?
9. What should happen when motion confidence or a presentation deadline fails?
10. Which metrics are needed to substantiate a claim of smoothness or reduced latency?

## Change log

- **2026-12-06:** Initial research baseline created for MotionFG. Corrected stale/overbroad assumptions around DLSS 5, Streamline platform integration, QNN universality and NNAPI lifecycle. No runtime code or proprietary assets were added.
