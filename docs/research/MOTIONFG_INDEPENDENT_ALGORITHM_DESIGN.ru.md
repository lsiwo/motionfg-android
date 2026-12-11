# Независимый алгоритмический дизайн MotionFG

Версия: 0.1  
Дата: 6 декабря 2026 года  
Стратегия: сохранить baseline; сначала подтвердить контракт и benchmark; отдельные runtime paths

## 1. Два разных продукта внутри одной архитектуры

### A. MediaProjection image-space path

Вход: завершённое изображение, timestamp, геометрия поверхности и доступные Android capability data.

Нет: object motion vectors, depth, camera matrices, jitter sequence, exposure buffer, отдельного HUD/UI layer.

Это универсальный основной путь приложения. Его нельзя считать DLSS SR/FG input-compatible. Качество ограничено информацией, сохранившейся в flattened image.

### B. Engine SDK/plugin path (будущее)

Вход от согласованного renderer frame: color, depth, motion vectors, jitter, camera constants, exposure, temporal reset, UI/Hudless layers и resource lifetime/fences.

Это отдельный SDK-интерфейс для разработчиков игр/движков. Не является способом внедрения в произвольную стороннюю игру. Нельзя обещать его для MediaProjection.

## 2. Конвейер MediaProjection

1. **Capture / ingest:** сохранить MediaProjection permission lifecycle, SurfaceTexture/OES, размеры, crop transform, цветовой формат и timestamps.
2. **Timestamp normalization:** отделить source content timestamp от callback/arrival timestamp и output deadline. Выявлять monotonicity violation, повтор, freeze и слишком большой gap.
3. **Scene/cadence analyzer:** scene cut, flash, duplicate, freeze, pause/menu, geometry change. На discontinuity очистить pair/history state.
4. **Luma pyramid:** стабильные уровни для нечётных размеров, bounded allocation и runtime budget preflight.
5. **Bidirectional MotionEstimator:** построить A→B и B→A поля на одном pair ID. Текущий GLES patch matcher — reference и fallback.
6. **Confidence:** объединить локальную текстуру, неоднозначность best/second-best match, photometric residual и forward/backward consistency. Confidence не должна становиться высокой только из-за совпадения flat region.
7. **Occlusion / motion boundaries:** выявлять несогласованные направления и резкие границы потока. Не усреднять два вектора разных объектов в «среднее» движение.
8. **Phase reconstruction:** вычислять фазу из source timestamps и output content time, а не предполагать фиксированный input FPS. При валидных направлениях warping производится из обеих сторон; несовместимые выборки подавляются по reliability.
9. **Fallback:** ближайший действительный source frame при низкой confidence, cut, stale pair, disocclusion или пропуске deadline. Не выводить чёрный/старый synthetic frame.
10. **Presentation:** bounded latest-frame scheduling, Choreographer/vsync при корректном режиме, async GPU timing и раздельная телеметрия capture-to-present / stage / queue wait.
11. **Quality / SR:** отдельные пространственный и временной reconstruction stages; temporal history нельзя добавлять до validity/reprojection/reset design.
12. **Telemetry:** aggregate timings/counters, memory/thermal state. Не сохранять пиксели экрана и пользовательский контент.

## 3. Текущее подтверждённое baseline

Исходники 1.5.2 показывают:
- EngineGpuFlow строит tile-based coarse-to-fine patch search на luma pyramid.
- engine_flow.frag документирует RG как previous-to-current displacement в пикселях pyramid level, B confidence, A normalized photometric error.
- EngineGpuBidirectionalFlow строит оба направления.
- EngineGpuConsistency проверяет forward/backward residual и confidence, формирует reliability mask.
- engine_reconstruct.frag warp-ит sampling из двух source frames с interpolation phase; при низкой валидности выбирает temporal-nearest source.
- EngineGpuFramePipeline прогревает измерительную модель времени, планирует mandatory stages и reserves, повторно проверяет deadline после submission.
- FramePacer отделяет source content clock от output deadlines; adaptive path использует Choreographer.
- EngineQualityPolicy централизует Native/Performance budgets.
- Output path не содержит полноценного spatial/temporal SR; документация называет обычный GL_LINEAR output sampling.

Это source-confirmed описание, не утверждение об измеренном runtime throughput.

## 4. Независимые алгоритмические принципы

### Motion estimation

Первый шаг — не выбирать новую neural model. Нужно измерить текущий flow на golden suite и понять зоны отказа. Следующий исследовательский кандидат должен подключаться через интерфейс MotionEstimator и выдавать нормализованный контракт:
- pair ID / timestamp;
- flow A→B и B→A;
- direction, coordinate system и pixel scale;
- confidence/invalid mask;
- output dimensions and stride;
- backend timing и memory estimate;
- cancellation/failure semantics.

ML flow можно тестировать позже рядом с GLES baseline. Он принимается только если полная цепочка preprocess + inference + synchronization + postprocess показывает лучшую Pareto trade-off на реальных телефонах.

### Motion-boundary-aware flow sampling (research proposal)

Новый offline benchmark разделяет три класса: границы разных motion regions, границы validity/disocclusion и внутренние пиксели. Это важно: высокий EPE около disocclusion нельзя автоматически приписывать смешиванию двух движущихся объектов.

Следующий кандидат для исследования — edge-aware sampling tile-flow, но не изменение production shader:
- сначала интерполировать confidence/reliability и признаки неоднозначности отдельно от dx/dy;
- не смешивать соседние tile vectors, если их forward/backward consistency или motion-boundary evidence указывают на разные поверхности;
- сравнить bilinear baseline с confidence-weighted interpolation и nearest-valid-region fallback;
- на invalid/disocclusion boundary не экстраполировать flow из соседнего объекта; выбирать genuine-frame fallback на этапе реконструкции;
- отдельно считать EPE по motion boundary, validity boundary и region interior, а также image MAE/edge MAE, fallback rate и число high-confidence/high-EPE ошибок.

Это только план controlled offline ablation. Pixel masks синтетические и не дают доступного MediaProjection depth/segmentation. До полного benchmark и latency evidence ни один вариант не переносится в production GLES.

### Confidence-aware reconstruction

На каждом output pixel сравнивать:
- валидность координаты после warping;
- confidence соответствующего flow;
- bidirectional consistency;
- disagreement двух motion-compensated color samples;
- локальный motion-boundary evidence.

Если один источник значительно надежнее — использовать его. Если оба согласованы — смешивать по reliability. Если оба ненадёжны — брать ближайший к фазе реальный source frame. Заполнять отверстия агрессивно нельзя: это меняет неизвестные пиксели на выдуманные.

### Temporal history / reset

История должна иметь explicit validity:
- source frame IDs и timestamps;
- dimensions / color-space generation;
- context generation;
- camera/scene discontinuity;
- age limit и confidence limit;
- memory budget.

История очищается при surface geometry change, EGL context loss, scene cut, invalid timestamp, крупном source gap, color mode change и других событиях, делающих reprojection несогласованной.

### HUD / UI

MediaProjection path может только эвристически оценить статичный текст/структуру. Необходимо держать это отдельным heuristic pass, с собственной метрикой «HUD readability», а не смешивать с flow error. В plugin path HUD-less + UI alpha/color должны поступать от renderer, и composition должна быть описана явным blend contract.

### SR / AA

Сначала зафиксировать текущий масштаб/формат и качество linear sample. Затем проверять отдельные spatial filters против reference. Только после этого вводить temporal accumulation с reprojection validity. Sharpening ≠ Super Resolution. Upscaling после full-resolution capture не снижает render cost исходной игры.

## 4.1 Confidence calibration gate

Текущий confidence = texture factor × best/second-best separation — это эвристический score, не вероятность корректного движения. Его нельзя напрямую трактовать как процент достоверности или использовать как универсальный порог без проверки.

Golden benchmark теперь сохраняет для каждого flow tile:
- координаты центра и оценку dx/dy;
- confidence;
- best matching cost и second-best matching cost.

Для сцен с известным глобальным преобразованием (translation, rotation, scale) benchmark вычисляет EPE и группирует результаты в пять confidence bins. В каждом bin записываются количество тайлов, mean EPE и средние matching costs. Граничные тайлы и пиксели вне аналитически валидной области исключаются.

Критерии анализа:
1. Рост confidence должен в среднем соответствовать снижению EPE, но это проверяется на разных типах сцен, а не предполагается.
2. Отдельно искать high-confidence / high-EPE ошибки — это наиболее опасные ложноположительные оценки.
3. Пустые bins означают недостаточное покрытие, а не идеальную точность.
4. Не калибровать пороги по synthetic suite единолично; после него нужны реальные записи с ручной/синтетической ground truth и разные GPU/разрешения.
5. Изменять формулу confidence или consistency только отдельным экспериментальным candidate и сравнивать качество реконструкции, fallback rate и latency.

До закрытия этого gate production GLES confidence policy не меняется.

## 5. Профили и множители

- Original / Bypass: гарантированный genuine source output.
- Performance: меньшая глубина pyramid/refinement и меньше optional stages.
- Native / Quality: максимум измеренно полезного качества в пределах deadline.
- Neural: opt-in capability-checked model backend, выключен по умолчанию до положительных measurements.
- 2×: первый режим генерации, одна intermediate phase.
- 3× / 4×: разрешаются только при отдельном deadline admission каждой фазы и стабильном cadence; автоматическое снижение multiplier.
- Video export: отдельный throughput-oriented path, не блокирующий live path.

Любой публичный multiplier обязан отражать фактически выведенные unique synthetic frames, а не UI setting.

## 6. Scheduler policy

Порядок деградации:
1. не запускать синтез для stale/invalid input;
2. снять optional refinement / hole fill;
3. уменьшить multiplier и output target;
4. выдать latest genuine source frame;
5. явно показать fallback reason в UI/telemetry.

Нельзя задерживать genuine frame ради позднего результата. Нельзя использовать блокирующий readback как способ измерить GPU duration. p50/p95/p99 и missed-deadline share обязательны.

## 7. Backend policy

GLES 3.0 — production baseline и reference. Vulkan только отдельным backend после AHardwareBuffer import/synchronization POC и полного matched end-to-end benchmark на разных GPU families. ML runtime — backend interface, а не обязательный provider. CPU/XNNPACK остается fallback/reference для model validation. Vendor NPU — optional. Никакой root/privileged dependency.

## 8. Решения, запрещённые до закрытия gate 0A

- Mass shader rewrite.
- Удаление текущего GLES reference/fallback.
- Обязательное подключение RIFE/RAFT/другой модели.
- Объявление MotionFG «DLSS equivalent».
- Публичные claims об FPS, latency, battery, thermal или image quality без matched measurements.
- Объявление Vulkan/NPU универсальным решением только по названию SoC.
