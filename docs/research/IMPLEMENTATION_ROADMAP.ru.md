# MotionFG Implementation Roadmap после baseline audit

Версия: 0.9  
Дата: 6 декабря 2026 года  
Working branch: research/dlss-reverse-engineering-2026-12-06

## Решение владельца 2026-12-07 — quality first

Сначала максимальная глубина независимого исследования DLSS и полнота/качество алгоритмов, затем отдельная фаза оптимизации. Не исключать дорогие offline-кандидаты до качественных сравнений. Сохранять воспроизводимый эталон, сравнивать его с оптимизированными вариантами позднее. Ограничения лицензий, корректный fallback и финальные device/release gates сохраняются. Standard и Magisk Advanced используют общее ядро. Первый отдельный эталон spatial SR: [SPATIAL_SR_REFERENCE.md](SPATIAL_SR_REFERENCE.md). Исторические результаты этапов ниже сохранены как история, а не текущий HEAD.

## Gate 0 — Baseline and repository intake

**Статус: выполнено по доступным GitHub/CI данным.**

- HEAD main: 55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4.
- Версия проекта: 1.5.2, versionCode 52.
- Release v1.5.2 опубликован 5 декабря 2026 года.
- Runtime: Android 14/API 34+, GLES 3.0, MediaProjection / VirtualDisplay / SurfaceTexture.
- Архитектура, portability, build docs, baseline, release status, key source modules, relevant shaders and test inventory inspected.
- Successful workflow 47519994594 on the same head: Linux and Windows verification jobs passed, debug APK uploaded, release job passed.
- Later workflow 47561826374 is cancelled; not counted as failed test.
- No device or RTX black-box measurement was available in this work session.

**Обнаруженное расхождение:** RELEASE_STATUS.ru.md описывал 1.5.1 как current, хотя HEAD/README/BUILDING и GitHub Release показывают 1.5.2. Оно исправляется документальным изменением в этой research branch.

## Gate 0A — DLSS reverse engineering

**Статус: частично выполнен; gate не закрыт.**

Завершено:
- публичные контракты SR/DLAA/FG/MFG/Reflex и публичное описание DLSS 5 просмотрены;
- dossier v0.2, I/O matrix v0.2, behavior atlas и independent design подготовлены;
- обязательный knowledge pack docs/research/dlss/ создан: 15 файлов по К1.6; learning-check questions and expected answers добавлены по К1.7;
- разделены MediaProjection и будущий renderer SDK/plugin path;
- установлено отсутствие эквивалентных game buffers в текущем capture path.

Остаётся:
- controlled black-box A/B на законно доступной RTX-системе;
- diff contract changes between pinned Streamline v2.14.16 and previous SDK tag; exact commit, all four guide versions, key header blob IDs and source/binary license boundary are now recorded;
- automated scoring learning checks и независимая проверка ответов;
- Android/GLES candidate capture adapter и воспроизводимый экспорт intermediate frames;
- утверждение thresholds после baseline measurements;
- уточнение version-specific vector conventions and resource lifecycle.

**Запрет:** пока gate не закрыт, не делать mass algorithm rewrite и не объявлять DLSS-equivalent качество.

## Этап 1 — Golden-frame harness

**Статус: v0.8 CPU-slice and parameter sweep passed Linux/Windows CI run 47582511782; полный Gate 1 ещё открыт.**

Реализовано:
- `tools/motionfg_benchmark.py` с командами generate / verify / baseline / cpu-reference / evaluate / self-test;
- CI report artifact с aggregate/per-scene JSON и manifest hash; итог CPU reference внесён в `BENCHMARK_RESULTS_2026-12-06.ru.md`;
- отдельный experimental candidate `auto-mean-std`, нормализующий global luminance shift только на flow inputs; mean/std и gain-only experiment modes остаются offline-only; default production candidate остаётся без normalization;
- 16 grayscale synthetic scenes, 42 phased reference images, timestamps and ground-truth parameters; per-sequence flow diagnostics expose forward vectors, confidence, matching cost, consistency rejection and known-translation EPE for controlled scenes;
- SHA-256/path/dimension validation, MAE/RMSE/PSNR/global SSIM approximation/edge MAE plus CPU flow diagnostics (mean dx/dy, confidence, match cost, consistency rejection, EPE);
- nearest/blend controls, JSON report и подключённый CPU reference candidate на базе существующих `ReferenceMotionSolver` / `EngineFlowConsistency` / `EngineBidirectionalReconstruction`;
- self-test включён в Linux/Windows verification; run 47580459014 прошёл обе платформы для v0.6; v0.7 flow-diagnostic/EPE sidecar passed Linux and Windows CI run 47581232593; it emits known-translation EPE, confidence and consistency rejection diagnostics.

Остаётся:
- [source adapter added; CI pending] подключить test-only GLES RGBA8 PBO adapter к отдельному renderer test hook/export harness без изменения production output path;
- [implemented in research source; latest CI pending] per-pixel analytic flow targets/validity masks for affine and layered scenes; homogeneous-tile EPE and explicit ambiguous/occluded counts;
- parameter sweep v0.8 result: larger patch improves aggregate/selected HUD+variable-interval scenes but regresses integer translation; wide search and coarse grid regress aggregate/EPE. Keep all profiles experimental and do not enable a global change;
- v0.9 isolates patch radius 4 and 6 with tile size 8 and displacement bound 32 against existing radii 3/5;
- добавить color/HDR, temporal warping and cadence metrics;
- добавить timing sidecar (GPU/CPU stages, queue wait, capture-to-present p50/p95/p99) и физический capture adapter.

Gate: идентичный dataset и hashes при повторном запуске; минимум один MotionFG CPU/GLES candidate реально оценивается на тех же inputs; метрики временной стабильности и производительности отдельно от image metrics. CPU reference оценивается; standalone GLES output capture adapter source exists but test-hook/export wiring, physical Adreno/Mali capture and temporal/performance metrics remain open. Pixel-mask and adapter changes await CI.

## Этап 2 — Укрепление GLES pipeline

- Инструментировать stage timings и source age.
- Подтвердить bounded queue and latest-frame behaviour.
- Проверить reset на context generation, resize, timestamp discontinuity и scene cut.
- Расширить edge/occlusion/HUD synthetic regressions.
- Менять shaders только небольшими измеряемыми изменениями.

Gate: regression suite пройдена; прирост не основан на субъективном screenshot.

## Этап 3 — ML adapter experiment

- Добавить MotionEstimator interface, не заменяя GLES.
- Выбрать одну кандидатную модель только после сравнения input contract и license.
- Замерить preprocess + inference + postprocess + synchronization + memory.
- Проверить CPU/XNNPACK и ровно один аппаратный delegate на реальном устройстве.
- Автоматический fallback на GLES при ошибке, нехватке памяти или deadline miss.

Gate: доказана end-to-end польза, а не только скорость inference kernel.

## Этап 4 — 2× / 3× / 4×

- Стабилизировать одну phase для 2×.
- Проверить deadline и freshness для каждой phase.
- Затем тестировать 3× и 4×, с automatic reduction.
- Отдельно учитывать output/display cadence и latency growth.

Gate: каждый множитель измерен на физических устройствах, fallback не теряет реальный кадр.

## Этап 5 — Spatial / temporal reconstruction

- Сначала quality-tested spatial pass.
- Затем temporal history с reprojection validity, reset и disocclusion.
- Не называть sharpening Super Resolution.
- Не заявлять reduction of original game render cost при post-capture path.

Gate: golden-scene quality and sustained-device test.

## Этап 6 — Vulkan POC

- AHardwareBuffer/ImageReader acquisition and import;
- EGL/GLES vs Vulkan resource lifetime, fence sync and compositor path;
- validation layers and native lifecycle;
- matched end-to-end benchmark on Adreno and Mali.

Gate: measurable end-to-end benefit; GLES fallback retained.

## Этап 7 — Release candidate

- all automated suites, lint, signed build and signer continuity;
- at least two GPU families and Android 14+;
- 30-minute sustained test;
- latency/quality/thermal/memory reports;
- rollback plan and release notes;
- owner approval before tag/release.

## Правила branch/release

- Все исследования и изменения идут отдельными commits в research branch.
- Не push в main, не меняется tag, не публикуется release.
- PR должен быть draft до завершения review/tests.
- Каждая следующая работа начинается с конкретного gate и списка проверок.


## Приоритет владельца от 8 декабря 2026: от простых задач к сложным

Сначала закрывать малые автономные подзадачи с проверяемым критерием, затем переходить к интеграции и аппаратной квалификации. Не снижать требования ТЗ и не считать подзадачу целым Gate. Если простая задача ожидает CI или зависит от недоступного оборудования, продолжать следующую независимую доступную задачу; не объявлять первую закрытой без результата.

| Очередь | Подзадача | Критерий закрытия | Состояние на входе |
|---|---|---|---|
| P0, простая | Проверка сборки, исходников, lint, Linux/Windows | exact-head jobs success | Подтверждено для 1c2059e; повторить для нового HEAD |
| P0, простая | Общий автоматический барьер с GPU matrix и launcher | Все три upstream dependencies success; missing/skipped/failure fail closed | Добавлен, локальные fixtures пройдены, CI ожидается |
| P0, простая | Учет GPU- и UI-доказательств, исключение устаревших статусов | Точные SHA, run/job IDs и ограничения записаны | Доказательства 1c2059e зафиксированы |
| P1, простая/средняя | Полнота документов, источников, автоматические структурные проверки knowledge pack | Полный набор артефактов и проверка ссылок/меток; independent reviewer отдельно | Частично |
| P1, средняя | UI/локализация/доступность и безопасные fallback на API 34+ | Автотесты плюс реальные lifecycle/device tests где необходимы | Эмулятор прошел, физическое подтверждение открыто |
| P2, сложная | GPU качество, устранение микрофризов, реальные deadlines, оптимизация без ухудшения | Paired metrics, exact parity where required, real cadence and sustained runs | Offscreen emulator passed at 1c2059e, no realtime claim |
| P2, сложная | Собственный FG/MFG и пространственная/временная реконструкция | Интегрированная функциональность и измеримые non-regression gates | Research candidates; runtime qualification open |
| P3, сложная | Лицензированные ML provider, Vulkan POC, межвендорная поддержка | Matched evidence and safe GLES fallback | Open |
| P4, блокируется оборудованием | RTX comparison where accessible, Adreno/Mali, thermal, power, 30 min, signed RC | Полное ТЗ, физические тесты и owner approval | Open |

Этот порядок регулирует очередность доступных работ, а не изменяет формальные критерии Gate 0/0A/1–7. Сложные независимые задачи допустимы только когда более простые закрыты или объективно ждут внешнего результата.

## Фиксированный промежуточный прогресс

См. [PROGRESS_LEDGER.ru.md](PROGRESS_LEDGER.ru.md). Отдельно учитывать покрытие подзадач, доказательства выполнения и формальные gates; обновлять только по новым подтверждённым результатам. Рубрика не заменяет acceptance criteria.

## 2026-12-08 — обязательное согласование с ТЗ перед Alpha

Последнее распоряжение владельца: сначала функциональная полнота по ТЗ, затем оптимизация. Каждая наработка перед допуском в Alpha должна иметь проверяемое соответствие исходному пункту ТЗ. Если есть хотя бы одно расхождение, ограничение, неполная реализация или неясность требований, сообщить владельцу: точный пункт/источник, фактическое состояние, последствия, варианты (исправить сейчас или явно отложить). Не считать молчание или прошлое разрешение продолжать разработку согласием на исключение. Отложить конкретное требование можно только после явного решения владельца; сохранить его открытым в реестре, не менять знаменатель и не маркировать выполненным. Независимые согласованные задачи можно продолжать в research branch. Research debug/CI artifacts не являются допущенной Alpha. Не продвигать спорный функционал в Alpha, не публиковать Alpha как согласованную сборку, не менять main/tag, не ослаблять защитные и лицензионные требования. Минимальные проверки сборки и безопасности обязательны, полная оптимизация после функциональной полноты.

### Открытые вопросы допуска (HEAD 6cad196cce01517fe68d2164dbc679cf1befdff1)

Исходный полный утверждённый текст ТЗ v1.2 не обнаружен в доступном дереве репозитория и доступных источниках; roadmap/audit — производные, не заменяют ТЗ. Поэтому полное соответствие не подтверждено и допуск Alpha заблокирован до получения исходного ТЗ и проверки. В research-ветке уже имеются opt-in SR-изменения, но допуск не выдан.

| ID | Фактическое ограничение | Статус |
|---|---|---|
| A-01 | SR runtime только SDR и ×2, выход не меньше 2× захвата; 3×/4× существуют в исследованиях, HDR SR не интегрирован. Точные исходные требования к SR-масштабам и HDR необходимо сверить. | Решение владельца требуется |
| A-02 | Temporal SR зависит от уже подготовленной совпадающей соседней пары FG; при отсутствии пары — spatial/source; работает только на genuine output, не на generated output. | Решение владельца требуется |
| A-03 | SR дополнительные текстуры ограничены 16 MiB, temporal LR примерно до 262143 пикселей (примерно 640×360 проходит, 1280×720 не проходит), выходная поддержка на физических GPU не подтверждена. | Решение владельца требуется |
| A-04 | Новый нейросетевой провайдер и модель в рабочем runtime не завершены; FG/MFG и физическая квалификация остаются открыты. | Не выполнено; не отложено |
| A-05 | Runtime SR CI и исполнение на устройстве ещё не подтверждены на текущем HEAD; нет доказательства deadline completion. | Не подтверждено |

Никаких исключений по A-01–A-05 пока не согласовано. Это предварительный список ограничений по доступным производным документам и исходникам, не исчерпывающий аудит оригинального ТЗ.

## 2026-12-09 — исходное ТЗ получено, уточнение статуса Alpha

Получены и прочитаны исходные редакции v1.1 и v1.2. См. [TTZ_V1_2_INTAKE.ru.md](TTZ_V1_2_INTAKE.ru.md) для SHA-256, сверки A-01–A-05 с оригинальными разделами, exact-head CI и нового конфликта A-06 (Advanced/Magisk). Историческая запись об отсутствии ТЗ выше больше не актуальна; остальные ограничения и запрет допуска Alpha сохраняются. Никаких исключений или изменений ТЗ не принято. Рубрика и формальные gates без изменений.

## 2026-12-09 — MFM1 model provenance subtask

Completed a bounded P1 documentation/verification task: documented the research MFM1 checkpoint's exact binary contract, source-generated training procedure, feature semantics, score-only role, MIT repository provenance, synthetic-only metrics, opt-in debug/SDR boundary and limitations. A stdlib-only verifier is registered in Linux/Windows source suites; the neural-FG CI job re-trains the model and compares the output checkpoint byte-for-byte with the pinned asset. This does not select MFM1 as the final Optical Flow / Frame Interpolation deployment candidate and does not close Gate 3. The next ML selection still needs comparative candidate quality/latency/energy evidence and a qualified CPU/XNNPACK plus one hardware delegate on physical reference hardware.

## 2026-12-09 — next candidate-selection experiment

The MFM1 checkpoint is now covered by provenance and byte-reproducibility checks. The next independent experiment screens its actual motion-ranking role against the existing analytic SAD matcher using known-transform synthetic flow EPE, not only training cross-entropy or Java output parity. The screen reports mean/p95 EPE and per-scene exact-vector rate, excludes ambiguous/occluded/out-of-bounds pixels, and fails closed to KEEP_ANALYTIC when gains are insufficient or any scene regresses. It remains research-only; a positive result cannot replace the physical GLES/device Gate 3 comparison.

## MFM1 candidate evidence — do not over-read narrow synthetic pass

The initial 8-case MFM1 translation/photometric CPU screen showed a large EPE reduction, mainly under a global brightness shift whose offset lies within the model's training augmentation range, while the audit texture generator differs from training. This is useful in-distribution evidence only. The audit has been expanded with rotation, scale and target blur to test local-motion generalization; the initial PASS_RESEARCH_ONLY is not an admission result for the expanded set. Physical GLES/device comparison remains mandatory regardless of synthetic result.

## MFM1 training iteration after stress-screen rejection

The pinned MFM1 candidate remains KEEP_ANALYTIC after the expanded CPU EPE screen because blur and scale regressions violate the per-case gate. A separate same-contract augmented candidate is now trained with affine rotation/scale and target-only blur examples, then screened against the same analytic SAD baseline. The pinned asset is not replaced; no production decision is made until the augmented artifact passes exact-head checks and later physical qualification.

## Gate 3 provider path — LiteRT feasibility decision

Use LiteRT v2.4.1 CompiledModel API as the candidate integration surface; CPU/XNNPACK is the first safe backend. Do not call XNNPACK low-level APIs directly and do not use the legacy Interpreter API for new code. The MFM1 MLP maps to supported FullyConnected + Tanh operators. Qualcomm QNN/HTP is a technically plausible second provider for SM8450 (HTP V69), but QAIRT 2.52.0.261104 access, licensing/redistribution review, exact NDK compatibility and a physical Poco F4 GT are blockers. Do not download or bundle QAIRT until user access/approval is provided. Keep analytic fallback and do not promote the research model.

## Augmented MFM1 verification before GLES preview

The augmented candidate's strict-support synthetic screen shows 22.66% mean EPE gain and zero per-case mean/p95 regressions. Add a 2 percentage-point per-case exact-vector-rate guard and run Java parity on the exact augmented MFM1 binary. Only after those pass may a separate opt-in debug GLES asset be considered; no production promotion and no device-performance claim.

## MFM1 image-level quality gate before GLES preview

After synthetic flow-EPE and Java parity, compare final interpolated frames from analytic SAD motion + analytic splat against augmented MFM1 motion + the same splat. Use the established nine-scene benchmark and inspect MAE, edge MAE and temporal-delta MAE for every phase. No debug GLES asset should be created until this image-level audit passes; no physical performance claim until device testing.

## MFM1 final-frame quality result — KEEP_ANALYTIC

Exact HEAD \`a5cc97454e945005e9b307dd8c7070ae08c29028\`, Android CI \`48400930452\`, artifact \`MotionFG-learned-motion-image-audit-v1\` / \`16332214919\`: augmented MFM1 + analytic splat improves aggregate mean MAE 10.12% (28.3052 → 25.4395) over analytic SAD + analytic splat, but records 18 metric-level regressions across 8 of 27 frames. The regressions are concentrated in thin foreground (8), occlusion foreground (8) and HUD-over-motion (2). Decision is \`KEEP_ANALYTIC\`; no debug GLES asset, runtime default or production model promotion.

## Next isolated motion candidate — visibility-aware MFM1

Fine-tune the augmented MFM1 checkpoint with independently moving 1px/2px foreground lines, foreground-boundary patches, partial target occlusion and unmatched-source all-negative examples. Keep the 6→12→1 / 97-parameter contract and analytic fallback. Require exact-head flow-EPE gate (including per-case mean/p95 and exact-vector-rate guard), Java parity, and the same nine-scene/three-phase final-frame image gate. A pass remains research-only; only after all three pass may a separate opt-in GLES preview be considered. Do not change the pinned model or production behavior.

## Visibility-aware MFM1 image-quality result — KEEP_ANALYTIC

Exact HEAD \`ecbd628f3720280938bcfa685f7cad8a6b906aa9\`, Android CI \`48540380424\`, artifact \`MotionFG-learned-motion-visibility-v1\` / \`16401394974\`: the candidate passes synthetic flow-EPE (14.13% mean gain, zero per-case mean/p95/exact-rate regressions) and Java parity, but fails the final-frame image gate. Mean MAE improves 9.23% (28.3052 → 25.6937), yet 17 metric regressions remain across 7/27 frames, concentrated in thin foreground (8), occlusion foreground (8) and HUD-over-motion (1). Decision remains \`KEEP_ANALYTIC\`; no GLES preview or production promotion.

## Next isolated test — confidence-gated learned motion with analytic fallback

Calibrate one learned-confidence threshold on a disjoint seed set, then evaluate the selected threshold once on held-out seeds. Use learned vectors only above the threshold and preserve analytic SAD vectors below it. Apply the same final-frame MAE/edge-MAE/temporal-delta guard. Confidence is a ranking heuristic, not a calibrated probability. If calibration or held-out test fails, retain analytic SAD. No runtime or pinned asset changes in this experiment.


## Transfer-function audit for FG reconstruction

The existing golden-scene manifest explicitly declares `transfer_function: linear_synthetic`. Its grayscale frames are composed in that synthetic linear domain. The production SDR shader, by contrast, treats captured frames as display-referred sRGB and converts samples through the sRGB transfer function before reconstruction. The CPU ablation's `linear_warp` factor also applies sRGB decode/encode. Therefore the earlier `edge-ablation-000..111` result is valid only for the declared `linear_synthetic` benchmark domain; its mean `linear_warp` MAE delta (+4.215 code values) must not be generalized to the production sRGB input path.

Added a separate controlled sRGB-domain experiment: encode each fully composed synthetic source/reference frame using IEC 61966-2-1 sRGB, refresh the image hashes, then run the same eight reconstruction variants while asserting identical references and flow diagnostics across variants. This is an offline CPU diagnostic only. It does not change the renderer, admit a neural model, establish GLES parity, or provide device-performance evidence. Exact-head CI evidence is required before interpreting the result.


## sRGB factorial result and runtime-flow follow-up

Exact HEAD `e7b70e4ce8b0dd9189f43df2bef23c619565976c`, Android CI run `48546582982`, artifact `MotionFG-FG-sRGB-ablation-v1`: the 2^3 CPU factorial completed 360 comparisons over eight reconstruction variants and 45 synthetic frames per variant, with identical reference hashes and flow diagnostics across variants. In its sRGB-encoded grayscale domain, the mean effect of `linear_warp` was −1.9742 code-value MAE and −1.5544 edge MAE; phase weights were −0.0191 / −0.0370; confidence policy was effectively neutral (−0.0000045 / −0.000536). The combined 111 variant improved aggregate code MAE by 11.20%, edge MAE by 7.64%, and temporal-delta MAE by 9.38% over 000. Small regressions remain in static, duplicate, flash and integer-translation scenes; this is diagnostic-only and does not authorize renderer promotion.

Important scope correction: this factorial used CPU `flow_mode=correlation` without the runtime shader's parabolic subpixel refinement. The runtime GPU shader refines subpixel offsets for both Native normalized-correlation and Performance SAD modes. The existing two-variant sRGB transfer evaluator already provides code and linear-light metrics; it is now extended to test `011` vs `111` under the runtime-matched CPU references: `correlation-fractional` for Native and `reference` (SAD) for Performance. Each comparison preserves identical sRGB inputs, flow fields and references between candidates. No runtime change or release qualification until both mode-specific audits and physical-device gates pass.


## 2026-12-10 — SR runtime-path audit and production shader verification

Source review corrected the older baseline-only description: the current opt-in spatial SR path is connected to genuine-frame presentation in GlVideo, with engine_sr_block.frag + engine_sr_resolve.frag; temporal SR is gated by an exact adjacent genuine pair and experimentalPipeline.spatialHistoryMotion, with conservative scene/motion/deadline guards and spatial/source fallback. Scope is SDR ×2 only; no physical Adreno result is available.

The existing EngineSpatialSrGpuProbe and EngineTemporalSrGpuProbe use independently assembled reference shader strings. They do not execute the exact production SR asset files. A new test-only EngineSpatialSrProductionGpuProbe closes the spatial asset gap: load production color.glsl, link engine_sr_block.frag, engine_sr_resolve.frag, engine_sr_scene.frag, and engine_sr_temporal.frag; execute block/resolve on 15 synthetic sRGB cases (five geometries × three patterns, ×2) and compare to EngineSpatialSrReference after sRGB decode/encode, tolerance ≤1 code value. Scene/temporal assets are linked but not executed. The Android 14 software-GPU lane is offscreen only and is not live capture, Adreno performance, thermal, or release qualification.

Next after exact-head CI: execute the production temporal shader with a validated exact adjacent motion pair, scene-cut and invalid-history fixtures; then perform physical POCO F4 GT/Adreno qualification. No production behavior is changed by the probe.


## Neural SR decision — KEEP_ANALYTIC (2026-12-10)

Exact CI run 48551389351, research-neural-sr job 149169060275: shallow neural SR, deep residual SR and temporal neural SR all failed the complete quality gate. Deep projected SR improved some unseen groups but retained 29 policy violations; the guarded deep selector chose the analytic base with zero gain. The guarded temporal candidate passed only by changing zero pixels. No neural SR model/provider is admitted to runtime. Do not repeat this experiment without a materially new model, data, or hypothesis; return to functional completeness and the production shader/device validation path.


## Update 2026-12-11 — production SR shaders executed offscreen

The next action previously listed under the 2026-12-10 SR audit is now complete on exact code HEAD `f08629bf548012f8f8a48026ff8cd3005d0a5e31`: `EngineSpatialSrProductionGpuProbe` links all four production SR assets, executes spatial block/resolve, and also executes the production scene and temporal shaders through `runTemporalProduction`. The temporal probe covers an exact adjacent genuine pair, CPU-reference parity, invalid reciprocal flow, out-of-bounds motion, conflict mask, zero history weight and scene-cut fallback. Android 14 emulator lane `gpu-emulator-sequence (sr)` in CI run `48664404941` succeeded. This closes only the offscreen production-shader probe subtask, not Gate 5 or Gate 7. Physical POCO F4 GT / Adreno validation, live cadence/deadline, sustained thermal/power and a second GPU family remain open. The follow-on physical test requires the owner's device/access; no such access is available in this work context.


## Update 2026-12-11 — launcher accessibility source audit

The P1 UI/localization item received a source-level review at code HEAD `159631c94be835f6bcc8c57254d74cec61dea729`. Material 3 navigation items, chips, switches and buttons expose visible labels/selection or switch role in source; the decorative logo is intentionally excluded from accessibility naming. Existing Android 14 emulator smoke covers navigation, large text, orientation, theme and Russian locale, but does not inspect the complete accessibility node tree, TalkBack speech, traversal order or focus navigation. Audit: [LAUNCHER_ACCESSIBILITY_AUDIT.ru.md](LAUNCHER_ACCESSIBILITY_AUDIT.ru.md). Status remains OPEN; next safe step is a test-only API 34 accessibility-node instrumentation audit. No production UI code changed.


### Follow-up — launcher accessibility source assertions

Added static assertions to `tests/LauncherGlassSourceSmokeTest.py` for localized navigation labels and selected state, chip labels, switch role and single callback, capture-button name, and decorative logo handling. This test is included in `verify.sh`; no test execution on the new commit has yet been observed. It remains source-only; TalkBack/accessibility-node and focus-order qualification are still open.


### Follow-up — launcher accessibility-node audit implementation

Extended `tools/motionfg_launcher_smoke.py` to inspect UIAutomator accessibility-node metadata on every captured Home/Engine/Settings screen: enabled actionable node names, clickable bounds, class, selected/checked state; missing names/bounds fail closed. Offline fixtures cover labelled descendants and negative cases. The scope is node metadata only, not TalkBack speech, keyboard/D-pad traversal, contrast or physical device. Audit note: [LAUNCHER_ACCESSIBILITY_AUDIT.ru.md](LAUNCHER_ACCESSIBILITY_AUDIT.ru.md). Exact-head CI and emulator evidence are pending; P1 remains open.
