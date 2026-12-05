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
