# Behavior & Artifact Atlas

Версия: 0.2  
Дата: 6 декабря 2026 года

Atlas разделяет публично документированные проблемы интеграции и инженерные выводы для image-space MotionFG. Строка «возможная причина» не является утверждением о закрытой внутренней реализации DLSS.

| Артефакт / ситуация | Возможная причина | Что наблюдать / измерять | Безопасная стратегия MotionFG | Доказательность |
|---|---|---|---|---|
| Ghosting / trailing | Неверные или неполные motion vectors; устаревшая temporal history; exposure mismatch | След за объектом, зависание деталей, рост ошибки motion-compensated samples | Forward/backward validation; возраст source pair; cut/reset guard; ближайший реальный кадр при низкой confidence | CONFIRMED для влияния incorrect vectors/exposure в SR checklist; INFERRED для конкретной внутренней диагностики |
| Flicker / shimmering | Неверный jitter, нестабильная temporal history, алиасинг мелких деталей, изменение экспозиции | Временное колебание тонких линий/текстур на статичной сцене | Не накапливать сомнительную историю; тестировать static patterns; reset после clock/camera discontinuity | CONFIRMED для jitter/exposure влияния; прочее INFERRED |
| Двойной HUD / text ghost | UI включён в один общий image и интерполируется как часть сцены | Двойные glyphs, растянутые края текста, мерцание UI при движении фона | При наличии engine layers — hudless + UI alpha; MediaProjection — screen-space structure guard и temporal-nearest selection; не заявлять точную сегментацию | CONFIRMED FG guide рекомендует separate Hudless/UI; текущий MotionFG guard source-verified |
| Disocclusion holes | Объект открыл область, которой нет в одном из source frames; flow не может достоверно перенести невидимые пиксели | Чёрные/растянутые участки, неправильное заполнение за движущимся объектом | Bidirectional consistency, occlusion proxy, edge-aware sampling; неуверенные области — один source frame | INFERRED по геометрии задачи; механизм confidence fallback source-verified в MotionFG |
| Motion-boundary bleeding | Смешивание потоков foreground/background в одной окрестности | Двойные границы, размытый контур или промежуточный vector, не соответствующий ни одному объекту | Не усреднять несовместимые векторы; использовать nearest/edge-aware vector guide; проверять контурные synthetic scenes | INFERRED; текущий shader ограничивает усреднение по confidence и motion edge |
| Частицы / дым / прозрачность | Один pixel содержит вклад нескольких слоёв с разным motion | Полупрозрачные хвосты, исчезающие/сдвоенные частицы | Снижать confidence, использовать ближайший реальный кадр; в будущем engine path — отдельные motion/depth/layer data | INFERRED |
| Motion blur | Финальный пиксель уже интегрирует движение во времени; единый vector плохо описывает размытую полосу | Нестабильная ширина smear, двойной blur, «жёсткие» края | Confidence penalty для неоднозначных участков; не пытаться синтезировать каждый пиксель | INFERRED |
| Scene cut / flash / camera jump | Temporal history относится к другому состоянию сцены; сильная смена освещения может имитировать движение | Высокая фотометрическая ошибка, глобальная непоследовательность flow, дубликат/скачок timestamps | Scene-cut/flash detector; сброс пары/истории; direct source frame; не интерполировать через discontinuity | CONFIRMED camera-reset requirement в SR checklist; MotionFG guards source-verified |
| Неверный цвет / HDR instability | Разные transfer functions, tone-map stage или exposure в кадрах | Изменение яркости при смешивании, hue shift, banding | Цветовая нормализация и blending в общей linear working space; отдельные SDR/HDR tests; source fallback | CONFIRMED color space consistency for FG Hudless; MotionFG shader source handles SDR/HDR working spaces |
| Ringing / over-sharpening | Aggressive post-filter, неверная reconstruction kernel или repeated sharpening | Bright/dark halos, overshoot у контрастных краёв | Отдельный kernel benchmark; sharpening не называть SR; ограничивать усилие по контрасту | INFERRED; требуется benchmark |
| Blur / lost fine texture in SR | SR слишком поздно вставлен после post-processing, нет корректного mip bias или векторов | Смазанные мелкие текстуры, instability при движении | Engine path: правильная стадия до post-processing; image-space path: не обещать SR, пока нет воспроизводимого теста | CONFIRMED checklist |
| Distortion mismatch | Post-process warp не согласован с motion/depth resources | Геометрическое смещение / doubling на искажённых краях | Engine path: предоставить согласованный bidirectional distortion field; image-space: сбросить confidence в зонах неизвестного warp | CONFIRMED FG guide optional distortion field |
| Output queue growth / latency | Generated cadence выше display capacity; stale frames; слишком длинная GPU work queue | Рост capture-to-present, missed deadlines, старые output timestamps | Bounded queue/latest-frame policy; measured deadline gate; shed optional work; real-frame fallback | CONFIRMED FG guide описывает multiplier/VSync queue risk; INFERRED для Android mapping |
| Duplicate / frozen frame | Источник остановился или cadence нарушилась, но scheduler продолжает повторно синтезировать | Повторяющийся content hash, одинаковый timestamp или чрезмерный интервал | Duplicate/freeze detector; pause content clock; show newest real frame / hold with explicit state | MotionFG source-verified architecture; runtime data must be measured |
| Low-texture / flat region | Матчинг имеет много одинаково хороших вариантов, направление не наблюдаемо | Низкая variance и малая разница best vs second-best | Confidence must decrease; do not invent motion; temporal-nearest source fallback | MotionFG shader source-verified |
| Large fast motion beyond search range | Displacement exceeds solver budget or source interval grows | Saturated vectors, boundary errors, consistency rejection | Multi-scale pyramid, bounded search expansion only after budget tests; reject stale long-gap pair | MotionFG search configuration source-verified |
| Pause/menu/fullscreen overlay | Interpolation is unnecessary or UI dominates frame | Screen-wide UI; mostly static/flat image | Suppress generation or switch to source pass; preserve reusable resources where safe | CONFIRMED FG guide recommends disabling in fullscreen menus / large overlays |


| Global brightness flash, static scene | Broad luminance/exposure shift changes matching cost without geometric motion | Global mean/luma change, apparent flow energy, consistency rejection | Do not interpret global brightness change as motion; test history reset/photometric normalization only as separately validated candidate | OBSERVED v0.7: CPU reference static flash had 100% rejection; mean/std and gain-only ablations raised mean confidence to ~0.99 and removed rejection in this synthetic case |
| Flash plus real motion | Global photometric change and geometric displacement occur together; simple mean-shift normalization cannot separate them | EPE, mean tile vector, confidence and forward/backward rejection must be examined together | Keep conservative fallback; do not relax consistency solely to raise generated-frame count | OBSERVED v0.7: baseline EPE 27.392 px; mean/std 21.068 px; gain-only 20.884 px, but all modes retained 100% consistency rejection and image MAE did not improve |
| Subpixel / diagonal translation | Tile search/refinement and cost-curve confidence may fail to resolve small or diagonal shifts | Known global translation EPE; confidence; percentage of tiles rejected | Investigate refinement and coarse-to-fine prediction independently; keep source-frame fallback until false acceptance is measured | OBSERVED v0.7: subpixel confidence 0.033 / rejection 100%; diagonal EPE 21.120 px / rejection 100% |

## 1. Диагностические правила

1. Не судить о качестве только по одному screenshot. Для temporal artifacts нужны последовательности и reference output в одной временной фазе. Aggregate tile-flow EPE допустим только там, где известен единый ground-truth translation; он не заменяет pixel-wise flow ground truth.
2. Разделять ошибки motion estimation, reconstruction, color management и presentation cadence.
3. Сравнивать только одинаковые входные кадры, resolution, source interval, output phase и thermal condition.
4. Сохранять метаданные эксперимента, но не писать пользовательские screen contents в логи приложения.
5. Если источник недостоверен, timestamp сломан или frame deadline потерян — пропуск synthetic output лучше, чем показ устаревшего кадра.

## 2. MotionFG текущие защиты (source-confirmed, не device-certified)

- Luma pyramid и coarse-to-fine patch matching.
- Confidence, использующая texture variance, match uniqueness и photometric cost.
- Отдельные A→B и B→A motion fields.
- Forward/backward consistency masks.
- Edge-aware flow sampling и motion-compensated color disagreement при реконструкции.
- Scene/cadence/invalid timestamp guards.
- Adaptive FramePacer content clock и measured GPU-stage deadline gate.
- Safe source frame fallback при warming-up, stale input, budget miss или pipeline fault.
- Screen-space HUD structure guard; это эвристика, а не отдельный UI buffer.

## 3. Набор обязательных golden scenes

Static checkerboard / fine text; integer and subpixel translation; diagonal motion; camera pan; rotation; zoom/scale; independently moving foreground object; disocclusion; thin geometry; alpha particles; glass/smoke; motion blur; scrolling text; static HUD over moving scene; animated HUD; brightness flash; hard scene cut; duplicate frame; dropped frame; variable input intervals; pause/menu; SDR/HDR transitions.

Для каждой сцены нужен реальный reference intermediate frame, полученный из transform-aware renderer, а не просто среднее двух изображений.
