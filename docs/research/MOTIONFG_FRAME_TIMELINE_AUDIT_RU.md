# Аудит временной шкалы захвата и генерации кадров

**Статус:** исходники ветки `research/dlss-reverse-engineering` проверены; исправление deadline реализовано; CI и реальные измерения устройства должны подтвердить результат.

## 1. Краткий вывод

В MotionFG используются несколько разных временных меток, которые нельзя считать взаимозаменяемыми:

1. **Timestamp содержимого от производителя** — `SurfaceTexture.getTimestamp()`, получаемый сразу после `updateTexImage()`.
2. **Время отправки copy draw-call** — `System.nanoTime()`, записываемое в `GlVideo.capture()` сразу после `glDrawArrays()`, который ставит преобразование external texture → app-owned color texture в очередь GL.
3. **Время запланированного выходного тика** — аргумент `drawTick(now)`: `Choreographer.FrameCallback.frameTimeNanos` в адаптивном режиме либо `System.nanoTime()` в timer-driven режиме.
4. **Время фактической отправки GPU-команд** — момент выполнения `gpu.output()` и последующего `eglSwapBuffers()`.

Важное исправление: бюджет экспериментальной генерации теперь привязан к третьей точке — началу запланированного output tick. Он больше не сдвигается на целый период относительно момента вызова `gpu.output()`.

При этом возраст кадра внутри deadline gate пока измеряется от второй точки, а не от producer timestamp. Это ограничение явно отражено в именах параметров и комментариях, но не устраняется сравнением разных часов без проверки их совместимости.

## 2. Проверенный путь кадра

### Захват

- `CaptureService` создаёт `VirtualDisplay` и передаёт ему входную `Surface`, полученную от `GlVideo`.
- `GlVideo.openInput()` создаёт external OES texture, `SurfaceTexture` и `Surface`, связанный с ним.
- `MotionEngine.consumeInput()` вызывает `gpu.latch()`; внутри `GlVideo.latch()` выполняется `updateTexImage()`, обновляется transform matrix и читается `getTimestamp()`.
- Полученный timestamp передаётся как content-time в `FramePacer.submit()`.
- Затем `GlVideo.capture()` отправляет draw-call для преобразования external texture в app-owned GL color texture и сразу после `glDrawArrays()` записывает `frameCopySubmitNs[slot] = System.nanoTime()`. GPU-копирование в этот момент ещё не обязано завершиться.
- `FramePacer` хранит content timestamp и application arrival time раздельно. Arrival используется для проверки, не простаивал ли уже принятый кадр в очереди приложения.

Это не путь `ImageReader`: исследуемая конфигурация использует VirtualDisplay → Surface → SurfaceTexture → external OES texture.

### Экспериментальная генерация

`GlVideo.drawExperimentalSafely()` передаёт в `EngineGpuFramePipeline.buildRealtime()` минимальный CPU timestamp двух copy draw-call. `EngineDeadlineScheduler` проверяет, сколько времени прошло с момента отправки этих команд в GL очередь.

Ранее этот параметр назывался `sourceTimestampNanos`, хотя фактически передавался timestamp после отправки GL draw-call. Он последовательно переименован в `oldestFrameCopySubmitNanos` / `frameCopySubmitNanos`: это не producer timestamp и не момент завершения GPU-копирования. Алгоритм admission-проверки возраста не менялся.

**Следствие:** текущая проверка ограничивает CPU-интервал после отправки GL-команды копирования. Она не включает задержку от формирования кадра VirtualDisplay до `updateTexImage()` и не подтверждает, что сама GPU-команда уже выполнилась. Поэтому её нельзя называть полной end-to-end capture age или временем готовности текстуры.

## 3. Что говорят публичные контракты Android

Документация `SurfaceTexture.getTimestamp()` указывает, что timestamp:

- выражен в наносекундах и обычно монотонно увеличивается;
- не зависит от коррекции системного времени;
- имеет source-dependent смысл и нулевую точку;
- в общем случае не должен сравниваться между разными SurfaceTexture или разными запусками, если источник не документирует такой контракт.

Android Graphics Architecture также описывает timestamp как метку, передаваемую производителем в BufferQueue. Для источников с временной семантикой это позволяет сохранить время захвата/показа кадра, а не заменять его временем получения приложением.

Документация `Choreographer.FrameCallback` определяет `frameTimeNanos` как время начала отрисовки кадра; этот timestamp выражен в timebase `System.nanoTime()`. Следовательно, он подходит для абсолютного deadline, построенного в той же шкале, что и CPU/GPU timing MotionFG.

Из этих контрактов нельзя автоматически вывести clock-domain конкретного VirtualDisplay на всех Android OEM/драйверах. Поэтому прямое вычитание `System.nanoTime() - SurfaceTexture.getTimestamp()` не добавляется без проверки на целевых устройствах.

Источники:
- https://developer.android.com/reference/android/graphics/SurfaceTexture#getTimestamp()
- https://source.android.com/docs/core/graphics/arch-st#timestamps-and-transformations
- https://developer.android.com/reference/android/view/Choreographer.FrameCallback#doFrame(long)
- https://developer.android.com/reference/android/hardware/display/VirtualDisplay

## 4. Исправление deadline

### До исправления

`MotionEngine.drawTick(now)` мог выполнить до вызова `present()` следующие операции:

- обработать и скопировать новый входной кадр;
- обновить лума-пирамиды при необходимости;
- выполнить оценку motion-поля для пары;
- проверить GPU completion/fence и готовность render slot.

Затем `MotionEngine.present()` создавал deadline как:

```java
presentStartedNs + SECOND / effectiveTargetFps()
```

Таким образом, предварительные операции текущего output tick не входили в бюджет экспериментальной генерации. Чем позже начинался `present()`, тем позже сдвигался абсолютный deadline. Это могло разрешать синтетический кадр, который уже не успевал в исходное окно текущего output tick.

### После исправления

Добавлена чистая политика `FrameDeadlinePolicy.nextPresentationDeadline(frameStartNanos, targetFps)`. Она возвращает:

```
deadline = scheduledOutputTick + 1 / targetFps
```

В `drawTick(now)` deadline вычисляется до motion estimation и передаётся через `present(..., presentationDeadlineNs)` в `gpu.output()`.

В адаптивном режиме `now` — `Choreographer.frameTimeNanos`; в свободном режиме — `System.nanoTime()`. Для обоих вариантов deadline строится в monotonic nanoTime timebase.

Это намеренно консервативное поведение: если часть периода уже потрачена на захват или подготовку motion-поля, генератор получает только оставшийся бюджет. Когда обязательные GPU stages не помещаются, experimental pipeline должен показать реальный кадр вместо запоздалого синтетического.

### Автотесты

Добавлены:

- `FrameDeadlinePolicyTest.java`: 60 Hz, 120 Hz, минимальная частота, неизменность deadline при задержанном начале GPU work, защита от переполнения, некорректный стартовый timestamp.
- `FrameDeadlineAnchorSourceSmokeTest.py`: проверяет, что deadline вычисляется до motion estimation, передаётся в оба вызова `present()` и не пересоздаётся от времени начала `gpu.output()`.
- `EngineDeadlineSchedulerTest.java`: проверяет старые/будущие/нулевые метки GL copy-submit.
- Все три теста включены в `verify.sh`.

Эти тесты проверяют логику и связность исходников, но не измеряют реальную задержку SurfaceFlinger или фактический момент scanout.

## 5. Runtime-проверка, обязательная до оценки качества

Нужен диагностический прогон с единой записью следующих событий:

| Событие | Метка |
|---|---|
| Получено уведомление SurfaceTexture о новом буфере | callback time в `System.nanoTime()` |
| Перед `updateTexImage()` | latch start |
| Сразу после `updateTexImage()` | latch end + producer timestamp |
| Сразу после отправки copy draw-call | `frameCopySubmitNs` (GPU completion не подтверждён) |
| Начало `drawTick()` | scheduled tick + callback dispatch |
| Перед и после motion estimation | CPU submit duration |
| Перед и после `gpu.output()` | generation submit duration |
| Вход/выход `eglSwapBuffers()` | swap duration |
| Следующий Choreographer callback | фактическое опоздание следующего output tick |

Для producer timestamp отдельно проверить на реальном VirtualDisplay конкретного устройства:
- монотонность и reset при переподключении VirtualDisplay;
- соответствие последовательных timestamp интервалам кадров;
- согласованность его абсолютной шкалы с `System.nanoTime()` на серии измерений;
- разницу между временем производителя и временем callback/latch.

Не сравнивать абсолютные timestamp разных clock domains до подтверждения их совместимости. Если сравнение допустимо только в пределах одного активного запуска, сбрасывать калибровку при пересоздании VirtualDisplay, SurfaceTexture или EGL context.

### Минимальная матрица

- Выход: 30/60/90/120 Hz, если поддерживается дисплеем.
- Источник: 24/30/60 FPS.
- Режимы: adaptive/non-adaptive, VSync on/off, stable/experimental backend.
- Нагрузка: стабильный кадр, панорама камеры, резкие cuts, частицы, HUD, искусственная задержка GPU worker 0–40 ms.
- Собирать p50/p95/p99 callback dispatch, capture-to-copy-submit, GPU completion (через отдельный диагностический timestamp/fence без блокировки), tick-to-swap, swap blocking, source-frame fallback rate, deadline miss rate, duplicate/replaced input frames.

Критерии успеха:
1. Поздний синтетический кадр заменяется ближайшим реальным кадром, а не ставится в очередь.
2. Уменьшается p95/p99 tick-to-swap и количество пропусков выходного deadline.
3. Нет роста input queue age, stale-pair rate и числа микрофризов при одинаковом source FPS.
4. Нет ухудшения стабильного GLES fallback.
5. Все сравнения проводятся при одинаковом разрешении, refresh rate, capture FPS и тепловом состоянии устройства.

## 6. Ограничения текущего результата

- Реальная съёмка Perfetto/FrameTimeline и измерение на POCO F4 GT / Snapdragon 8 Gen 1 ещё не выполнялись.
- Не доказано, что producer timestamp VirtualDisplay можно безопасно сравнивать с `System.nanoTime()` на всех OEM.
- Новое deadline-правило не гарантирует scanout к точному физическому моменту: SurfaceFlinger, BufferQueue, EGL swap interval и display present fences остаются отдельными этапами.
- Исправление не повышает точность optical flow само по себе; оно делает admission control строже и может увеличить число genuine-frame fallback в условиях перегрузки.
- Release, main и stable backend не изменялись.


## 7. Дополнительная проверка timestamp на VirtualDisplay

Android API официально предупреждает, что timestamp из `SurfaceTexture.getTimestamp()` обычно монотонен, но его смысл и нулевая точка определяются источником. API рекомендует использовать его прежде всего для интервалов между соседними кадрами; абсолютные значения нельзя безоговорочно сопоставлять между источниками и запусками.

В просмотренной AOSP reference implementation `VirtualDisplaySurface::onFrameCommitted()` sink buffer ставится в BufferQueue с `QueueBufferInput(systemTime(), false /* isAutoTimestamp */, ...)`. Это указывает на системную monotonic-time метку для соответствующей AOSP ветки. **Это не контракт для всех OEM/прошивок** и не заменяет проверку на устройстве.

Источники:
- Android API: https://developer.android.com/reference/android/graphics/SurfaceTexture#getTimestamp()
- AOSP VirtualDisplaySurface reference: https://android.googlesource.com/platform/frameworks/native/+/3a9b9aec7a0c04b74a278be5773fcfdaa2a04f4e/services/surfaceflinger/DisplayHardware/VirtualDisplaySurface.cpp

## 8. T-03 — ранее отсутствовавший stale-pair gate в обычном режиме

**Подтверждено первоначальным аудитом:** до исправления `FramePacer.beginPair()` не проверял локальный возраст `pendingArrival`; адаптивная ветка имела локальную queue-age проверку, а также дополнительное сравнение с source timestamp.

**Статус после исправления в исследовательской ветке:**
- обе ветки теперь применяют общий `SourceFrameStalenessPolicy` к локальным `pendingArrival` и `now`;
- обычный режим при устаревшем pending pair снижает factor до 1 и отдаёт реальный source frame без motion estimation;
- адаптивная ветка продолжает проверять, пройден ли source timestamp собственными content clock;
- потенциально некорректное сравнение абсолютного SurfaceTexture timestamp с локальным `now` удалено.

Первоначальный риск закрыт на уровне логики scheduler и покрыт host-side regression tests. Его влияние на микрофризы всё ещё требует runtime-теста: локальная arrival age не измеряет время до `updateTexImage()` и не доказывает возраст producer buffer до доставки в приложение.

**Не внедрять:** прямое вычисление `System.nanoTime() - pendingTime`. Producer timestamp остаётся отдельной временной шкалой до проверки её clock domain на целевых OEM.

## 9. Дополненный runtime протокол

### Локальные метки, безопасные к сравнению

Следующие времена записываются через `System.nanoTime()` и могут сравниваться друг с другом в рамках одного процесса:
- callback entry;
- latch start/end;
- copy draw submit;
- FrameCallback entry/dispatch;
- drawTick start;
- motion estimate start/end;
- generation submission start/end;
- swap enter/exit.

`SurfaceTexture.getTimestamp()` хранить отдельно как source timestamp. Сопоставлять с локальными временами можно только после проверки конкретного VirtualDisplay implementation/device timebase. Для GPU completion использовать уже существующие неблокирующие timer-query/fence механизмы; не вставлять `glFinish()` в штатный realtime-путь.

### Данные одного прогона

В заголовке каждого прогона сохранить: build commit, backend stable/experimental, Android build fingerprint, GPU renderer, capture/output dimensions, input FPS, requested target FPS, actual display mode, profile, adaptive on/off, VSync on/off, staged/direct output, thermal status.

В каждом 5–10 секундном окне собрать:
- callbacks, latches, accepted source slots;
- callback-to-latch p50/p95/max;
- latch duration p50/p95/max;
- latch-to-copy-submit p50/p95/max;
- scheduler queue age по local arrival timestamp;
- число stale/expired pair promotions и source-frame fallbacks;
- drawTick dispatch lateness и tick-to-swap p50/p95/max;
- swap duration p50/p95/max;
- GPU completion/fence latency p50/p95/max и max pending fences;
- missed output deadlines и replaced source frames.

Не писать каждый frame event в Logcat постоянно: это может само усилить нагрузку и изменить симптомы. Предпочтительны bounded histograms и редкий агрегированный отчёт.

### Perfetto / FrameTimeline

Для поиска микрофризов системный trace обязателен хотя бы на одном целевом прогоне. В Perfetto UI следует выбрать поддерживаемые текущей Android-сборкой источники FrameTimeline, SurfaceFlinger/compositor, graphics, scheduler и CPU frequency. Затем связать конкретные MotionFG tick/swap окна по времени с app/compositor frames и missed/late presentation.

Не полагаться на универсальный список trace categories shell-команды: набор data sources зависит от прошивки и версии Android. Системные snapshots дополняют trace:
```bash
adb shell dumpsys display
adb shell dumpsys SurfaceFlinger
adb shell dumpsys thermalservice
```

Сбор MotionFG:
```bash
adb logcat -v threadtime -s MotionFG:V
./tools/capture-motionfg-logs.sh
```
Для PowerShell используйте `tools/capture-motionfg-logs.ps1`. Перед передачей лога удалить приватные package names и прочие персональные сведения.

### План сравнения

1. POCO F4 GT / Adreno 730: stable vs experimental; обычный vs adaptive; VSync off vs on.
2. Удерживать сцену, разрешение, target, refresh mode и thermal state как можно более близкими.
3. Отдельно воспроизвести панораму, статичный HUD с мелким текстом, scene cut, particles/disocclusion и искусственную задержку GPU worker.
4. После этого повторить на устройстве другой GPU family (например, Mali); до такой проверки нельзя называть поведение универсальным.
5. Провести минимум три повтора каждого случая и сравнивать p95/p99, missed presentation и fallback rate, а не средний FPS.

## 10. Инженерное решение после дополнительного аудита

Пока не найдено доказательства, что global flow search или patch radius недостаточны. Их расширение сейчас увеличит texture/ALU work и может ухудшить deadline admission.

Следующий кодовый шаг должен быть адресным:
- shared `SourceFrameStalenessPolicy` уже добавлен для adaptive и ordinary mode; следующий шаг — по runtime trace измерить, уменьшает ли он stale-pair fallback и видимые микрофризы, а также отдельно оценить задержку до SurfaceTexture latch;
- если FrameTimeline покажет swap/compositor backpressure — доработать staging/pacing, не трогая flow;
- если растёт GPU completion — анализировать стоимость конкретных flow/reconstruction stages и quality tier;
- если очередь чистая, а изображения дают ghosting — тогда переходить к CPU golden references и точечному алгоритмическому изменению.

Физические измерения в рамках этого аудита ещё не выполнены. Все перечисленные причины остаются гипотезами до получения логов и системного trace.


## 11. Реализация после статического аудита: единая local-age policy

В исследовательской ветке добавлен `SourceFrameStalenessPolicy` и подключён к обоим режимам `FramePacer`.

- Adaptive mode сохраняет сравнение `scheduledContentTime` и `pendingTime`, потому что оба значения происходят из последовательности SurfaceTexture source timestamps.
- Убрано сравнение `now - nextTime` между локальным Choreographer/System.nanoTime и source timestamp. Оно предполагало совместимую абсолютную clock epoch, которую нельзя гарантировать всем OEM.
- И adaptive, и non-adaptive теперь используют `pendingArrival` и локальный `now` для queue-age проверки.
- Non-adaptive stale pair переводится в режим factor 1: кадр остаётся реальным endpoint и показывается как source frame; flow estimation для этой пары не запускается.
- Лимит возраста: максимум из трёх output periods и половины source cadence. Все входы этого policy используют положительные периоды и локальные monotonic timestamps.

Добавлены host-side тесты для границы допуска, просроченного кадра, неизвестного/будущего arrival timestamp и overflow, а также scheduler regression tests для adaptive/non-adaptive stale pair fallback. Проверка исходников дополнена запретом на абсолютное сравнение producer timestamp с local clock.

**Ограничение:** это защищает от задержки после app arrival/copy-submit. Возраст до SurfaceTexture latch по-прежнему не измеряется; для него нужен OEM runtime trace и проверенная clock-domain связь. Кодовая регрессия не заменяет тест на устройстве.
