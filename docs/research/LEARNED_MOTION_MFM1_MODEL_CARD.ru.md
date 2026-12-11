# MFM1 — карточка исследовательской модели сопоставления движения

## Идентичность и происхождение

- Имя: **MFM1 / learned correspondence v1**.
- Источник обучения: **tools/motionfg_learned_motion.py**.
- Исходники и генератор принадлежат репозиторию MotionFG; сторонние предварительно обученные веса NVIDIA, RIFE, RAFT или иных проектов не используются.
- Репозиторий содержит лицензию MIT (**LICENSE**). Обучающая выборка генерируется самим скриптом процедурно; внешние наборы данных не используются.
- Состояние: экспериментальная модель, не утверждённая для production. Включение — только отдельной debug-сборкой и только для SDR.
- Проверяемый CI источник: Android CI run **48389476532**, artifact **MotionFG-learned-motion-v1** (artifact ID **16328850879**).

## Формат и архитектура

| Поле | Значение |
|---|---|
| Контейнер | MFM1 |
| Размер | 780 байт |
| Заголовок | 4 ASCII bytes: MFM1 |
| Параметры | 97 IEEE-754 binary64, big-endian |
| Сеть | 6 входов → 12 скрытых узлов tanh → 1 скалярный logit |
| Число параметров | 6×12 + 12 bias + 12 output weights + 1 output bias = 97 |
| SHA-256 binary | c5335b73e36abe085eaf481b6b6f9c001578e2d901da4b6a2d2289acfeadf62f |
| SHA-256 JSON checkpoint | b1e4be2862f0f501f7e6774349d32a43aa2b6dbf587a438b8297260ffe85eeed |

EngineNeuralFgFrameReference.LearnedMotion проверяет размер, SHA-256, magic и конечность/границы весов. GlProgram переводит 97 double-коэффициентов в float uniform для GLES.

## Входной контракт

Сеть оценивает одну пару соседних 3×3 patches. Для обучающего CPU reference входные патчи — grayscale SDR samples в диапазоне [0, 1]. Обозначим среднее mA/mB, стандартное отклонение sA/sB, а нормализованные отклонения nA=(A-mA)/max(sA,0.04) и аналогично nB. Вектор:

1. sum(abs(nA-nB))/36 — суммарное нормализованное расхождение.
2. max(abs(nA-nB))/8 — максимальное нормализованное расхождение.
3. mean(abs(A-B)) — сырое среднее абсолютное расхождение.
4. abs(mA-mB) — разница средних.
5. abs(sA-sB) — разница контрастов.
6. min(sA,sB) — общий нижний уровень контраста.

В GLES-эксперименте тот же шестимерный scoring применяется отдельно к каждому достаточно текстурному RGB-каналу; канальные оценки взвешиваются контрастом. Это не обученная RGB/HDR-модель: исходное обучение и CPU reference — grayscale SDR.

## Выход и роль в алгоритме

Выход — **скалярный logit для ранжирования одного displacement candidate**, не вектор движения и не RGB-кадр. Python reference выбирает кандидата с наибольшим logit; GLES переводит его в sigmoid-подобный penalty и добавляет ограниченную поправку к базовому RGB patch cost. Поиск остаётся ограниченным целочисленным окном радиуса 4 пикселя. Субпиксельное уточнение выполняется отдельной аналитической RGB-ошибкой.

Следовательно, MFM1 — небольшой learned patch-ranking компонент внутри гибридного optical-flow matcher, а не end-to-end optical-flow network, не полная модель Frame Generation и не модель с depth/motion-vector inputs.

## Обучение и результаты

- Детерминированный seed: 89173.
- Процедурная сцена: 20×16; случайная текстура, сдвиг по каждой оси от −3 до +3, gain, offset и ограниченный шум.
- 64 обучающие сцены; 24 positive и 24 hard-negative примера на сцену: 3 072 записи.
- 12 независимых hold-out сцен: 576 записей.
- 8 эпох; 12 скрытых tanh-узлов; бинарная упаковка — struct.pack(">97d", ...).
- CI report: held-out binary cross-entropy 0.010751964497813227; JSON checkpoint SHA-256 b1e4be2862f0f501f7e6774349d32a43aa2b6dbf587a438b8297260ffe85eeed; binary SHA-256 совпадает с закреплённым debug asset.
- Сборка и parity tests проверяют корректность контракта/вывода на синтетических примерах. Низкая synthetic cross-entropy не доказывает перенос на реальные игры, текст, HUD, частицы, motion blur, scene cuts или окклюзии.

## Ограничения и статус развёртывания

- Debug asset подключается только при -PmotionfgLearnedMotionPreview=true и только в debug source set.
- Runtime learned mode ограничен SDR; при отсутствующем/некорректном asset сохраняется analytic flow fallback.
- Не является XNNPACK, LiteRT, ONNX Runtime, Qualcomm QNN или аппаратным delegate.
- Не имеет production approval и не добавлен в production model catalog.
- Не квалифицирован на POCO F4 GT / Adreno 730 или других физических GPU.
- Нет доказательства end-to-end выигрыша по latency, quality, energy, memory или sustained thermal.
- Gate 3 items 3.3 и 3.4 остаются открытыми.

## Воспроизводимая проверка

python3 tests/LearnedMotionModelCardSmokeTest.py проверяет формат, digest, веса, исходный контракт, GLES uniform и debug-only SDR boundary. Research CI дополнительно обучает модель заново и сравнивает полученный motion.mfm с закреплённым asset побайтно. Это проверка происхождения и упаковки, не acceptance test качества на реальном контенте.

## Сравнение MFM1 с аналитическим motion matcher

Добавлен отдельный offline CPU-screen: \`tools/motionfg_learned_motion_audit.py\`. Он сравнивает MFM1 и существующий bounded SAD matcher по flow EPE на одинаковых процедурных сценах: random texture, diagonal, periodic checker, low texture, structured edges, gain/offset/noise, global flash и partial occlusion. Сцены оцениваются только по textured, in-bounds, non-occluded pixels с известным сдвигом. Критерий предварительного допуска: средний EPE лучше минимум на 1%, нет регрессии по сценам сверх 5% slack и нет регрессии p95. При провале остаётся KEEP_ANALYTIC. Это синтетический CPU screen, не GLES, не device, не latency/energy/thermal и не доказательство production quality. Отчёт создаётся в CI; результат будет зафиксирован после прохождения exact-head workflow.

### Расширение набора сравнения

К первоначальным translation/photometric/texture/occlusion cases добавлены stress-сценарии rotation 7°, scale 1.08 и blur целевого кадра. Для affine cases ground truth — аналитическое локальное поле; метрика EPE сравнивается с непрерывным смещением, exact-rate — с ближайшим целочисленным вектором. Результат этого расширенного набора ожидается от следующего exact-head CI. Текущий ранее полученный PASS_RESEARCH_ONLY относится только к первой, более узкой версии набора и не переносится автоматически на расширенный набор.

## Следующий изолированный кандидат

Текущая закреплённая MFM1 прошла воспроизводимость, но расширенный synthetic CPU screen вернул KEEP_ANALYTIC из-за blur/scale regressions. Добавлен отдельный augmented trainer с тем же MFM1 tensor contract (6→12→1, 97 параметров), но с обучающими примерами affine rotation/scale и target-only blur. Он выдаёт отдельный checkpoint/artifact и не заменяет закреплённый debug asset. Его EPE screen должен пройти те же per-case mean/p95 criteria; до результата остаётся KEEP_ANALYTIC.

### Проверка корректности affine patch support

Для rotation/scale cases EPE учитывает только те target 3×3 patches, все девять sample positions которых при inverse warp попадают внутрь исходного кадра. Тренировщик augmented candidate применяет то же правило, чтобы не маркировать заполненные внекадровые пиксели как положительные correspondence.

### Строже критерии синтетического допуска

Admission screen дополнительно требует, чтобы ни один сценарий не терял более 2 процентных пунктов exact integer-vector rate. Для текущего augmented candidate этот guard должен быть проверен на exact-head CI. Следующий обязательный шаг — Java parity для его отдельного MFM1 checkpoint; до него модель не готова к отдельному debug GLES asset.

## Следующий quality gate — итоговые кадры

Добавлен image-level audit на девяти независимых procedural benchmark scenes (translation, diagonal, rotation, scale, HUD, particles, thin foreground, occlusion, flash) и трёх промежуточных фазах. Сравниваются analytic SAD motion + analytic splat и MFM1 motion + тот же analytic splat; MFG1 fusion model не используется, чтобы изолировать вклад motion estimator. Критерии: минимум 1% среднего MAE gain и отсутствие per-frame регрессий MAE, edge MAE и temporal-delta MAE сверх 0,5% slack. Это CPU synthetic benchmark, не GLES/device test.

## Результат проверки итоговых кадров

На exact HEAD \`a5cc97454e945005e9b307dd8c7070ae08c29028\`, CI \`48400930452\`, augmented MFM1 + analytic splat дал mean MAE 25.4395 против 28.3052 у analytic SAD + analytic splat (улучшение 10.12%). Однако найдено 18 metric-level regressions на 8 из 27 кадров: thin foreground — 8, occlusion foreground — 8, HUD-over-motion — 2. Решение — \`KEEP_ANALYTIC\`; средний выигрыш не перекрывает регрессии по отдельным кадрам/метрикам. Полный разбор: \`docs/research/MFM1_IMAGE_AUDIT_RESULT.ru.md\`.

Следующий отдельный исследовательский кандидат использует fine-tuning augmented checkpoint на independently moving thin foreground, foreground boundaries, partial occlusion и unmatched-source negatives. Он сохраняет прежний binary contract и не меняет закреплённые веса.

## Visibility-aware MFM1 result

The isolated visibility-aware fine-tune retains the 6→12→1 / 97-parameter contract and adds independently moving thin foreground, boundary patches, partial occlusion and unmatched-source negatives. Its exact-head synthetic flow-EPE screen passes with 14.13% mean gain and zero per-case mean/p95/exact-rate regressions; Java parity also passes. However, the final-frame image audit still returns \`KEEP_ANALYTIC\`: mean MAE gain is 9.23%, with 17 metric-level regressions across 7/27 frames, concentrated in thin foreground and occlusion scenes. No GLES or production promotion.

The next research experiment is a confidence-gated hybrid calibrated on disjoint synthetic seeds, with analytic SAD fallback for low-confidence learned vectors. This does not change the pinned model or runtime.
