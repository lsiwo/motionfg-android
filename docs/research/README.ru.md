# Исследовательский пакет MotionFG / DLSS

Дата фиксации: 6 декабря 2026 года  
Исходная ревизия MotionFG: 1.5.2, commit 55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4  
Рабочая ветка: research/dlss-reverse-engineering-2026-12-06

## Назначение

Это инженерная база этапа 0A из ТЗ. Пакет исследует DLSS как систему входных контрактов, временной реконструкции, генерации кадров, управления артефактами и cadence. Он не утверждает, что закрытые внутренние алгоритмы или веса NVIDIA восстановлены.

## Состав

1. [DLSS Reverse Engineering Dossier](DLSS_REVERSE_ENGINEERING_DOSSIER.ru.md) — границы знания, системная модель DLSS, источники и открытые вопросы.
2. [Input/Output Contract Matrix](DLSS_INPUT_OUTPUT_CONTRACT_MATRIX.ru.md) — ресурсы, единицы, тайминг, lifetime и соответствие MediaProjection.
3. [Behavior & Artifact Atlas](DLSS_BEHAVIOR_ARTIFACT_ATLAS.ru.md) — типовые артефакты, причины, признаки и безопасные способы обработки.
4. [Независимый алгоритмический дизайн MotionFG](MOTIONFG_INDEPENDENT_ALGORITHM_DESIGN.ru.md) — архитектура собственного image-space и перспективного SDK-конвейера.
5. [Android Feasibility Matrix](ANDROID_FEASIBILITY_MATRIX.ru.md) — реальные возможности Android 14+, GLES, Vulkan, ML и аппаратной адаптации.
6. [Benchmark Harness Specification](BENCHMARK_HARNESS_SPEC.ru.md) — воспроизводимый план сцен, эталонов, метрик и устройства.
7. [Implementation Roadmap](IMPLEMENTATION_ROADMAP.ru.md) — этапы, gates, риски и порядок изменений.

## Статус на дату фиксации

| Элемент | Статус |
|---|---|
| Проверка HEAD, версии и опубликованного релиза | Завершено |
| Изучение архитектуры, ключевых GLES-классов, шейдеров и тестов | Завершено на уровне source audit |
| Проверка CI на исходном commit | Подтверждён успешный Linux/Windows run |
| Публичные контракты DLSS SR / FG / MFG / Reflex | Исследованы по официальным источникам |
| Reverse Engineering Dossier и Contract Matrix | Черновик v0.1 подготовлен |
| RTX black-box A/B эксперименты | Не проводились в этой среде |
| Runnable golden-frame harness | CPU v0.8: 16 сцен / 42 фазы, CPU reference, flow EPE/confidence/consistency diagnostics и mean/std/gain-only ablations; v0.7 flow diagnostics passed Linux/Windows run 47581232593; v0.8 parameter sweep passed Linux/Windows run 47582511782; GLES capture adapter/device metrics remain open |
| Физическая проверка Adreno / Mali | Не проводилась в этой среде |
| Массовая замена алгоритмов | Не начиналась и запрещена до закрытия gate 0A |

## Обновление 6 декабря 2026 года: benchmark v0.8

Реализован Python/JDK CPU harness `tools/motionfg_benchmark.py`: генерация PGM golden frames, timestamped manifest, ground-truth параметры, SHA-256 verification, nearest/blend controls, отдельный CPU reference candidate на базе существующих flow/consistency/reconstruction классов, MAE/RMSE/PSNR/global-SSIM approximation/edge-MAE и JSON report. Self-test проверяет 16 сцен, 42 фазы, CPU reference reconstruction, per-sequence flow diagnostics/EPE, two photometric ablations and three flow-parameter profiles на всех 42 фазах, идеальное совпадение и обнаружение повреждённого файла. CI run [47581232593](https://github.com/lsiwo/motionfg-android/actions/runs/47581232593) прошёл Linux и Windows для v0.7, включая flow-diagnostics sidecars and benchmark artifact. В Linux workflow сохраняются JSON-сравнения CPU reference / mean-std / gain-only / nearest / blend, manifest и per-sequence flow diagnostics. Результаты v0.3 и v0.6 зафиксированы в [Benchmark Results](BENCHMARK_RESULTS_2026-12-06.ru.md); v0.7 добавляет flow/EPE diagnostics.

Это только синтетический CPU baseline. Пока нет Android GLES capture/export adapter, temporal/latency sidecar, реальных GPU-stage measurements, цветных/HDR-метрик и физической сертификации Adreno/Mali. В v0.7 добавлен только aggregate tile-flow EPE для сцен с известной единой глобальной трансляцией; pixel-wise ground-truth flow и EPE для rotation/occlusion/particles отсутствуют.

## Метки доказательности

- **CONFIRMED** — подтверждено первичным публичным источником или конкретным исходным файлом MotionFG.
- **OBSERVED** — получено воспроизводимым выполнением теста/CI или физическим экспериментом. Обязательно указываются условия.
- **INFERRED** — инженерное следствие из подтверждённых фактов; это не описание закрытой реализации NVIDIA.
- **HYPOTHESIS** — предположение, требующее эксперимента.

Исходный код MotionFG подтверждает структуру реализации, но сам по себе не доказывает runtime-качество, FPS, latency, энергию или отсутствие артефактов. CI не является физическим тестированием телефона.

## Главный вывод

DLSS нельзя свести к одной модели интерполяции. Публичные контракты показывают зависимость от данных render pipeline: color, depth, motion vectors, temporal camera constants, exposure/jitter для SR, а также hudless/UI buffers и правильного resource lifetime для FG. Текущий MediaProjection-путь MotionFG получает готовое изображение без этих игровых буферов. Поэтому его самостоятельная реализация должна быть confidence-aware image-space системой с честным fallback, а полноценный путь с depth/object motion/UI layers возможен только через отдельный SDK/plugin-интерфейс в движке игры.

## Первичные источники

- NVIDIA DLSS overview: https://developer.nvidia.com/rtx/dlss
- Streamline DLSS Super Resolution Programming Guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS.md
- Streamline DLSS Frame Generation Programming Guide: https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS_G.md
- Streamline integration checklist: https://developer.nvidia.com/rtx/streamline/get-started
- NVIDIA Reflex: https://developer.nvidia.com/performance-rendering-tools/reflex
- Android MediaProjection: https://developer.android.com/media/grow/media-projection
- Android 14 behavior changes: https://developer.android.com/about/versions/14/behavior-changes-14
