# DLSS Reverse Engineering Dossier

Версия dossier: 0.2  
Дата: 6 декабря 2026 года  
Целевой проект: MotionFG 1.5.2  
Исходный commit: 55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4  
Статус: публичные интеграционные guides Streamline v2.14.16 сверены 6 декабря 2026 года; black-box-проверка не выполнена

## 1. Executive summary

DLSS следует рассматривать как набор связанных, но разных подсистем: Super Resolution, DLAA, Frame Generation, Multi Frame Generation, Ray Reconstruction и Reflex. У них разные входы, точки встраивания, временные зависимости и аппаратные ограничения. Официальные материалы NVIDIA раскрывают интеграционные API и значительную часть контрактов ресурсов, но не раскрывают закрытые веса, обучающую выборку и полную внутреннюю математику моделей.

**CONFIRMED —** официальное описание NVIDIA на дату исследования называет DLSS набором AI rendering technologies; SR использует несколько кадров низкого разрешения, motion data и feedback от предыдущих кадров; DLAA повторно использует SR-технологию при native resolution; Frame Generation и MFG формируют промежуточные кадры; Reflex предназначен для согласования CPU/GPU rendering pipeline. Источник: https://developer.nvidia.com/rtx/dlss

**CONFIRMED —** Streamline DLSS SR Programming Guide v2.14.16 требует render-resolution input color, final-resolution output color, depth и motion vectors, связанные с соответствующим viewport/frame. Для motion vectors в pixel space `mvecScale` задаётся `{1/renderWidth, 1/renderHeight}`; для normalized [-1,1] vectors — `{1,1}`. Jitter offsets передаются в pixel space; camera matrices не должны включать jitter offset. Exposure может передаваться отдельным 1×1 resource; если ресурс не задан или включён `useAutoExposure`, guide указывает auto-exposure mode. Это публичный integration contract, не раскрытие внутреннего формата temporal history или model tensors. Источник: [Streamline SR Programming Guide v2.14.16](https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS.md), sections 4–7 и 10; [integration checklist](https://developer.nvidia.com/rtx/streamline/get-started).

**CONFIRMED —** Streamline DLSS-G Programming Guide v2.14.16 требует backbuffer, depth и dense motion vectors, учитывающие camera motion и dynamic-object motion. Для UI recomposition предусмотрены Hudless scene color до UI и UI Alpha (preferred) либо UI Color+Alpha; размеры этих ресурсов должны согласовываться с backbuffer, а Hudless должен соответствовать color space/post-processing backbuffer. Frame-indexed constants/resources должны относиться к одному и тому же кадру, а tagged resources должны оставаться валидными до заявленного момента, включая Present. Guide отдельно требует capability-check `bIsVsyncSupportAvailable` перед показом соответствующего VSync control и рекомендует выключать FG в pause/loading/menu/no-game-frame состояниях. Источник: [Streamline DLSS-G Programming Guide v2.14.16](https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS_G.md), sections 0, 5 and 22.

**CONFIRMED —** DLSS 4.5 product page описывает Dynamic MFG и режим до пяти сгенерированных кадров на один отрисованный кадр (6× total multiplier) на поддерживаемом оборудовании RTX 50 Series. Целевой MotionFG scope 2×/3×/4× является более узким проектным пределом и не означает идентичности NVIDIA MFG. Источник: https://developer.nvidia.com/rtx/dlss

**INFERRED —** качество DLSS связано не только с моделью, но и с тем, когда в render pipeline берутся данные, соответствуют ли motion/depth/camera constants одному frame token, правильно ли обработана история и не переиспользованы ли ресурсы преждевременно. Это следует из публичного resource-tagging API, lifecycle requirements и integration checklist.

**OBSERVED — CI, не устройство —** baseline MotionFG 1.5.2 прошёл Linux и Windows в workflow 47519994594. Исследовательский CPU benchmark v0.7 прошёл Linux и Windows в workflow 47581232593: 16 scene definitions, 14 synthesis-eligible pairs и 42 phases; report включает CPU flow diagnostics и aggregate tile-flow EPE только для сцен с известной глобальной трансляцией. Это не production GLES output и не измерение FPS, GPU latency, энергии, температуры или визуального качества на физическом телефоне.

**HYPOTHESIS —** оптимальная независимая MotionFG-архитектура должна сохранять image-space baseline для универсального MediaProjection, но выделить отдельный, более информативный SDK/plugin-путь для движков, способных отдавать depth, object/camera motion vectors, jitter и UI layers.

## 2. Методика, границы и допустимые доказательства

Разрешённые источники: официальные NVIDIA programming guides, Streamline API и исходники в пределах лицензии, Android platform docs, научные публикации, патенты и законные контролируемые black-box эксперименты на доступной RTX-системе.

Не выполнять: извлечение закрытых весов или бинарных библиотек NVIDIA, обход DRM/anti-cheat, внедрение в чужие процессы, обход Android sandbox, использование закрытых SDK за пределами лицензии.

### 2.1 Метки

- **CONFIRMED** — первичный документ/API или конкретный исходный код.
- **OBSERVED** — воспроизводимое исполнение; указывать commit, команду, устройство, ОС, режим и условия. CI и физический телефон — разные классы наблюдений.
- **INFERRED** — инженерное следствие, не раскрывающее закрытые реализации.
- **HYPOTHESIS** — проверяемое предположение.

Утверждения вида «внутри DLSS используется именно такой optical-flow solver / число history buffers / форма сети» запрещены без первичного подтверждения или эксперимента.

### 2.2 Чего исследование пока не доказывает

- Нет доступа к RTX black-box стенду из этой рабочей среды.
- Не сняты контролируемые парные кадры DLSS Off / SR / FG / MFG.
- Не измерены NVIDIA pipeline timings, input-to-photon latency или внутренние стадии.
- Не восстановлены закрытые model weights, training recipe, exact architecture и internal feature tensors.
- Не доказана эквивалентность независимого MotionFG любому режиму DLSS.

Все соответствующие вопросы остаются открытыми. Отсутствие RTX-эксперимента не останавливает публичное исследование, но не позволяет маркировать гипотезы как OBSERVED.

## 3. DLSS как система

### 3.1 Super Resolution (SR)

**CONFIRMED:** SR — временная реконструкция результата высокого разрешения из более низкого render resolution. NVIDIA указывает, что используется несколько low-resolution frames, motion data и feedback от предыдущих кадров. Это не эквивалент обычного resize или sharpening.

**CONFIRMED:** интеграционный контракт включает:
- scaling input color в render resolution;
- output color в final resolution;
- depth;
- motion vectors;
- frame-indexed camera constants;
- motion-vector scale / convention;
- jitter offsets в pixel space;
- exposure texture, если доступна, либо auto-exposure;
- корректное состояние и lifetime ресурсов.

**CONFIRMED:** официальная integration checklist рекомендует размещать SR как можно ближе к началу post-processing. Неверные motion vectors вызывают ghosting; пропущенный/неверный jitter ухудшает AA и усиливает flicker; неверный exposure способен усиливать ghosting/flicker. При scene/view/camera jumps требуется camera-reset signalling. Эти требования описывают контракт интеграции, а не все внутренние операции модели.

**INFERRED:** временная история должна связывать color/depth/motion/camera state с согласованным номером кадра и reset-событиями. Если данные принадлежат разным моментам времени, reprojection становится семантически некорректной.

**Неизвестно:** точный внутренний формат history, число хранимых кадров, feature tensors, архитектура каждой модели DLSS 4.x/4.5 и все эвристики принятия/отбрасывания истории.

### 3.2 DLAA

**CONFIRMED:** NVIDIA описывает DLAA как использование той же SR-технологии на native-resolution input для AI-based anti-aliasing. Это не отдельный «универсальный фильтр резкости».

**INFERRED:** DLAA требует полноценного временного camera/motion/jitter-контракта даже при scale factor 1.0; отсутствие render metadata у MediaProjection ограничивает достижимую стабильность.

### 3.3 Frame Generation (FG)

**CONFIRMED:** Streamline FG programming guide требует backbuffer, depth и motion vectors. Для лучшей реконструкции UI предусмотрены:
- HUD-less scene color до наложения UI;
- UI Alpha либо UI Color and Alpha;
- optional bidirectional distortion field для определённых post-process distortion cases.

**CONFIRMED:** dense motion vectors должны учитывать camera motion и dynamic object motion. Depth должен быть согласован с depth data, использованной для motion vectors, и сопровождается корректными depth constants, например depth inversion.

**CONFIRMED:** при наличии Hudless и UI buffer можно включить UI recomposition: сцена и HUD обрабатываются раздельно, затем композятся. Это улучшает UI interpolation quality ценой дополнительного времени и памяти.

**CONFIRMED:** FG зависит от корректного resource lifecycle. Guide описывает tagging resources для конкретного frame и рекомендует помечать ресурс с реальным сроком доступности; преждевременное переиспользование/изменение буферов до Present способно вызвать corruption.

**INFERRED:** FG опирается на согласование геометрического движения и времени вывода, а не только на оптическое сравнение двух финальных изображений. Разделение HUD снимает неоднозначность интерфейса, которую нельзя надёжно разрешить по одному composited color frame.

### 3.4 Multi Frame Generation (MFG)

**CONFIRMED:** Streamline FG API позволяет задать число generated frames для каждого представленного application frame; например, три дополнительных кадра плюс реальный кадр дают 4×. Поддержка проверяется через state/capability query, а не предполагается по одному названию GPU.

**CONFIRMED:** текущая DLSS 4.5 product page описывает до пяти generated frames на один rendered frame в поддерживаемых конфигурациях RTX 50 Series и Dynamic MFG, который подстраивает multiplier под цель вывода/дисплей.

**INFERRED:** большее число промежуточных кадров повышает требования не только к total inference budget, но и к устойчивости кадровой последовательности, cadence, очереди presentation и накопленной задержке. Даже высокое число сгенерированных кадров не означает, что дисплей сможет показать их все без queue growth.

**Проектное отличие:** MotionFG начинает с 2× (одна фаза) и допускает 3×/4× только по измеренному deadline budget. Это самостоятельная мобильная политика, не перенос ограничений DLSS.

### 3.5 Reflex / low-latency

**CONFIRMED:** NVIDIA описывает Reflex Low Latency как синхронизацию CPU и GPU для just-in-time rendering, уменьшение/устранение лишней render queue и снижение CPU back-pressure в GPU-bound сценариях. Публичное описание также перечисляет stage latency metrics и отдельную Frame Warp функцию.

**Ограничение переноса:** MotionFG работает после того, как сторонняя игра уже отдала composited image. Оно не управляет игровым CPU submission, внутренней GPU queue, input sampling или камерой игры. Собственная политика MotionFG может управлять только собственной очередью захвата/обработки/вывода. Называть её NVIDIA Reflex или заменой Reflex нельзя.

### 3.6 Ray Reconstruction (RR)

**CONFIRMED:** NVIDIA описывает RR как AI replacement для hand-tuned denoisers в intensive ray-traced scenes, используя обученную AI-систему для восстановления дополнительных пикселей между sampled rays.

**Ограничение:** MediaProjection предоставляет только итоговое изображение. Ray samples, hit-distance/radiance inputs и контекст ray-tracing renderer недоступны. Точный публичный resource contract RR не установлен этими источниками и не должен выдумываться.

**Решение:** RR не входит в image-space roadmap MotionFG. Вернуться к нему можно только в отдельном интегрированном renderer/plugin, с публичным и лицензированным контрактом исходных ray-tracing данных.


### 3.7 DLSS 5 — 3D-Guided Neural Rendering

**CONFIRMED —** NVIDIA ADLR page (2026-09-01) describes DLSS 5 as a separate real-time generative rendering stage. Published inference conditioning includes current rendered frame, engine motion vectors, carried temporal state and artistic-direction values. The page describes a one-step pixel-space diffusion model, causal/deterministic inference and frame-to-frame temporal stability; training uses consistency supervision from renderer-derived scene attributes. This is not SR, DLAA, FG/MFG or RR. Exact model topology, weights, dataset, full scene-attribute schema and training pipeline remain **UNKNOWN-NOT-PUBLIC**. Source: https://research.nvidia.com/labs/adlr/DLSS5/.

### 3.8 Наблюдения из CPU benchmark v0.7 MotionFG (не DLSS black-box)

**OBSERVED — synthetic CPU reference, CI 47581232593:** генератор `motionfg-golden-v0.4`, manifest SHA-256 `d7fdfa51eded094f5c31e9c50542bae71a89397371cee573ec5f8f589baf363e`, 16 sequence definitions, 14 eligible pairs × 3 phases = 42 comparisons. Это тест существующего MotionFG CPU reference chain, не тест NVIDIA DLSS и не production GLES pipeline.

- Integer translation (GT 8/-4 px): средний forward vector 2.584/-2.195 px, aggregate EPE 7.566 px, confidence 0.751, consistency rejection 36.5%.
- Subpixel translation (GT 5.5/-1.25 px): EPE 19.510 px, confidence 0.033, consistency rejection 100%.
- Diagonal translation (GT -6/5 px): EPE 21.120 px, confidence 0.128, consistency rejection 100%.
- Variable interval (GT 4/3 px): EPE 12.369 px, confidence 0.423, consistency rejection 96.9%.
- Flash + translation (GT 6/-2 px): baseline EPE 27.392 px, confidence 0.036, consistency rejection 100%. Mean/std and gain-only photometric ablations снизили aggregate EPE до 21.068/20.884 px, но consistency rejection остался 100%, а reconstruction MAE для этой сцены не улучшился.

**Interpretation — INFERRED:** текущая основная точка отказа — не только image blending/reconstruction. При нескольких классах движения tile-based matching теряет правильное смещение или выдаёт недостаточную confidence; затем forward/backward consistency консервативно отклоняет весь/почти весь поток. На flash+motion одна лишь нормализация среднего уровня яркости улучшает численный EPE, но не делает поле достаточно согласованным для синтеза. Не ослаблять consistency thresholds ради роста generated-frame count без оценки артефактов и false acceptance.

В исходной версии harness EPE сравнивал tile-flow с единым глобальным вектором только для translation scenes. Текущая research revision добавляет аналитические per-pixel ground-truth targets и validity masks для translation/rotation/scale и нескольких layered scenes; tile EPE рассчитывается только для тайлов с >=75% валидных пикселей и >=90% пикселей доминирующего motion region. Это synthetic transform ground truth для оценки tile solver, а не per-pixel inferred flow, не real-world optical-flow benchmark и не показатель качества DLSS. Latest CI для этой ревизии pending.

## 4. Поведенческие выводы и frame pacing

**CONFIRMED:** Streamline FG умеет fixed и dynamic multiplier; Dynamic MFG управляет целевым output frame rate и должен сочетаться с подходящей frame limiter/presentation policy. В guide отдельно отмечены ограничения VSync/presentation mode и рост latency при multiplier выше способности дисплея принять кадры.

**INFERRED:** frame pacing — часть алгоритма качества. Старый синтетический кадр, показанный после deadline, может выглядеть плавно в изолированном image comparison, но увеличивает motion-to-photon lag и делает интерактивный опыт хуже.

**MotionFG source-verified:**
- adaptive output cadence использует Choreographer callbacks;
- FramePacer поддерживает content-time и отдельные output deadlines;
- frame phase берётся из source timestamps;
- при невалидном интервале / clock discontinuity выдаётся genuine frame;
- EngineGpuFramePipeline не разрешает synthetic output до прогрева measured cost model, при stale input или недостаточном бюджете;
- обязательные этапы flow/consistency/reconstruction и CPU/presentation reserves участвуют в deadline gate;
- при провале используется source-frame fallback.

Эти факты подтверждены исходниками и тестами планировщика. Они не доказывают, что система успевает на конкретном телефоне в реальной игре.

## 5. Сопоставление DLSS и текущего MotionFG

| Область | DLSS public integration contract | MotionFG 1.5.2 source baseline | Следствие |
|---|---|---|---|
| Input color | Render/backbuffer ресурсы на правильной стадии pipeline | MediaProjection SurfaceTexture, готовый composited image | Только image-space reconstruction |
| Depth | Присутствует для SR/FG | Недоступен | Нельзя точно разделить foreground/background по геометрии |
| Motion | Dense game vectors, camera + dynamic objects | Собственный tile-based luma matching flow | Векторы могут быть неоднозначны на flat/blur/occlusion |
| Jitter | Camera constants и pixel-space jitter важны для SR | Игровой jitter неизвестен | SR с temporal history нельзя считать DLSS-equivalent |
| Exposure | Exposure buffer или auto exposure | Нет игрового exposure value | Возможна ошибка при резких экспозиционных переходах |
| HUD/UI | Hudless + UI alpha/color ресурсы | Flattened image + screen-space heuristic | Нет гарантированной сегментации UI |
| Temporal history | Multiple frames/feedback documented; internals closed | История пар, timestamps, flow and scheduler state | Собственная простая история, с reset/validity guards |
| FG presentation | Streamline integrates with swapchain/present | Android Surface/EGL and app overlay | Только локальное pacing собственного вывода |
| Reflex | Game/CPU/GPU scheduling integration | Bounded app-side processing queues | Лишь локальная low-latency аналогия |
| RR | Ray-tracing-specific denoising domain | Нет ray data | Не реализовывать в MediaProjection |

## 6. Обязательные black-box эксперименты, когда RTX стенд доступен

Каждый эксперимент фиксирует:
- RTX GPU/driver/OS/game build и DLSS DLL/Streamline version;
- разрешение render/output, mode, refresh rate, VSync, Reflex state;
- scene ID, camera motion, UI state, warm-up interval;
- lossless input/output captures с одинаковой камерой и frame index;
- timestamps/FrameView data, если лицензированно и доступно;
- repeated runs и checksum всех исходных кадров/скриптов.

Минимальная серия:
1. Static scene: DLSS Off / SR Quality / DLAA — стабильность мелких деталей, shimmer, aliasing.
2. Camera pan and rotation — temporal stability, trails, edge lag.
3. Dynamic object crossing static background — vector/depth disagreement and occlusion.
4. Thin geometry, particles, transparency, motion blur — artifact signatures.
5. HUD over moving world, animated UI, fullscreen menus — HUD handling and mode suppression.
6. Exposure/flash/scene cut — reset and history invalidation.
7. FG 2× and MFG modes — phase timing, frame cadence, latency, duplicate/drop behavior.
8. VSync/refresh mismatch and GPU-bound vs CPU-bound — queue growth, pacing, Reflex contribution.

Не реконструировать внутренние веса по конечным изображениям. Результат black-box — только воспроизводимые внешние характеристики.

## 7. Открытые вопросы

| Вопрос | Статус | Как закрыть |
|---|---|---|
| Точная внутренняя архитектура моделей SR/FG/RR | HYPOTHESIS / закрытые детали | Не требуется для независимой реализации; не заявлять восстановление |
| Сколько кадров и какие признаки хранит DLSS temporal history | INFERRED частично | Документы + controlled A/B/патенты |
| Внутренние confidence и rejection thresholds | HYPOTHESIS | Black-box с контролируемыми артефактами |
| Точная motion-vector sign convention всех API versions | Неуниверсальна | Версионированный API contract, примеры и проверки в SDK |
| FG/MFG latency contribution каждого этапа | Не измерено | RTX FrameView/trace black-box |
| Как лучше оценивать HUD по flattened input на Android | HYPOTHESIS | Golden synthetic suite и реальные opt-in captures без хранения user content |
| Стоит ли ML flow на Adreno 730 | HYPOTHESIS | Benchmark на целевом устройстве; preprocess/inference/sync включить в latency |
| Польза Vulkan вместо GLES | Не доказана | Device-level A/B всего capture-to-present pipeline |

## 8. Источники

Полный source register, версии, лицензии и claims: [DLSS Knowledge Pack SOURCE_REGISTER](dlss/SOURCE_REGISTER.md).

Текущая версия открытых Streamline programming guides, сверенная при этой редакции: **v2.14.16**. Это версия публичных интеграционных документов, а не утверждение о доступности/идентичности всех закрытых DLSS runtime binaries, model weights или driver implementations.

1. NVIDIA DLSS overview: https://developer.nvidia.com/rtx/dlss
2. Streamline DLSS SR guide v2.14.16 (checked 2026-12-06): https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS.md
3. Streamline DLSS FG guide v2.14.16 (checked 2026-12-06): https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS_G.md
4. Streamline integration checklist: https://developer.nvidia.com/rtx/streamline/get-started
5. NVIDIA Reflex: https://developer.nvidia.com/performance-rendering-tools/reflex
6. Android MediaProjection: https://developer.android.com/media/grow/media-projection
7. Android 14 changes: https://developer.android.com/about/versions/14/behavior-changes-14

## 9. Вывод для реализации

Сначала завершить Contract Matrix, Artifact Atlas и benchmark harness. Далее укреплять только тот функционал, который подтверждается этими результатами. Текущий GLES flow остаётся reference/fallback. До появления воспроизводимых эталонов запрещено менять shader math массово, добавлять обязательный ML runtime или заявлять DLSS-level quality.
