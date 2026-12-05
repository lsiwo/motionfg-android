# Android Feasibility Matrix

Версия: 0.1  
Дата: 6 декабря 2026 года

## 1. Возможности по архитектурному пути

| Возможность | MediaProjection image-space | Engine SDK/plugin | Решение |
|---|---|---|---|
| Захват финального color | Да, с системным согласием | Да | Сохранить текущий capture path |
| Depth | Нет | Да, если renderer предоставляет | Не имитировать depth по одному RGB как точный game depth |
| Object/camera motion vectors | Нет | Да | В image-space оценивать собственный approximate flow |
| Jitter/camera matrices | Нет | Да | Не заявлять DLSS-style temporal SR на MediaProjection |
| HUD/UI layer | Только эвристика после композиции | Да | Сохранить heuristic guard; plugin получает UI alpha/color |
| SR | Только post-capture image enhancement | Render-resolution reconstruction possible | Явно отделять visual resize от render-cost reduction |
| FG 2× | Возможно с ограничениями | Возможно с богаче данными | Приоритетный продуктовый milestone после benchmark |
| MFG 3×/4× | Только при достаточном deadline budget | Возможно, зависит от renderer | Не включать по умолчанию |
| Reflex-like scheduling | Только внутренняя очередь MotionFG | Может интегрироваться в игру, если есть контроль renderer | Называть собственным low-latency scheduler |
| Ray Reconstruction | Нет исходных ray data | Только специализированная RT интеграция | Не входит в MediaProjection roadmap |

## 2. Android capture and lifecycle

**CONFIRMED:** Android MediaProjection проектирует содержимое дисплея или выбранного app window на virtual display, который выводится в предоставленный Surface. Android 14 вводит app screen sharing и требует consent на каждую session. Один MediaProjection instance используется только для одного вызова createVirtualDisplay; для изменения размера используется resize и setSurface, а onStop должен приводить к освобождению ресурсов.

**MotionFG source-confirmed:** CaptureService получает MediaProjection по user consent, регистрирует callback, использует foreground service type MEDIA_PROJECTION, создаёт VirtualDisplay при первом attach, далее применяет resize/setSurface к действующей поверхности и реагирует на onStop.

Это сохраняется. Любые изменения permission/lifecycle сначала покрываются state-machine tests.

## 3. GLES baseline

Текущий production renderer — OpenGL ES 3.0. SurfaceTexture даёт external-OES image stream; он не является обычным VkImage. Capture, luma pyramid, flow, consistency, reconstruction и presentation находятся на GL worker/context.

**CONFIRMED:** current PORTABILITY/ARCHITECTURE docs и source confirm GLES 3.0 baseline; Vulkan renderer/device/swapchain отсутствует.

Vulkan POC требует отдельного пути на ImageReader/AHardwareBuffer, VK_ANDROID_external_memory_android_hardware_buffer, native window/swapchain, acquire/release и fence/semaphore sync. До измерений GLES остается production renderer.

## 4. Универсальность

«Универсальный» означает capability-driven execution:
- API level и MediaProjection availability;
- EGL/GLES version, OES external sampling, framebuffer formats;
- texture limits, memory headroom и allocation success;
- GPU stage timing, refresh rate и Choreographer behaviour;
- thermal status, codec/format capabilities;
- конкретный ML provider и поддерживаемые operators.

Название производителя/SoC не должно быть единственным условием. Если обязательная capability не поддержана, приложение объясняет причину и переходит к Original/Bypass. Это не означает, что every device гарантирует FG.

## 5. ML runtime

| Backend | Реальная роль | Gate перед включением |
|---|---|---|
| CPU/XNNPACK | Проверяемый reference/fallback | Correctness + end-to-end latency |
| ONNX Runtime Mobile | Portable model runtime | Operator coverage, ABI, memory, preprocess/sync cost |
| LiteRT / TFLite GPU | Alternative mobile delegate | Device-level delegate coverage and numerical equivalence |
| Qualcomm QNN | Optional Snapdragon adapter | SDK/license/ABI/operators and end-to-end gain |
| NNAPI | Legacy/experimental compatibility only | Не делать стратегическим единственным backend |
| Other OEM NPU | Optional adapter | Отдельная runtime probe и тестовая матрица |

Model loader обязан валидировать checksum, license, input/output shape, color-space normalization, precision, supported ops и output sanity. Недоступный/ошибочный provider не должен блокировать GLES fallback.

## 6. Первичная аппаратная матрица

| Device / GPU family | Цель | Текущий статус |
|---|---|---|
| POCO F4 GT / Snapdragon 8 Gen 1 / Adreno 730 | Primary regression target | Device tests not run in this work session |
| Mali device | Cross-vendor check | Device not supplied / not tested |
| Third GPU family | Wider portability | Later |
| RTX PC | DLSS black-box A/B | Not connected to current test environment |

Для любого заявления release-ready необходимы физические тесты разных GPU families и sustained run, указанный в основном ТЗ.
