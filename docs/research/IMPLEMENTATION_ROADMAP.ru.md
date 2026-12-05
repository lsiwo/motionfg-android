# MotionFG Implementation Roadmap после baseline audit

Версия: 0.1  
Дата: 6 декабря 2026 года  
Working branch: research/dlss-reverse-engineering-2026-12-06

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
- публичные контракты SR/DLAA/FG/MFG/Reflex просмотрены;
- DLSS dossier v0.1, I/O matrix v0.1, artifact atlas v0.1 подготовлены;
- разделены MediaProjection и будущий renderer SDK/plugin path;
- установлено отсутствие эквивалентных game buffers в текущем capture path.

Остаётся:
- controlled black-box A/B на законно доступной RTX-системе;
- implementation runnable benchmark harness;
- воспроизводимые golden intermediate frames;
- утверждение thresholds после baseline measurements;
- уточнение version-specific vector conventions and resource lifecycle.

**Запрет:** пока gate не закрыт, не делать mass algorithm rewrite и не объявлять DLSS-equivalent качество.

## Этап 1 — Golden-frame harness

- Реализовать deterministic scene generator и timestamped dataset manifest.
- Добавить истинные промежуточные фазы для translation/rotation/scale/occlusion/HUD.
- Добавить PSNR/SSIM/warping/edge/HUD/cadence metrics.
- Подключить текущий ReferenceMotionSolver как CPU reference и GLES pipeline как candidate.
- Добавить метрики и percentile output в CI source suite без зависимости от устройства.

Gate: один и тот же dataset можно прогнать повторно и получить идентичный reference artifact/hash.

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
