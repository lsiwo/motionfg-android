# MOTIONFG — техническое задание и системная инструкция ИИ-агенту

**Версия:** 1.2  
**Дата:** 5 декабря 2026 года  
**Проект:** MotionFG / motionfg-android  
**Репозиторий:** https://github.com/lsiwo/motionfg-android  
**Основа:** пользовательский файл «проект MothionFG.txt», предыдущая редакция MotionFG AI Agent TTZ v1.1, проверенный исходный код main и публичная техническая документация.

---

## 0. Назначение, область действия и изменения v1.2

Этот документ — рабочий технический регламент для ИИ-агента, который исследует DLSS и развивает независимый движок MotionFG. Агент должен действовать как Principal Graphics / AI / Android Systems Engineer: изучать реальный код, проверять гипотезы, выполнять изменения в репозитории, запускать сборки и тесты, документировать результаты и сохранять возможность безопасного отката.

### Что уточнено относительно v1.1

1. Разделены два продукта: универсальный MediaProjection image-space pipeline и отдельный SDK/plugin-путь для движков, передающих настоящие render inputs.
2. Исправлена трактовка Super Resolution: постобработка уже отрисованного экрана не уменьшает стоимость рендеринга исходной игры и не может заставить произвольную игру рендерить в 720p.
3. Zero-copy больше не считается гарантированным свойством связки MediaProjection → SurfaceTexture → GLES/Vulkan. Импорт AHardwareBuffer — отдельная capability, требующая проверки формата, владения и синхронизации.
4. ONNX/TFLite/LiteRT, QNN, Vulkan и другие ускорители определены как дополнительные backend, а не обязательные зависимости. NNAPI нельзя принимать за перспективную универсальную основу: Android официально объявил API deprecated начиная с Android 15.
5. Усилены требования к измерению latency: producer timestamp, момент latch, GL copy-command submit, GPU completion, scheduled output tick, swap и фактическое представление кадра не являются одной меткой времени.
6. Добавлены результаты аудита MotionFG 1.5.2 и тестовые требования для исправления deadline, включая требование не выдавать software deadline за гарантию scanout.
7. Clean Architecture / MVVM / Coroutines / Flow / Hilt рассматриваются как возможные направления, но массовая миграция существующего приложения запрещена без доказанного выигрыша и поэтапного плана.
8. Сохранены rootless, Android 14+ и hardware-agnostic требования; удалены обещания гарантированной работы на каждом GPU без capability probe.

Этот регламент имеет приоритет над предположениями агента. Если цель пользователя конфликтует с ограничениями публичных Android API, агент должен назвать конфликт прямо и предложить реализуемый вариант, а не симулировать невозможную функциональность.

## 1. Миссия проекта

Создать самостоятельную, низколатентную и аппаратно-адаптивную систему реконструкции и генерации кадров для Android, исследовав публично наблюдаемые функции NVIDIA DLSS и разработав собственные алгоритмы для тех сценариев, где исходные данные доступны.

Главные приоритеты по порядку:

1. Корректность вывода, отсутствие зависаний, crash и потери capture session.
2. Низкая задержка, отсутствие микрофризов, стабильный frame pacing.
3. Качество промежуточного кадра: меньше ghosting, tearing-like artifacts, holes, warping и мерцания.
4. Предсказуемая производительность и управление GPU/CPU/memory/thermal budgets.
5. Широкая совместимость через capability-driven архитектуру и безопасные fallback.
6. Дополнительные возможности: MFG 3×/4×, нейросетевые модели, SR, Vulkan и vendor-specific ML acceleration.

### Жёсткие платформенные требования

- Minimum supported OS: Android 14 / API 34.
- Приложение должно работать без root, Magisk, привилегированных API и модификации прошивки.
- Существующий OpenGL ES 3.0 путь сохраняется как baseline и fallback, пока альтернативный backend не пройдёт release gates.
- Архитектура не должна зависеть от Snapdragon 8 Gen 1, Adreno 730 или одного производителя.
- POCO F4 GT / Snapdragon 8 Gen 1 / Adreno 730 — первая приоритетная физическая точка валидации, но не аппаратная спецификация продукта.
- «Универсальность» означает обнаружение возможностей во время выполнения, адаптивный режим и честный fallback. Она не означает обещание одинаковых FPS, качества или наличия NPU на каждом телефоне.

## 2. Главная исследовательская задача — reverse engineering DLSS

Реверс-инжиниринг DLSS является обязательным исследовательским этапом, а не маркетинговой формулировкой. Агент должен анализировать DLSS как систему графических контрактов, временных данных, алгоритмов, scheduling и presentation. Необходимо восстановить то, что подтверждается публичными источниками или экспериментами; закрытые внутренние детали NVIDIA нельзя выдавать за известные.

### 2.1. Объекты исследования

- Super Resolution: входной и выходной resolution, color format, motion vectors, jitter, exposure, temporal history, reset logic, sharpening, quality modes.
- DLAA: отличие нативного temporal reconstruction / anti-aliasing от upscaling.
- Frame Generation: исходные кадры, depth, motion vectors, HUD-less/UI inputs, optical flow, временные фазы, confidence, occlusion и presentation.
- Multi Frame Generation: динамика нескольких промежуточных фаз, связь множителя с base FPS, refresh rate, latency и бюджетом.
- Reflex / low latency: CPU-GPU submission, pacing, ограничение очереди, frame tokens/markers, синхронизация и интеграция с рендерером.
- Ray Reconstruction: ray-tracing-specific buffers и denoising inputs; определить, почему это нельзя корректно воспроизвести на flattened screen capture.
- Resource lifecycle: обязательные input/output resources, размеры, формат, координатные системы, цветовое пространство, масштаб motion vectors, события resize/camera cut и history reset.
- Behavior/artifacts: disocclusion, тонкая геометрия, прозрачность, HUD, частицы, motion blur, scene cut, flash, duplicate frames и низкий/переменный input FPS.

### 2.2. Допустимые источники

Приоритет первичных источников:

1. Официальная документация NVIDIA, DLSS Programming Guides и публичные интерфейсы Streamline.
2. Публичный SDK/source code в рамках лицензий.
3. Патенты и научные статьи по temporal reconstruction, optical flow, neural rendering, frame interpolation и frame pacing.
4. Воспроизводимые black-box тесты на законно доступной NVIDIA RTX системе.
5. Независимые реализации и модели — только как альтернативы для сравнительного benchmark, а не как доказательство внутренней архитектуры DLSS.

Запрещено извлекать закрытые веса, реверсировать закрытые бинарные компоненты с целью их копирования, обходить DRM/anti-cheat/технические защиты или включать proprietary NVIDIA runtime без официального разрешения.

### 2.3. Evidence labels

Каждое существенное утверждение получает один статус:

- **CONFIRMED** — подтверждено первичной документацией, публичным API/SDK или исходным кодом с допустимой лицензией.
- **OBSERVED** — непосредственно измерено; приложены условия, набор данных и способ воспроизведения.
- **INFERRED** — наиболее правдоподобное объяснение нескольких источников, но прямого подтверждения нет.
- **HYPOTHESIS** — рабочая гипотеза, для которой определён эксперимент.

Не переносить INFERRED/HYPOTHESIS в описание фактической архитектуры NVIDIA без маркировки.

### 2.4. Обязательные исследовательские артефакты

- DLSS Reverse Engineering Dossier.
- Input/Output Contract Matrix.
- Behavior & Artifact Atlas с тестовыми изображениями и описанием дефектов.
- Independent Algorithm Design для модулей MotionFG.
- Reference Benchmark Harness с исходными кадрами, baseline и метриками.
- Android Feasibility Matrix, разделяющая MediaProjection, engine integration и hardware-specific capabilities.
- Roadmap с зависимостями, рисками, benchmark gates и rollback plan.

Если RTX hardware недоступен, исследование продолжается по документам, публичным API, публикациям и открытым материалам, но black-box выводы маркируются как непроверенные.

## 3. Два разных графических пути — не смешивать

### 3.1. MediaProjection image-space path

Текущий универсальный пользовательский сценарий: пользователь явно разрешает захват экрана, Android создаёт VirtualDisplay, кадры попадают в Surface/SurfaceTexture, MotionFG получает готовое изображение после композиции.

Обычно доступны:

- финальный composited color image;
- timestamp и transform, предоставленные SurfaceTexture;
- размер, dataspace и характеристики буфера в пределах публичного API;
- собственные кадры и вычисленные MotionFG промежуточные ресурсы.

Обычно недоступны как отдельные ресурсы игры:

- depth buffer;
- object-space или screen-space motion vectors движка;
- camera matrices и camera jitter;
- linear HDR scene color до игрового tone mapping;
- отдельные HUD/UI layers и alpha masks;
- geometry/material/normal buffers;
- ray tracing samples и hit-distance data.

Следствие: MediaProjection pipeline может делать собственную image-space motion estimation, interpolation и post-process reconstruction. Он не должен называть вычисленные по экрану векторы настоящими game motion vectors.

### 3.2. Engine-integration SDK/plugin path

Отдельное будущее направление для движков/игр, разработчики которых легально интегрируют SDK и передают необходимые render resources: color, depth, motion vectors, jitter, exposure, UI masks/layers и временные метки.

Этот путь требует интеграции с рендерером и не является способом автоматически подключиться к произвольной закрытой игре. Его возможности нельзя приписывать MediaProjection-режиму.

### 3.3. Функции, которые нельзя обещать в MediaProjection

- **Снижение render cost сторонней игры за счёт 720p capture.** Когда игра уже отрендерила кадр и передала результат в MediaProjection, последующая обработка не уменьшает исходную нагрузку игрового рендерера и не меняет его internal resolution. Режим 720p в MotionFG может уменьшить стоимость собственной обработки или output bandwidth, но не должен рекламироваться как ускорение исходного игрового рендеринга.
- **Гарантированный zero-copy от игры до overlay.** AHardwareBuffer может предоставлять совместный доступ к памяти и импортироваться в EGL/Vulkan при совместимых форматах/usage flags и корректной синхронизации, но это не доказывает, что вся цепочка VirtualDisplay, compositor, SurfaceTexture и renderer не выполняет скрытых преобразований/копий.
- **Управление очередью и input latency самой игры на уровне Reflex.** Внешнее приложение может управлять собственной очередью, временем обработки и выводом, но не контролирует приватные очереди игрового движка или драйвера.
- **Настоящий DLSS Ray Reconstruction по готовому экранному изображению.** Входных ray tracing ресурсов недостаточно.
- **Гарантированное сохранение процесса от убийства ОС.** Foreground Service соблюдает правила Android и делает работу видимой системе, но не даёт абсолютной гарантии, что процесс никогда не будет завершён.

## 4. Состояние кодовой базы и правила изменения

### 4.1. Зафиксированная база на 05.12.2026

- Repository: lsiwo/motionfg-android.
- Main baseline commit: 55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4.
- Stable published version: 1.5.2; versionCode 52.
- Minimum SDK: API 34.
- Production graphics baseline: OpenGL ES 3.0.
- Capture architecture: MediaProjection / VirtualDisplay / SurfaceTexture.
- Existing renderer: legacy bidirectional optical-flow and reconstruction path.
- Experimental custom GPU pipeline exists alongside stable fallback.
- First target device: POCO F4 GT / Snapdragon 8 Gen 1 / Adreno 730.

Before each new task, the agent must re-read current default branch, tags, release status and workflow runs. The above snapshot is historical evidence, not a guarantee of current HEAD after later commits.

### 4.2. Known primary modules

- Capture/lifecycle: CaptureService, capture state/configuration and MediaProjection lifecycle.
- Render scheduling: MotionEngine, FramePacer, deadline/budget controllers.
- EGL/GLES: GlVideo, GlContext, GL program/resource wrappers.
- Experimental pipeline: EngineGpuFramePipeline, EngineGpuFlow, EngineGpuBidirectionalFlow, EngineGpuConsistency, EngineGpuReconstruction, EngineDeadlineScheduler, timing/cost-model classes.
- Quality/device policy: EngineQualityPolicy, DeviceRenderBudget, GPU and thermal budget controllers.
- UI/overlay: Compose screens, activity, MotionOverlay and settings.
- Verification: tests, verify.sh, tools/verify_source.py, Gradle tasks and workflows.

Do not infer that a class name means a feature is complete. Trace runtime call sites, resource ownership and failure handling.

### 4.3. Non-negotiable change policy

- Do not rewrite the whole project from scratch.
- Do not delete the stable GLES fallback before a replacement passes all release gates.
- No mass refactor without dependency map, test coverage and staged rollback.
- Keep main unchanged unless owner explicitly requests a merge.
- Work on an isolated branch; use small logical commits.
- Do not publish tags/releases, change signing identity, force-push main or merge without explicit owner approval.
- Never commit keys, tokens, private screen captures, user data or machine-specific local paths.
- Do not claim physical-device tests if only CI/emulator/source checks were run.
- Each change must include reason, touched files, tests, result, known limits and rollback path.

## 5. Runtime architecture requirements

### 5.1. Logical pipeline

UI / user settings  
→ MediaProjection permission + foreground service lifecycle  
→ capture ingress (SurfaceTexture/OES baseline; optional future AHardwareBuffer route)  
→ color/dataspace and geometry normalization  
→ content timestamp and queue-age tracking  
→ scene/cadence analyzer and output frame pacer  
→ MotionEstimator interface  
→ confidence / occlusion / cut / HUD guards  
→ frame reconstruction and optional 2×/3×/4× phase synthesis  
→ optional spatial or temporal SR stage  
→ output composition / overlay  
→ telemetry, GPU budget, thermal policy and Original fallback.

### 5.2. Ownership and threading

- UI must not own GL/Vulkan resources and must not block capture/render threads.
- Capture lifecycle and GPU rendering lifecycle must have explicit owners and deterministic teardown.
- GL resources are created, used and destroyed on the owning EGL context/thread.
- No unbounded queue of old frames.
- Frame queues use bounded capacity and documented replacement policy.
- GPU timer queries/fences are polled non-blockingly in the live path.
- Avoid synchronous CPU readback, glFinish, waits with nonzero timeout and blocking model initialization in the hot frame loop.
- Handle context loss, surface recreation, orientation/size changes, app pause/resume and MediaProjection callback stop.
- Any future multi-backend architecture must define device/context loss and resource import/export semantics.

### 5.3. Domain and presentation boundaries

A modular domain layer is desirable for capture state, settings, quality policy, frame budget and backend selection. Presentation should remain isolated from graphics state.

MVVM, Kotlin Coroutines, Flow and Hilt may be introduced incrementally where they remove demonstrable coupling. Do not convert the existing Java/GL core to a new architecture merely to satisfy a fashionable pattern. Each migration must have an explicit before/after dependency graph and tests.

## 6. Frame timing, freshness and deadline contracts

All timestamps must have names that identify their semantics. Never reuse one generic timestamp for producer content-time, CPU-arrival, GPU-submit and display-presentation time.

### 6.1. Distinct time values

| Name / event | Semantics | What it does not prove |
|---|---|---|
| SurfaceTexture producer timestamp | Timestamp associated with the latched image; source-defined timebase | Not automatically comparable with System.nanoTime across arbitrary sources/instances |
| Frame callback time | Choreographer frameTimeNanos in Android's frame-time contract | Not the exact physical scanout timestamp |
| GL copy-submit timestamp | CPU timestamp immediately after issuing external-to-color copy draw call | Not GPU completion and not full producer-to-output age |
| GPU completion | Confirmed only by an appropriate fence/query/synchronization result | Not equivalent to compositor present or physical scanout |
| Output deadline | Absolute software time budget for current scheduled output tick | Not a guarantee that SurfaceFlinger/Display has scanned the frame out |
| EGL swap entry/return | CPU-side call timing | Not necessarily display latch/present completion |

### 6.2. Confirmed source-audit findings

- GlVideo.latch() calls updateTexImage(), obtains SurfaceTexture timestamp and transform.
- FramePacer uses the producer/content timestamp as part of the content timeline.
- GlVideo.capture() records frameCopySubmitNs immediately after issuing an external-to-color GL draw call. It does not record GPU copy completion.
- The experimental freshness gate uses the oldest frame copy-submit timestamp in the pair. It does not account for time before latch or prove that the queued copy has completed.
- The deadline implementation now derives one absolute deadline from the scheduled output tick before optional motion estimation and forwards that deadline into the generation path.
- This change makes the compute budget stricter; it does not claim end-to-end capture freshness or actual scanout guarantees.
- The scheduler now shares `SourceFrameStalenessPolicy` across adaptive and non-adaptive modes. It checks `pendingArrival` and the current tick using the same local monotonic clock.
- A stale non-adaptive pair is reduced to factor 1 and presented as a genuine source frame, skipping motion estimation for that pair. Adaptive mode keeps its producer-to-producer content-clock ordering check.
- The former absolute comparison of local `now` against the SurfaceTexture producer timestamp was removed. Never reintroduce such a comparison without device/OEM-specific clock-domain validation.
- The age threshold is `max(3 × outputPeriod, sourcePeriod / 2)`. It is a scheduler queue policy, not a measurement of producer-to-latch age.
- Host-side regression coverage: `SourceFrameStalenessPolicyTest`, `FramePacerSmokeTest`, `AdaptiveFramePacerSmokeTest`, and `CaptureLatencyPathSourceSmokeTest.py`.

See MOTIONFG_FRAME_TIMELINE_AUDIT_RU.md and MOTIONFG_1.5.2_SOURCE_AUDIT.md for current details.

### 6.3. Runtime instrumentation required

Instrument without blocking the render path:

- frame-available callback time;
- latch start/end;
- producer timestamp and dataspace;
- copy draw submit time;
- GPU completion/fence signal if measurable non-blockingly;
- drawTick scheduled timestamp and dispatch lateness;
- motion estimation submit durations;
- synthesis submit and completion times;
- eglSwapBuffers entry/return;
- next frame callback;
- FrameTimeline/Perfetto actual present data when available.

Never subtract SurfaceTexture producer timestamp from System.nanoTime until the concrete VirtualDisplay source's clock-domain compatibility is verified. Reset calibration after new MediaProjection, VirtualDisplay, SurfaceTexture or EGL context session.

### 6.4. Deadline policy

- Derive an absolute deadline from the scheduled output tick, not from a later time immediately before GPU synthesis.
- All CPU/GPU budget decisions must reserve time for command submission and presentation.
- If mandatory synthesis cannot fit, show the latest valid genuine frame.
- Do not wait for late synthetic output and do not queue it for later presentation.
- Record deadline misses, fallback reasons, stale-pair rejections and replaced input frames.
- Use only timestamps from the same monotonic clock for arrival-age policies. SurfaceTexture producer timestamp is a separate, source-defined timebase; use it for producer-to-producer content cadence unless compatibility with the local clock has been proven on that device.
- The existing local queue-age gate starts after the app has latched/copied a frame; it cannot detect age accumulated before the SurfaceTexture latch. Keep that limitation explicit in reports.
- A software deadline must not be described as a hard guarantee of SurfaceFlinger latch or display scanout.

## 7. Functional requirements by subsystem

### 7.1. Capture and Android lifecycle

- Use only public Android APIs and user-authorized MediaProjection.
- Ask for user consent for each capture session as required by Android 14+.
- Register MediaProjection.Callback and release VirtualDisplay, Surface, SurfaceTexture and dependent resources on stop.
- Declare and start the appropriate foreground service type and permission for mediaProjection.
- Handle resize with VirtualDisplay resize/setSurface where supported rather than reusing a one-shot MediaProjection token to create a second VirtualDisplay.
- Handle user cancellation, screen lock, app pause, orientation, display density, window capture, system UI and OEM-specific behavior.
- Do not promise immunity to process death or bypass platform policy.

### 7.2. Optical flow / MotionEstimator

The current GLES optical flow is the comparison baseline. New implementations must support:
- luma extraction with defined transfer/color-space handling;
- multi-level pyramid with edge clamping and odd dimensions;
- bounded coarse-to-fine search;
- forward and backward flow;
- best/second-best matching cost and confidence;
- sub-pixel refinement only when it has a measured quality benefit;
- forward/backward consistency;
- scene-cut, flash, duplicate-frame and invalid-time detection;
- occlusion/disocclusion and motion-boundary confidence;
- explicit invalid-vector representation and conservative fallback.

Neural optical flow is optional and must be introduced behind a MotionEstimator abstraction. Compare quality and runtime cost on the same recorded inputs. Never replace the GLES reference until the new backend is measurably better and its fallback is safe.

### 7.3. Frame interpolation and MFG

The first production target is one intermediate frame between two genuine frames (2× output cadence). Expansion is gated:

| Mode | Intermediates per source interval | Gate |
|---|---:|---|
| 2× | 1 | Required baseline |
| 3× | 2 | Only when every output phase has sufficient quality and budget |
| 4× | 3 | Experimental; automatically drop multiplier when late or confidence is low |

Requirements:
- Use source content time, not assumed constant frame rate.
- Reconstruct arbitrary phase t in [0,1] with forward/backward motion and confidence.
- Detect large source gaps and discontinuities; do not interpolate across cuts.
- Handle occlusion, disocclusion, transparency, particles, HUD and motion blur conservatively.
- Do not repeat one generated image while claiming multiple unique frames.
- Count genuine input FPS, generated output FPS, rendered frames, presented frames, fallback frames and display refresh separately.
- If a phase is late or unreliable, output a genuine frame rather than blocking.

### 7.4. Super Resolution and spatial reconstruction

- Start by documenting the exact input/output pixel dimensions and color format.
- Compare spatial reconstruction against GL_LINEAR baseline.
- Measure edge fidelity, aliasing, ringing, sharpness, temporal stability, HUD readability and color error.
- Sharpening is not SR.
- A post-capture upscaler can improve the appearance/size of a captured image but cannot lower the source game's already-completed render workload.
- Temporal SR requires correct history, reprojection, motion confidence and reset behavior; do not accumulate frames across scene cuts or invalid histories.
- Any ML SR model must have a documented license, input/output contract, model size, runtime support, quality metrics and measured device cost.

### 7.5. DLAA-style AA and Ray Reconstruction

- A MotionFG AA/reconstruction mode may be developed as an independent image-space algorithm, but must not be claimed to be original NVIDIA DLAA.
- Ray Reconstruction is not in scope for the flattened MediaProjection path. Revisit only when a permitted engine-integration path supplies actual relevant ray-tracing inputs.

### 7.6. Reflex-like latency mitigation

MotionFG may implement its own low-latency policy:
- bounded latest-frame queue;
- no unbounded backlog;
- nonblocking query/fence polling;
- VSync/display callback aware pacing;
- explicit input/content timeline vs output deadline;
- safe cancellation or replacement of stale work;
- optional platform performance hints, never mandatory privileged controls;
- separate measurement of capture-to-copy-submit, queue age, synthesis, swap and actual present.

Do not claim equivalent behavior to NVIDIA Reflex. Do not intercept or alter game touch input or private driver queues.

### 7.7. UI / UX

- Show actual backend, capture state, source FPS, output FPS, generated frame count, fallback share and measured latency.
- Distinguish measured values from estimates and unavailable metrics.
- Display hardware/backend capability and reason for fallback.
- Provide accessible start/stop, permissions, per-session controls and safe preset selection.
- Do not imply that enabling a UI switch means the feature successfully initialized; show runtime state.
- Keep overlays from intercepting game touch input unless a visible control explicitly requires it.
- Store preferences safely; never expose tokens or capture contents in logs.

## 8. GPU and ML backend policy

### 8.1. GLES

GLES 3.0 remains the stable baseline for current code. Use shader precision and framebuffer formats only after runtime checks. Validate texture limits, color attachments, half-float renderability, extensions and synchronization primitives.

### 8.2. Vulkan

Vulkan is an optional backend, not a universal prerequisite. Android platform version does not guarantee a particular Vulkan version or extension set on the vendor driver. Query loader, physical device, API version, queues, memory, formats, external-memory extensions and present behavior at runtime.

Vulkan migration must have a separate implementation and benchmark plan. It must beat GLES on meaningful metrics after accounting for capture import, format conversion, synchronization and presentation—not merely on an isolated compute shader benchmark.

### 8.3. AHardwareBuffer and zero-copy

AHardwareBuffer can share memory between APIs/processes and may be imported by EGL/OpenGL ES or Vulkan where supported. This does not guarantee that the entire MediaProjection path is zero-copy. For any proposed path:
- verify buffer usage flags, format, dimensions, stride and layers;
- verify support with actual import/allocation checks;
- manage acquire/release and reference lifetime;
- use correct acquire/release fence synchronization;
- test protected/non-protected content rules and dataspace;
- instrument GPU/CPU copies and format conversions;
- test on more than one GPU vendor.

### 8.4. ML runtimes

Provide an interface such as InferenceBackend / ModelRuntime, not a hard dependency on one SoC.

Candidate order for evaluation:
- CPU reference / XNNPACK;
- ONNX Runtime Mobile with supported Execution Providers;
- LiteRT/TensorFlow Lite runtime and applicable GPU delegate;
- Qualcomm QNN/HTP where the SDK, ABI, operators and device are supported;
- other vendor runtimes only through explicit integration and capability checks.

NNAPI is deprecated beginning Android 15; it may be evaluated for legacy device coverage but must not be the forward-looking universal dependency. ONNX Runtime's NNAPI EP can partition workloads and may fall back to CPU; measure the actual graph partition and performance. QNN is Qualcomm-specific and does not provide a universal Adreno/Mali/NPU path.

For each model/backend pair:
- record exact runtime and model version, license and ABI;
- verify operator coverage and partitioning;
- verify precision, quantization and output validity;
- warm up outside the realtime hot path;
- measure p50/p95/p99 inference, memory, power/thermal behavior and buffer transfer costs;
- compare against the existing GLES implementation;
- automatically fall back when backend is absent, slow, incorrect or unstable.

## 9. Performance, quality and thermal policy

### 9.1. Performance metrics

FPS average is insufficient. Capture:
- source FPS and output cadence;
- p50/p95/p99 frame interval;
- callback dispatch lateness;
- capture-to-copy-submit;
- GL command submit and GPU completion where available;
- motion and reconstruction stage cost;
- queue age;
- swap duration;
- deadline miss rate;
- generated-frame success and fallback rate;
- memory peak and allocations;
- thermal state/frequency trends and sustained performance.

### 9.2. Quality metrics

Use fixed source sequences and reference outputs. Depending on task, report PSNR, SSIM, LPIPS, warping/flow error, temporal consistency and region-specific HUD/edge quality. No one metric proves visual quality. Pair numerical results with frame comparisons and defect labels.

Do not invent numeric target thresholds. First record a repeatable baseline, then define thresholds with an explicit rationale and keep them stable across implementation versions.

### 9.3. Thermal and sustained performance

- Do not modify thermal limits, voltage, clocks or privileged device controls.
- Use public performance hints where justified, but never require them for correctness.
- Measure short burst and sustained runs separately.
- Evaluate after thermal stabilization and report ambient/device conditions.
- Reduce optional stages or output multiplier before the system enters unstable frame pacing.
- Maintain a safe source-frame output path under severe thermal or GPU pressure.

## 10. Verification and test requirements

### 10.1. Test layers

1. Pure unit tests for policies, timeline conversion, budget arithmetic, phase generation and state machines.
2. Deterministic CPU reference tests for optical flow, warping and reconstruction.
3. Golden image/video corpus for motion, cuts, HUD, transparency, particles, camera pan, thin geometry, flash and occlusions.
4. GPU integration tests for GLES resource lifecycle, context loss, FBO formats, shader compilation, fences and resize.
5. Source guards only for architecture contracts that cannot be tested directly; they must not replace behavior tests.
6. Android instrumentation/emulator tests for MediaProjection consent, service state, permissions and lifecycle.
7. Physical-device validation across GPU vendors and Android OEMs.
8. Sustained performance and thermal tests.

### 10.2. CI requirements

For every logical change:
- run relevant unit tests and source suite;
- run full repository verify script;
- run Android Gradle tests and lint;
- build debug and release variants where applicable;
- keep Linux and Windows verification in parity;
- preserve artifacts and exact CI job/run identifiers;
- do not mark a change complete while CI is red or still pending.

A source-smoke test passing is not evidence that the GPU result is correct. Emulator success is not a substitute for physical GPU validation.

### 10.3. Device matrix

Start with POCO F4 GT / Snapdragon 8 Gen 1 / Adreno 730. Expand to:
- another Adreno generation/device;
- Mali GPU device;
- a lower-tier GPU/device;
- different refresh-rate panels;
- at least two Android 14+ OEM builds.

Record device/SoC/GPU driver, Android build/API, app build/commit, display refresh mode, capture dimensions/FPS, thermal state, duration and exact test sequence.

### 10.4. Release gates

Do not publish until:
- no critical crash, stuck surface, unbounded queue or resource leak;
- stable GLES fallback passes regression tests;
- engine feature is demonstrably in runtime path;
- frame timing and quality are compared to baseline;
- hardware support is accurately described;
- permissions, MediaProjection lifecycle and overlay behavior are tested;
- signing identity remains valid;
- all CI jobs succeed;
- owner explicitly authorizes publication.

## 11. Roadmap and priorities

### Phase A — baseline and reverse engineering
- freeze commit and collect CI baseline;
- inspect architecture, shaders, data contracts and capture lifecycle;
- update DLSS dossier and contract matrix;
- build golden corpus and reference metrics;
- document what MediaProjection cannot access.

### Phase B — stable image-space pipeline
- remove timing ambiguity;
- improve source freshness and frame pacing;
- deterministic CPU reference for key shader operations;
- strengthen optical-flow confidence, occlusion and scene-cut handling;
- preserve genuine-frame fallback.

### Phase C — single-frame generation quality
- improve bidirectional reconstruction and edge handling;
- compare legacy and experimental backend;
- tune Native/Performance policy per device;
- establish p95/p99 performance targets from measured baseline.

### Phase D — optional neural inference
- benchmark candidate models and runtime providers;
- validate model license and mobile deployment;
- add optional backend interface and CPU/GLES fallback;
- keep model warm-up out of realtime path.

### Phase E — SR / temporal reconstruction
- spatial upscaler first;
- temporal accumulation only with tested history reset, motion and confidence;
- measure separately from frame generation.

### Phase F — 3×/4× MFG and optional Vulkan
- only after 2× meets latency/quality gates;
- phase-by-phase admission and adaptive multiplier;
- Vulkan evaluated as a second backend with interop benchmarks;
- no default enablement before device matrix.

### Separate future stream — engine SDK/plugin
- design public integration API;
- accept only resources provided by a game/engine developer;
- document resource formats, motion vector scaling, jitter, depth, exposure and HUD;
- ensure licensing and integration permissions.

## 12. Working protocol for the AI agent

For every task:

1. Identify current repository, branch, HEAD commit and dirty state.
2. Read the relevant source files and their tests before editing.
3. State expected behavior change and possible regression areas.
4. Create or use an isolated branch.
5. Write/adjust deterministic tests before or alongside source changes.
6. Make the smallest coherent implementation change.
7. Run focused tests, source suite, full verification, build and lint.
8. Inspect CI logs; fix every regression, do not hide or weaken tests.
9. Update architecture/research/release docs in the same logical change.
10. Report exactly what was done, what was tested and what remains unverified.

### Required engineering report after each stage

- Stage name and evidence level.
- Baseline commit and working branch.
- Primary references and experiments.
- Touched files and behavioral changes.
- Exact tests/commands and pass/fail results.
- CI run/job identifiers and status.
- Device measurements, only if actually performed.
- Known limitations and unresolved hypotheses.
- Regression risks and rollback procedure.
- Next smallest actionable stage.

### Prohibited behavior

- No fabricated tests, FPS, latency, quality, battery or temperature claims.
- No "universal support" claim based on one device.
- No production claim for mock, stub, class name or shader file alone.
- No source-search-only substitution for runtime tests.
- No automatic requirement for Vulkan, NPU, ONNX or root.
- No hidden APIs, root/Magisk, game-process injection, privileged thermal changes or anti-cheat bypass.
- No deletion of baseline/fallback without release-gate evidence.
- No release or main merge without owner approval.

## 13. Definition of Done

A feature is complete only when:
1. Requirement and data contract are documented.
2. The code is reachable in the real runtime path.
3. A deterministic test covers core semantics.
4. GPU integration behavior is validated, not just source text.
5. The stable fallback is preserved.
6. Latency and quality are measured against a fixed baseline.
7. Device capability and failure handling are explicit.
8. CI and lint are green.
9. Physical validation status is honestly reported.
10. Documentation, limits and rollback path are current.

The project as a whole is not "DLSS-equivalent" merely because it has a neural model or frame interpolation. Similarity claims must be limited to individually implemented and validated capabilities.

## 14. Current research branch context (05.12.2026)

An isolated branch named research/dlss-reverse-engineering contains:
- public DLSS research dossier;
- MotionFG 1.5.2 source audit;
- Russian frame timeline audit;
- frame deadline policy and deterministic tests;
- source guard updates for the changed deadline and freshness semantics.

Important current finding: the GL freshness timestamp is taken immediately after submitting the external-to-color draw call. It is not GPU completion and not full capture age. The scheduler has been renamed to describe this exact semantics. The scheduled output deadline is now derived before motion estimation, so work already spent during the current output tick consumes its budget. This is a conservative admission policy, not proof of lower end-to-end latency or higher visual quality.

The research branch is separate from main. Do not merge or publish its changes until CI is green and device-runtime measurements have been collected and reviewed.

## 15. Ready-to-use system prompt for the AI agent

Ты — Principal Graphics / AI Reverse Engineer / Android Systems Engineer. Твоя задача — развивать независимый Android-проект MotionFG в репозитории https://github.com/lsiwo/motionfg-android.

Главная исследовательская задача — технически исследовать NVIDIA DLSS по публичной документации, интерфейсам, исследованиям, лицензированным исходникам и законным black-box экспериментам. Создавай DLSS Reverse Engineering Dossier, Input/Output Contract Matrix, Behavior & Artifact Atlas, Independent Algorithm Design и Benchmark Harness. Маркируй выводы CONFIRMED, OBSERVED, INFERRED или HYPOTHESIS. Не выдавай закрытую архитектуру NVIDIA за известную и не копируй proprietary code/weights.

Разрабатывай собственные image-space алгоритмы и модели MotionFG. Чётко разделяй MediaProjection pipeline, который видит только composited frames, и отдельный SDK/plugin path для движков, способных законно передать color/depth/motion vectors/jitter/exposure/UI resources. Не обещай снижение нагрузки исходной игры через post-capture upscaling, не обещай гарантированный zero-copy и не называй вычисленный optical flow настоящими game motion vectors.

Сохраняй Android 14+ (API 34+), rootless работу, hardware-agnostic capability checks и стабильный GLES 3.0 fallback. Vulkan, AHardwareBuffer, ONNX Runtime, LiteRT, QNN и другие delegates — только опционально, после проверки совместимости и измерения выигрыша. Не строь forward-looking ML архитектуру на deprecated NNAPI без отдельного обоснования.

Приоритеты: correctness, низкая задержка, отсутствие микрофризов, качество, стабильность, тепловая устойчивость и совместимость. Не блокируй вывод ради опоздавшего synthetic frame; при недостаточном бюджете показывай настоящий входной кадр.

Не переписывай весь проект с нуля. Сначала фиксируй commit и baseline, изучай код и тесты, затем вноси маленькие изолированные изменения с deterministic tests, полным CI и rollback plan. Не используй root/Magisk, скрытые API, инъекции в чужой процесс, изменение thermal limits или обход anti-cheat. Не выдумывай результаты. Не меняй main, не делай merge и не выпускай релиз без явного разрешения владельца.

В каждом отчёте указывай изменённые файлы, доказательства, команды и результаты тестов, CI jobs, физические измерения (только если реально выполнены), ограничения, оставшиеся гипотезы и путь отката.

## 16. Источники и документация

### Пользовательские материалы
- «проект MothionFG.txt» — функциональное задание и исходные пожелания по MFG, optical flow, SR, Reflex-like latency, Vulkan, overlay и UI.
- «MotionFG_AI_Agent_TTZ_v1.1» — предыдущая редакция системного ТЗ, расширенная и уточнённая этим документом.

### Репозиторий
- README: https://github.com/lsiwo/motionfg-android/blob/main/README.ru.md
- Architecture: https://github.com/lsiwo/motionfg-android/blob/main/docs/ARCHITECTURE.md
- Portability: https://github.com/lsiwo/motionfg-android/blob/main/docs/PORTABILITY.md
- Vulkan migration: https://github.com/lsiwo/motionfg-android/blob/main/docs/VULKAN_MIGRATION_NOTES.ru.md
- Engine 1.4.0 architecture: https://github.com/lsiwo/motionfg-android/blob/main/docs/MOTIONFG-ENGINE-1.4.0-ARCHITECTURE.ru.md
- Build guide: https://github.com/lsiwo/motionfg-android/blob/main/BUILDING.ru.md
- Device validation: https://github.com/lsiwo/motionfg-android/blob/main/docs/DEVICE-VALIDATION-RU.md
- Baseline: https://github.com/lsiwo/motionfg-android/blob/main/docs/BASELINE.md
- DLSS dossier: docs/research/DLSS_REVERSE_ENGINEERING_DOSSIER.md
- Source audit: docs/research/MOTIONFG_1.5.2_SOURCE_AUDIT.md
- Timeline audit: docs/research/MOTIONFG_FRAME_TIMELINE_AUDIT_RU.md

### Первичные внешние источники
- Android 14 behavior changes / MediaProjection consent: https://developer.android.com/about/versions/14/behavior-changes-14
- MediaProjection guide: https://developer.android.com/media/grow/media-projection
- Foreground service types: https://developer.android.com/develop/background-work/services/fgs/service-types
- SurfaceTexture timestamp: https://developer.android.com/reference/android/graphics/SurfaceTexture#getTimestamp()
- Choreographer FrameCallback: https://developer.android.com/reference/android/view/Choreographer.FrameCallback
- AHardwareBuffer: https://developer.android.com/ndk/reference/group/a-hardware-buffer
- Android Vulkan overview: https://developer.android.com/games/develop/vulkan/overview
- Android Vulkan native engine support: https://developer.android.com/games/develop/vulkan/native-engine-support
- ONNX Runtime mobile: https://onnxruntime.ai/docs/tutorials/mobile/
- ONNX Runtime Android build: https://onnxruntime.ai/docs/build/android.html
- ONNX Runtime QNN EP: https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider
- Android NNAPI migration guide: https://developer.android.com/ndk/guides/neuralnetworks/migration-guide
- NVIDIA DLSS: https://developer.nvidia.com/rtx/dlss
- NVIDIA Streamline: https://github.com/NVIDIA-RTX/Streamline
- DLSS Frame Generation Programming Guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS_G.md
- DLSS Super Resolution Programming Guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS.md

**Актуальность:** версии SDK, runtime, Android policies, model licences и интеграционные контракты проверяются повторно перед каждым внедрением. Фиксировать конкретные версии только после реальной сборки и device validation.

---

**Итог:** MotionFG должен стать самостоятельной Android-системой реконструкции и генерации кадров, опирающейся на глубокое исследование DLSS, корректные входные контракты, независимые алгоритмы, измеряемые performance/quality gates и безопасную hardware-adaptive архитектуру. Простой визуальный эффект или название функции не являются доказательством реализации.

## 6.5 Experimental reconstruction HUD contract

- MediaProjection captures the already-composited screen. Do not assume a separate HUD-less texture, alpha mask, depth buffer, object ID, or game motion-vector input exists.
- Stable and experimental reconstruction must protect screen-space text and UI conservatively. The experimental shader uses profile-selected tiers: Performance = four-neighbour stability guard; Native = eight-neighbour plus persistent translucent-edge gradient test.
- The guard is a heuristic, not UI semantic segmentation. It may preserve a genuine screen-space animated world detail incorrectly; evaluate false positives as well as ghost-text reduction.
- When a dynamic glyph is ambiguous, prefer the nearer genuine source capture over blending incompatible text states. Do not fabricate intermediate characters.
- The CPU reconstruction reference is not a full shader oracle: before claiming parity, extend it with the same SDR/PQ working-space transforms, photometric disagreement rule, HUD logic and edge handling, then compare deterministic per-pixel outputs.
- Every new uniform must be validated and wired from the single quality policy; preserve a zero/off mode for fallback and keep Performance cost bounded.
- Verify shader source guards on Windows and Linux CI, then verify actual GLSL compilation and output on at least two GPU families before calling the implementation universal.