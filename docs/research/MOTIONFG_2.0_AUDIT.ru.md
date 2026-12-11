# MotionFG 2.0 — инженерный аудит и release gates

Дата: 2026-12-06. Цель: независимый MotionFG 2.0 по ТЗ v1.2, не ребрендинг 1.5.2.

## Фактический срез до исправления smoke wrapper

- Stable baseline: main `55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4`, версия 1.5.2 (52).
- Research head: `659bc5b4b531dfd0944244ad04496e4996d41936`; 183 commits ahead, 0 behind, 38 files changed. Recursive Git tree returned without truncation.
- Git compare: no changed production Java/Kotlin files or shader assets. Changes are research docs, Python/JDK benchmark, test-only GLES readback, verification and CI.
- Current build config: minSdk 34, targetSdk 35, compileSdk 37, Java 11 bytecode, GLES 3.0. No model runtime dependency or native Vulkan source in inventory.
- Release status now correctly identifies 1.5.2; former 1.5.1 mismatch resolved.
- OBSERVED: Linux and Windows failed on exact head 659bc5b in runs 47672838464/47672843030. CI logs show benchmark self-test completed but external smoke wrapper rejected the new summary because it still expected 16 scenes/42 phases. The wrapper was corrected at `8445f51411b8a2fc6449f54e4a7b2a56f3cb9fc9`; the authoritative internal tests retain exact counts.
- Gate 0 baseline 1.5.2 has historical successful CI evidence; current branch is not CI-certified yet.

## Runtime audit findings (CONFIRMED from inspected source)

| Subsystem | Evidence / existing behavior | 2.0 gap and acceptance |
|---|---|---|
| CaptureService | configureCapture(): creates VirtualDisplay when null, otherwise resize/setSurface; request ID rejects stale callbacks | Device lifecycle, consent, resize and protected-screen validation remain required |
| MotionEngine / FramePacer | separate GPU worker, bounded source slots, display pacing, fallback, VSync toggle; drawTick() polls readiness | Distinguish genuine/generated/fallback/submitted/completed/displayed; validate stale phase, missed-deadline behavior |
| GlVideo | pollRenderFence()/frameDrawn(): zero timeout normally, glFinish on failed/unexpected wait or fence creation | Exceptional synchronous waits may cause stutter (HYPOTHESIS); safe fault/recovery path must not reuse in-flight textures; measure before changing production |
| EngineGpuFramePipeline / Factory | optional engine, timer-query warm-up, allocation and context-loss cleanup | Actual shader output parity, GPU capture and stage budget evidence |
| EngineQualityPolicy / DeviceRenderBudget | single profile settings and conservative caps; software renderer detection, no SoC whitelist | Test real capabilities and pressure; don't infer identical quality on all GPUs |
| RenderPipelineProfiler | bounded histogram, mean/approximate p95/max, pressure/fence counts; CPU call time distinct from GPU completion | No p50/p99, true capture-to-display latency or disjoint real/synthetic completion accounting shown here |
| EngineBidirectionalReconstruction vs engine_reconstruct.frag | CPU reference bilinear tile samples and normalized RGB reliability blend; GLES uses edge/confidence-aware flow, color disagreement and linear SDR/PQ HDR blend | CPU reference is not numerical shader parity. Need separate tested shader-oriented candidate and actual GLES capture |
| MotionOverlay / RenderSettings | original compare, non-touchable presentation host, saved VSync | Show actual generation status/factor and backend cause; no unsupported Neural option |
| Spatial SR | docs/ARCHITECTURE.md and GL_LINEAR presentation source confirm no active SR | Develop separate spatial pass with edge/HUD/ringing evaluation, not rebranding linear scaling |
| ML / Vulkan | no active runtime backend in source/build inventory | optional providers only; never mandatory; no production promotion without tests |
| Export | VideoExport / VideoTimeline exist in baseline; codec fallback documented | separate export and live performance acceptance |
| Test-only GLES adapter | app/src/test/java; no runtime connection | golden capture/export hook and actual GPU evidence missing |

This is a repository-wide inventory and targeted audit of core paths, not a claim that every source line or all historical commits have been manually reviewed. No real-device result is claimed.

## Gate matrix (ТЗ §10–13)

| Gate | State | Exit criterion / blocker |
|---|---|---|
| 0 | historical baseline verified; current branch CI pending | exact-head Linux/Windows verify/test/lint/build and parity |
| 0A | public dossier and contract delta available; partially open | source-backed design, reviewer and RTX gap explicitly recorded; no claim about closed NVIDIA internals |
| 1 | CPU golden harness 17 scenes / 45 intermediate frames / 30 adjacent transitions | passing exact-head CI, overlay-specific metrics, GPU candidate export, timing and genuine/synthetic accounting |
| 2 | existing GLES baseline only | measured no-regression improvement, low-latency recovery, bounded queues |
| 3 | not passed | licensed model, verified CPU and hardware provider, warmup/cancellation/fallback and measured end-to-end benefit |
| 4 | baseline supports phase/multiplier settings; new neural/MFG gate open | measured per-phase deadline/freshness and device results |
| 5 | not passed | tested independent spatial and temporal reconstruction with HUD/edge/reset metrics |
| 6 | optional, not implemented | Vulkan interop lifecycle and matched Adreno/Mali measurements before promotion |
| 7 | blocked by final device qualification | two GPU families, sustained 30 min, signed artifact and owner release authorization |

## Implementation order

### 2026-12-08 — приоритет владельца: сначала полноценный продукт

Новый порядок исполнения ТЗ v1.2: **функциональная полнота → оптимизация → итоговая квалификация**. Этот порядок заменяет прежнюю очередность P0–P4, но не отменяет требования ТЗ, release gates, лицензионные ограничения и безопасный fallback.

1. Перенести уже реализованные Spatial/Temporal SR, motion/consistency и управление историей из диагностических классов в рабочий GLES-конвейер с opt-in режимом, реальным вызовом из рендерера и корректным lifecycle. Не объявлять тестовый шейдер рабочей функцией APK. Сохранить исходный кадр при отказе ресурсов, недоступном backend или нарушении дедлайна.
2. Завершить все функциональные требования ТЗ: FG/MFG, независимая реконструкция, реальный лицензированный ML-провайдер и модель, если предусмотрено ТЗ, выбор backend и прозрачный fallback, управление через интерфейс/overlay и VSync, стабильный capture lifecycle. Отдельно закрыть недостающие требования по экспорту, локализации, документации и упаковке согласно актуальному ТЗ. Vulkan — в объёме, предусмотренном ТЗ; не делать обязательным для устройств без поддержки. Standard без root; универсальный Android 14+ на основе capability checks, не списка SoC. Не подменять отсутствие модели, ML или backend декоративным переключателем.
3. Собрать отдельную функционально полную debug/alpha APK из рабочей ветки; сверить каждое требование ТЗ с фактическим runtime-кодом и доступным пользователю поведением. До функциональной полноты не тратить отдельные циклы на новые однотипные микробенчмарки, расширение количества пиксельных сравнений, переработку отчётов или полировку уже существующих диагностик. Минимальные компиляционные, smoke, безопасность ресурсов и регрессионные проверки остаются обязательными; существующий CI не отключать.
4. Только после функциональной полноты — комплексная оптимизация производительности, памяти, энергопотребления, плавности, качества изображения и интерфейса, реальные измерения. Затем полный release-gate аудит, физические Adreno/Mali испытания, длительная стабильность, подписанный RC и разрешение владельца на релиз.

Отчётность: перечислять закрытые функциональные требования ТЗ, реальные пути исполнения и APK; диагностические результаты отдельно. Не повышать проценты за один лишь тест, не считать неподключённый код завершённой функцией. Не заявлять превосходство NVIDIA/DLSS до сопоставимых измерений качества и производительности. Независимая clean-room реализация, без копирования закрытых весов/кода, обхода DRM или обязательного root. Стабильная ветка и публикация релиза остаются защищёнными.

No root, injection, DRM bypass, copied NVIDIA code/weights, forced thermals, or vendor-only mandatory backend. MediaProjection does not provide renderer depth, motion vectors or separate HUD layers. Version number changes do not constitute feature completion.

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



## Актуализация 2026-12-10 — исходное ТЗ и фактический SR runtime

### Источник требований

Полный исходный документ ТЗ v1.2 от 6 декабря 2026 года теперь доступен в источниках текущего Project и прочитан целиком (разделы 0–16). Поэтому утверждение выше о том, что полный текст ТЗ отсутствует во всех доступных источниках, является историческим и superseded. Сам файл пока не включён в Git-репозиторий; построчная матрица трассировки «пункт ТЗ → runtime-код → тест → доказательство → статус» ещё не создана. Следовательно, соответствие всему ТЗ и допуск Alpha по-прежнему не подтверждены.

### Уточнение по SR в рабочей ветке

Проверка точного source HEAD e7b70e4 (runtime-файлы не менялись в дочернем HEAD 3f2c936) подтвердила, что SR не ограничен CPU-reference:

- MotionEngine передаёт настройку RenderSettings.spatialSr в GlVideo.setSpatialSrEnabled.
- Путь вывода genuine-кадра вызывает spatialSource; при разрешённых условиях GlVideo.buildSpatial исполняет production assets engine_sr_block.frag и engine_sr_resolve.frag.
- Текущий пространственный путь opt-in, SDR-only и фиксирован ×2. При HDR, просроченном кадре, превышении размера/памяти, ошибке GL или неготовой поверхности он возвращает исходный кадр.
- Temporal SR использует только точную соседнюю genuine-пару (id-1, id), доступный experimentalPipeline.spatialHistoryMotion, scene gate, confidence/residual/bounds и deadline/age guards. При отсутствии пары остаётся spatial fallback; при ошибке temporal-проход отключается и сохраняется spatial fallback. Это не независимый temporal motion provider.
- Runtime SR memory caps — внутренние защитные лимиты, а не требования ТЗ: spatial ≤ 16 MiB для shift/output allocations; temporal ≤ 16 MiB для дополнительных targets. Физическая вместимость и deadline на Adreno не подтверждены.

Старое краткое описание в разделе 2.3 исходного ТЗ фиксировало baseline 1.5.2 на 5 декабря; оно не является описанием текущего research HEAD. Фактическое состояние выше проверено по текущему исходному коду.

### Исправленная интерпретация A-01–A-05

| ID | Текущий технический статус | Что остаётся |
|---|---|---|
| A-01 | SR реализован как opt-in SDR ×2. ТЗ §4.4 требует адаптивности масштаба/модели/качества, но не задаёт отдельный обязательный числовой список SR ×3/×4 или явный HDR-SR контракт. | Реализовать/проверить требуемую адаптивность по capability и метрикам; не объявлять SR ×3/×4 требованием без прямого пункта ТЗ. |
| A-02 | Temporal SR зависит от точной пары FG и experimental flow pipeline; безопасный fallback предусмотрен. | Проверить полноту reset/disocclusion/scene-cut и определить, достаточно ли такого источника motion для temporal SR по §4.4. Это техническая проверка, не запрос владельцу об исключении. |
| A-03 | Лимиты памяти — защитная политика реализации; ТЗ §8.3 требует preflight/учёт ресурсов, но не фиксирует эти числовые потолки. | Измерить реальные allocations, максимальные безопасные размеры и deadline на физическом GPU. |
| A-04 | Production ML provider/model не допущены. ТЗ §4.1 и §6.3 рассматривает ML/ускорители как опциональные и capability-driven. | Не заявлять neural runtime как готовый. Аналитический fallback остаётся базовым; ML — отдельная незакрытая опциональная функция. |
| A-05 | Android build/UI smoke подтверждены на эмуляторе, но live SR на физическом Adreno и его deadline completion не подтверждены. | Production shader GPU probe и затем физическое испытание POCO F4 GT. |

Эта таблица supersedes статусы «решение владельца требуется» в предыдущем provisional списке: по найденному ТЗ A-01–A-04 являются техническими gaps/ограничениями, а не основанием требовать waiver. A-05 требует физического доступа к устройству на этапе квалификации. Никаких исключений или Alpha-допусков не выдано.

### CI evidence и ограничения

Exact HEAD e7b70e4, run 48546582982: 21 CI job succeeded, publication job skipped; Android 14/API 34 launcher UI smoke succeeded и собрал 13 screenshots. Это подтверждает build/source/UI smoke в заявленной области, но не physical-device qualification. Exact HEAD 3f2c936, run 48551389351, был in_progress на момент этого среза; его результат нельзя считать пройденным.

Следующий безопасный шаг — offscreen GLES-проверка именно production spatial-SR shader assets. Новый тестовый lane компилирует все четыре SR shader assets, исполняет block/resolve на синтетических sRGB-входах и сравнивает readback с linear-RGB CPU reference. Scene/temporal shaders пока только link-ятся; temporal execution и physical Adreno qualification остаются отдельными этапами. Никаких изменений production renderer или main.


### Neural SR experiment result — KEEP_ANALYTIC

Run 48551389351, research-neural-sr job 149169060275 completed its experiments and quality audit. Shallow neural, deep residual and temporal neural SR did not pass the full policy; deep projected retained 29 violations, and guarded temporal passed only with zero changed pixels. The deep guard selected the analytic base. This does not satisfy A-04; it confirms that no neural SR model/provider is ready for production. The base analytic path remains the safe fallback.


## Актуализация 2026-12-11 — production temporal SR probe

Историческое указание выше, что production scene/temporal SR shaders только link-ятся, superseded. На code HEAD `f08629bf548012f8f8a48026ff8cd3005d0a5e31` `EngineSpatialSrProductionGpuProbe` исполняет production `engine_sr_scene.frag` и `engine_sr_temporal.frag` в offscreen Android 14 GPU probe: точная соседняя genuine-пара, CPU temporal-reference parity и fallback при invalid reciprocal flow, out-of-bounds motion, conflict mask, нулевом history weight и scene cut. CI run `48664404941`, job `149575666756` (`gpu-emulator-sequence (sr)`) завершился success. Это закрывает только эмуляторную проверку production shader assets; не физический Adreno 730, не live cadence/deadline, не 30-minute sustained, thermal/power или release gates. Следующий физический этап требует доступного POCO F4 GT владельца; устройство не подключено к этой рабочей среде.
