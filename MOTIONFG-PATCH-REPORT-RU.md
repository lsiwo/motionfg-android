# MotionFG 1.1.1 — отчёт M5.15 о доработке генератора кадров

**Дата:** 29 ноября 2026 года  
**Версия исходников:** M5.15 (поверх подготовленной M5.14 основы)  
**Фокус:** качество оценки движения, точность хранения motion vectors, качество профиля и GPU fallback.

## Что изменено в генераторе

### 1. Профиль Quality без потери исходного разрешения

- Профиль `QUALITY` изменён с 67% на 100% захвата. Исходный кадр больше не уменьшается до интерполяции только из-за выбора Quality.
- Анализ движения в Quality ограничен 1080 пикселями по короткой стороне; NATIVE остаётся 900, BALANCED/PERFORMANCE — 720.
- Fine motion grid стал плотнее: шаг 6 px вместо 8 px; coarse grid — 32 px вместо 40 px.
- Сохранён штатный fallback выделения capture-буферов: при невозможности выделить запрошенный размер движок пробует уменьшенные размеры. Поэтому 100% — целевой размер профиля, а не гарантия на каждом устройстве.
- При переключении профиля внутри игровой сессии перестраивается плотность анализа сразу, но размер capture-поверхности применяется при следующем запуске сессии. Это сделано намеренно: не пересоздавать MediaProjection Surface и GPU-буферы в середине захвата.

### 2. Повышение точности в RGBA8 fallback

На устройствах, где рендер-цель RGBA16F недоступна, motion field хранится в RGBA8. Прежнее линейное распределение 8-битных кодов давало слишком грубый шаг для небольших смещений. Добавлено обратимое рациональное companding-преобразование с параметром 1.5:

- малые и средние нормализованные смещения получают больше уровней квантования;
- крайние значения диапазона остаются представимыми;
- RGBA16F сохраняет прямой линейный путь без companding;
- `flow`, `scene`, `reliability` и `interpolate` используют согласованное кодирование/декодирование.

Важно для корректной фильтрации: в companded-пути векторы декодируются по отдельным texel, а затем билинейно смешиваются в пространстве движения. Это применено для scene detector, reliability pass и Quality-interpolation. FAST сохраняет прежнюю одношаговую bilinear выборку, чтобы не добавлять лишние обращения к текстурам в самом дешёвом режиме.

Численная проверка на 100 001 равномерном образце показала уменьшение средней абсолютной ошибки квантования в нормализованном диапазоне:

| Диапазон | Отношение ошибки companded/linear | Снижение ошибки |
| --- | ---: | ---: |
| ±0.10 | 0.461 | 53.9% |
| ±0.25 | 0.569 | 43.1% |
| ±0.40 | 0.684 | 31.6% |
| ±0.60 | 0.866 | 13.4% |

Это только точность хранения вектора, не измерение итоговой визуальной метрики или FPS.

### 3. Контуры и пространственная согласованность

- В Quality уточнена обработка конкурирующих warped endpoints: при сильном конфликте и достаточно высокой уверенности обоих кандидатов алгоритм может выбрать одну исходную сторону вместо нестабильного смешивания несовместимых motion layers.
- Существующие проверки forward/backward consistency, confidence, scene cut, HUD и occlusion сохранены.
- FAST остаётся облегчённым путём; максимальная плотность сетки и expanded support включаются только в Quality.

### 4. Адаптация нагрузки

- Adaptive grid tiers остаются заранее выделенными; переключение уровня выбирает готовые текстуры.
- Quality имеет один защитный уровень: fine-step 16 px / coarse-step 48 px вместо базовых 6/32. Это снижает стоимость анализа при устойчивой GPU/thermal перегрузке.
- Переключение уровня не должно менять capture resolution или создавать/удалять GL textures посреди исходной пары.
- Профиль Quality требует заметно больше вычислений, чем Balanced/Performance. Никакой фиксированный FPS не гарантируется для всех GPU.

## Проверки

### Успешные

- `python3 tools/verify_source.py` — PASS (структура: 29 Java, 4 Kotlin, 11 fragment shaders, 167 используемых string keys).
- `python3 tools/verify_m4_runtime_freeze.py` — PASS (46 Java/Kotlin/assets files совпадают с baseline + post-M4.28 manifest; 10 удалённых legacy-upscaler путей отсутствуют).
- `python3 tests/MotionVectorEncodingFallbackSmokeTest.py` — PASS: monotonic inverse mapping, обратимость до квантования, улучшение точности RGBA8 и проверка uniform-plumbing/decoded-before-filter paths.
- `python3 tests/QualityProfileResolutionSmokeTest.py` — PASS: 100% profile, 6/32 grid, 1080 short-axis cap, adaptive fallback, bilingual UI description.
- `M5_12QualityArtifactAndBudgetSmokeTest.py`, `SpatialFlowReconstructionSmokeTest.py`, `EdgeAwareFlowSmokeTest.py`, `AdaptiveGridPreallocationSourceSmokeTest.py`, `GpuCompletionAdaptiveSourceSmokeTest.py`, `M2_9_SceneMotionGuardsSmokeTest.py`, `LiveModeUiGuardSmokeTest.py`, `OverlayLiveSettingsAndSystemUiSmokeTest.py`, `RenderPassSafetySourceSmokeTest.py` — PASS.
- `GenerationModePolicySmokeTest.java` — PASS.
- `M4_25RuntimeDeltaSmokeTest.py`, `M4_28RuntimeFreezeSmokeTest.py`, `RenderProfileComparisonToolSmokeTest.py` — PASS. Для profile-comparison smoke test восстановлены отсутствовавшие синтетические fixtures; это parser fixtures, не performance measurements.
- M4.5–M4.13 numerical/source regressions — PASS в отдельном запуске до общего внешнего лимита времени.
- Шесть frame-generation GLSL программ (`luma`, `flow`, `scene`, `reliability`, `interpolate`, `present`) успешно скомпилированы и слинкованы в headless OpenGL ES 3.0 контексте ANGLE/Mesa llvmpipe. Это проверка GLSL, а не результат на Android Adreno/Mali.

### Ограничение общего тестового набора

`bash ./verify.sh` не завершился одним полным запуском: внешний лимит 300 секунд был достигнут во время тяжёлой численной серии M4.4, после успешного M4.3 и множества предыдущих проверок. Позднее отдельный run M4.5–M4.13 прошёл, затем достиг внешнего лимита 180 секунд во время M4.14. Не заявляю полный aggregate `verify.sh` как PASS. Другие быстрые и профильные тесты запускались отдельно.

## Что не проверено

- APK не собран: в среде нет Android SDK/platform `android.jar`, `adb` и установленного Gradle; wrapper ссылается на Gradle 9.8.0, дистрибутив недоступен для загрузки из данного окружения. Старый APK не используется и не переименовывается под новый.
- Не запускалось на физическом Android 13+ устройстве.
- Не измерялись Adreno/Mali FPS, GPU time, frame pacing, температура, энергопотребление или пиковая GPU-память.
- Не проводилось сравнение golden-frame / SSIM / LPIPS на одинаковых игровых сценах.
- Программный llvmpipe не заменяет тест на смартфонном GPU и не характеризует производительность мобильной архитектуры.

## Почему нельзя честно обещать полное равенство DLSS/LSFG

NVIDIA DLSS Frame Generation интегрируется в графический конвейер игры и получает backbuffer, depth и motion vectors; для качественной обработки интерфейса также используются отдельные Hudless и UI buffers. Это прямо описано в актуальном Streamline guide/checklist. <https://github.com/NVIDIA-RTX/Streamline/blob/main/docs/ProgrammingGuideDLSS_G.md> <https://developer.nvidia.com/rtx/streamline/get-started>

Lossless Scaling LSFG 3 официально описывается как собственная ML-модель. Текущий MotionFG, напротив, получает уже сведённые изображения из MediaProjection и самостоятельно оценивает optical flow. У него нет доступа к глубине, настоящим игровым вектором движения, матрицам камеры или отдельным UI layers произвольной игры. Поэтому эти обновления заметно усиливают классический image-based генератор, но технически не превращают его в эквивалент DLSS Frame Generation или LSFG 3. <https://store.steampowered.com/app/993090/LosslessScaling/>

## Результат

Обновлённый исходный проект M5.15 подготовлен в отдельном ZIP. APK не включён, поскольку новая Android-сборка не была получена. Для оценки реального качества следующая обязательная ступень — matched captures на целевых смартфонах: исходные кадры + generated frames + GPU/thermal profiler, с одинаковой игрой, разрешением и frame rate для Native/Quality/Balanced/Performance.
