# Текущий статус — Motion FG 1.1.2 capture-source/full-display patch

Патч 1.1.2 закрепляет поведение источника захвата. На Android 14+ по умолчанию используется системный выбор приложения или всего дисплея; при необходимости доступен режим «Весь экран». На Android 13 (API 33) приложение использует стандартный MediaProjection consent flow и полноэкранный захват, без выбора отдельного приложения.

Прозрачное полноэкранное окно вывода Motion FG больше не получает `FLAG_SECURE`, чтобы прошивки, которые редактируют защищённое окно целиком, не превращали весь MediaProjection stream в чёрный. Выходной SurfaceView остаётся secure для защиты от самозахвата. События видимости отдельного окна не должны останавливать полноэкранную сессию.

**Ограничение:** защищённые исходные приложения/поверхности Android по-прежнему могут отображаться чёрными намеренно. Этот патч не обходит FLAG_SECURE исходного приложения. CI-проверки Linux/Windows и Release APK должны завершиться успешно перед публикацией; физическое тестирование на телефоне и реальные замеры FPS/задержки/температуры не заявляются.

---

# Текущий статус — M5.18 Device budget / stall-safe latency

M5.18 продолжает две пользовательские конфигурации Native/Performance. Pixel budget ограничивает capture canvas до выделения GPU-текстур; обе конфигурации сохраняют три source slots, чтобы активная пара не блокировала поступление следующего кадра. Luma pyramid строится только для интервалов, в которых планировщик ожидает реальную промежуточную фазу. Оценка FPS источника больше не переучивается по одному длинному stall: замедление подтверждается двумя последовательными интервалами. Performance использует более дешёвые contour/HUD выборки, Native сохраняет расширенную edge-aware обработку.

**Проверки M5.18:** структурный аудит (30 Java, 4 Kotlin, 11 fragment shaders, 160 string keys), Java scheduler/device tests, 77 комбинаций jitter, 1 152 симулированных device profiles, source/lifecycle/UI/build-parity guards и M4.2–M4.19 optical-flow binary32/equivalence regressions прошли в отдельных/групповых запусках. Runtime M4.28 SHA freeze проходит. Десять fragment shaders скомпилированы и слинкованы в headless GLES 3.0; `capture_yuv.frag` не проверен из-за отсутствия `GL_EXT_YUV_target` в host renderer. Единый `verify.sh` превысил 300-секундный лимит и не считается одним полным запуском; его медленные группы были отдельно завершены успешно.

**Не проверено:** Android Gradle/APK сборка, Android Lint, физический Android-смартфон, реальные FPS/frametime/input-to-display latency, температура/троттлинг, длительная сессия и matched A/B визуальных кадров на Adreno/Mali. Поэтому прирост FPS или миллисекунд latency не заявляется.

**Совместимость и ограничения:** минимум Android 13 и OpenGL ES 3.0. Performance рассчитан на очень ограниченные GLES 3 устройства, но буквально «любой калькулятор» не поддерживается: без GLES 3.0 или без минимально выделяемых motion buffers приложение должно перейти к реальным исходным кадрам без интерполяции. Текущий алгоритм — классический optical flow по готовому MediaProjection изображению, а не DLSS/LSFG neural frame generation; доступ к игровым depth/motion vectors и отдельному HUD отсутствует.

---

# Текущий статус — M5.17 Device-aware Native / Performance

M5.17 добавляет четыре аппаратных стартовых бюджета; Native стартует на один уровень плотнее, Performance использует консервативную базу. Capture scale и analysis cap подстраиваются под Android memory class/low-RAM, число CPU-ядер, GLES max texture и renderer string. На software/constrained пути отключён необязательный frame probe; профиль/размер холста обновляются одной транзакцией GL-потока. Если минимальная motion-grid не выделяется, остаётся только вывод реальных исходных кадров с сообщением о деградации.

**Проверки:** `verify_source.py`, 16 Java smoke-тестов и быстрые source/regression проверки прошли; M4.2–M4.19 exhaustive optical-flow группы прошли отдельными/групповыми запусками. Полный агрегированный `verify.sh` превысил лимит времени 240 секунд на тяжёлой серии, поэтому не маркируется как единый PASS. `ANDROID_HOME`/`ANDROID_SDK_ROOT` не заданы, Gradle executable не найден; свежая Android сборка/APK не выполнялась. Физических устройств, измерений FPS/frametime/температуры и Adreno/Mali A/B кадров не было.

**Совместимость и ограничения:** требуется Android 13+ и GLES 3.0. «Performance на любом калькуляторе» нельзя гарантировать буквально: на устройстве без GLES 3.0 или с невозможностью выделить минимальные flow buffers реальная генерация кадров не выполняется; приложение должно остаться в source-frame fallback. Такой fallback сохраняет изображение, но не вставляет промежуточные кадры.

---

# Статус Motion FG 1.1.1 — M5.16 Native / Performance

Текущая рабочая линия сосредоточена на генераторе кадров. Экспериментальные FSR EASU/RCAS, Qualcomm SGSR2, gather-вариант и их служебные ресурсы удалены из активного runtime. Оставлена одна понятная цепочка: захват кадра → luma pyramid → multi-scale optical flow → forward/backward confidence → scene-cut/occlusion guards → двунаправленная интерполяция → обычная `GL_LINEAR`-выборка вывода.

**UI/HUD:** M5.10 анализирует восемь соседних пикселей в окрестности 3×3, сравнивает Sobel-подобные градиенты и не смешивает два разных состояния текста. Для неподвижного HUD сохраняются экранные координаты; для изменяющихся значков/цифр выбирается ближайший настоящий кадр. Это снижает ghosting, но не гарантирует идеальную сегментацию: MediaProjection возвращает уже сведённое изображение, без отдельных слоёв игры/HUD, depth и игровых motion vectors.

**Разрешение:** новые установки по умолчанию выбирают Native (100%) для сохранения мелкого текста. Явно сохранённые настройки пользователя сохраняются; при ошибке выделения буферов остаётся автоматический переход на меньший размер захвата. Новые сторонние графические библиотеки не добавлены.

**Проверки этой итерации:** `tools/verify_source.py`; тесты M5.10 HUD, Native default, ArtifactGuard, EdgeAwareFlow, M2.9 scene guards, interpolation color, flow range, RenderPassSafety, live overlay/System UI, Compose, M4.28 runtime freeze; компиляция и линковка всех обязательных fragment-программ через headless Mesa OpenGL ES 3.2. Полный `bash verify.sh` ещё не следует считать пройденным до отдельного завершённого запуска; Android Gradle build / lint / APK, Windows Build Parity и физическое устройство не проверены.

**Не заявляется:** измеренный прирост FPS, отсутствие всех UI-артефактов, подтверждение на Adreno/Mali и готовность к релизу. Vulkan renderer не реализован. Для проверки качества нужны реальные парные захваты и тест на телефоне.

**Публикация:** GitHub push из этой сессии не выполнялся. Подписывающий keystore и пароли в патч не включаются. F-Droid metadata остаётся черновиком.

---

## M5.16 — два режима и оптимизация GPU-переключений

- В интерфейсе, игровом оверлее и видеоэкспорте оставлены только **Native** и **Performance**. Отдельный FAST/Precise selector удалён.
- Native: 100% исходного разрешения, precise optical flow, fine/coarse grid 6/32 px, analysis cap 1080 px. Performance: 85% capture, fast optical flow, grid 18/48 px, analysis cap 900 px. Явно заданный пользовательский canvas имеет приоритет над процентом режима.
- Предыдущие сохранённые значения Quality/Balanced (1/2) автоматически преобразуются в Native; Performance (3) сохраняется. Экспорт видео использует тот же выбранный режим.
- Повторный выбор того же режима больше не пересоздаёт подготовленные GPU motion textures: сбрасывается только индекс адаптивного уровня.

**Проверки M5.16:** `verify_source.py`, runtime SHA-256 freeze, Java scheduler/policy/GPU-budget tests, source guards UI/lifecycle/render-pass, tests Native/Performance migration and no-reallocation passed. M4.2–M4.19 flow regressions were run separately and passed, including exhaustive-equivalence and binary32 bit-identity sets. The single aggregate `verify.sh` exceeded the 300-second execution limit; its slow groups were run in separate commands and passed.

**Подробный отчёт M5.16:** `M5.16-VALIDATION-REPORT-RU.md`.

**Ограничения:** Gradle 9.8.0 wrapper could not download from `services.gradle.org` because of DNS resolution failure; Android SDK is absent. No APK, Android Lint, or physical-device performance/quality test is claimed. No measured FPS gain on Adreno/Mali is claimed.

Исторические отчёты RC9/M4 ниже сохранены как записи прошлых проверок; они не являются результатами проверки версии 1.1.1.


RC9 сосредоточен на снижении артефактов генерации: edge-aware восстановление поля движения, выбор надёжного слоя на границах окклюзий, более строгая проверка фотометрического mismatch и более плотная сетка optical flow.

**Проверено:** `bash verify.sh` — все локальные структурные, численные и smoke-проверки пройдены. Основные fragment shaders скомпилированы и слинкованы через headless Mesa OpenGL ES 3.2 (25.0.7). Синтетический GPU-тест сдвига жёсткого объекта на 2 пикселя при фазе 0,5 прошёл.

**Не проверено:** сборка APK в Android SDK, производительность на Adreno 730, фактическое качество на игровых сценах, нагрев и долгосрочная стабильность. Нужен прогон на телефоне с тестовыми сценами: панорама камеры, тонкие ограждения/провода, быстрое движение персонажа, частицы, прозрачность, HUD и смена сцены.

**Ограничения:** генератор — классический optical-flow, не нейросетевой RIFE/IFNet. Артефакты могут сохраняться при сильном motion blur, disocclusion, particle effects и непредсказуемой анимации. Edge-aware reconstruction повышает GPU-нагрузку. Для снижения нагрузки можно выбрать FAST/PERFORMANCE и уменьшить разрешение захвата.

**Backend:** OpenGL ES. Vulkan-порт не выполнен. Qualcomm GSR2 остаётся отдельным апскейлером, а не frame-generation backend.


**Последняя проверка M4.10:** структурная проверка, все 42 Python smoke/regression-теста и 16 Java smoke-тестов выполнены отдельными запусками и прошли. `flow.frag` скомпилирован и слинкован в headless Mesa OpenGL ES 3.2 (llvmpipe). Полная Android APK-сборка и замеры на Adreno 730 всё ещё не выполнены.

**Последняя проверка M4.11:** structural source guard, flow regression M4.2–M4.11, deterministic binary32 тест центрированного reference patch и host GLSL compile/link проверены отдельно. Общий `verify.sh` запускался с ограничением времени и не считается единым завершённым запуском. Android APK, Windows Build Parity на целевой копии и производительность/качество на Adreno 730 требуют отдельного подтверждения.


**Последняя проверка M4.12:** source guards и regression M4.12 прошли: 24 000 binary32 four-flank fit (12 000 FAST и 12 000 full), 96 000 боковых оценок; оценки и итоговые offsets побитово совпадают с прежней формулой. Все 44 Python smoke/regression tests и 16 Java smoke tests выполнены отдельными/групповыми запусками и прошли; `verify_source.py`, `bash -n` и `py_compile` тоже прошли. Единый `verify.sh` не завершился в доступном лимите времени, поэтому его нельзя считать одним полным успешным запуском. Повторная GLSL compiler проверка, Android Gradle/APK build, Qualcomm Adreno 730 и замеры производительности в этой итерации не выполнены.

**Последняя проверка M4.13:** FAST five-tap corner reuse проверен на 24 000 binary32 four-flank fit (12 000 FAST и 12 000 FULL), 96 000 боковых оценок и 24 000 итоговых subpixel offsets — полное совпадение с четырёхкомпонентным выражением. Все 45 Python smoke/regression tests и 16 Java smoke tests прошли в отдельных/групповых запусках; `verify_source.py`, `bash -n`, `py_compile` и GLSL compile/link через Mesa OpenGL ES 3.2 (llvmpipe, 25.0.7) прошли. Единый `verify.sh` не завершился в лимите времени и не заявляется как полный успешный запуск. Android Gradle/APK, Build Parity на Windows и производительность/качество на Qualcomm Adreno 730 не проверялись.

**Последняя проверка M4.14:** `verify_source.py` прошёл (29 Java, 4 Kotlin, 15 fragment shaders, 173 referenced string keys). Все 46 зарегистрированных Python smoke/regression-тестов и все 16 Java smoke-тестов прошли отдельными сериями. Flow-регрессии M4.2–M4.14 включают 32 000 FAST/FULL fit в новом M4.14 тесте, 128 000 raw-score сравнений, 128 000 итоговых flank scores и побитовое совпадение итоговых subpixel offsets. `bash -n`, `python3 -m py_compile` и компиляция/линковка `flow.frag` в headless Mesa OpenGL ES 3.2 (llvmpipe, 25.0.7-2) прошли. Единый `verify.sh` не запускался до завершения одним процессом: его наборы запускались отдельными/групповыми сериями. Android Gradle/APK build, Windows Build Parity и производительность/качество на Qualcomm Adreno 730 не проверялись.

**Последняя проверка M4.15:** `verify_source.py` прошёл (29 Java, 4 Kotlin, 15 fragment shaders, 173 referenced string keys). Все 47 зарегистрированных Python smoke/regression-тестов и все 16 Java smoke-тестов прошли отдельными или групповыми запусками. Новый M4.15 binary32 regression проверяет 12 000 FAST/FULL fit, 48 000 flank scores и 24 000 subpixel-offset компонентов; значения совпали побитово. `bash -n`, `python3 -m py_compile` и compile/link `flow.frag` + `triangle.vert` через headless Mesa OpenGL ES 3.2 (llvmpipe, Mesa 25.0.7-2) прошли. Единый `verify.sh` в этот раз не запускался до полного завершения одним процессом: его наборы запускались группами. Android Gradle/APK, Windows Build Parity, производительность, качество и регистровое давление на Qualcomm Adreno 730 не проверялись.

**Последняя проверка M4.16:** `verify_source.py` прошёл (29 Java, 4 Kotlin, 15 fragment shaders, 173 referenced string keys). Все 48 зарегистрированных Python smoke/regression-тестов и все 16 Java smoke-тестов прошли в отдельных/групповых запусках. Новый M4.16 binary32 regression проверил 64 000 оценок: 52 451 случая с насыщенным весом `0.72` обходят `smoothstep`, 11 149 случаев сохраняют интерполяцию, а 400 возвращают raw error при нулевом весе; результаты побитово совпадают с прежней формулой. M4.12 regression подтвердил 24 000 FAST/FULL fit, 96 000 боковых оценок и совпадающие subpixel offsets. `bash -n`, `python3 -m py_compile` и compile/link `flow.frag` с `triangle.vert` в headless Mesa OpenGL ES 3.2 (llvmpipe, Mesa 25.0.7-2) прошли. Тестовые группы запускались отдельно; единый `verify.sh` не заявляется как завершённый общий прогон. Android Gradle/APK, Windows Build Parity, регистровое давление и производительность/качество на Qualcomm Adreno 730 не проверялись.

**Последняя проверка M4.17:** `verify_source.py` прошёл (29 Java, 4 Kotlin, 15 fragment shaders, 173 referenced string keys). Все 49 Python smoke/regression-тестов и 16 Java smoke-тестов прошли в отдельных/групповых запусках. Новый M4.17 binary32 regression проверил 24 000 FAST/FULL кандидатов (12 000 каждого режима): все 24 000 raw scores и 24 000 итоговых blended scores побитово совпали. Регрессии M4.2–M4.16 также повторно прошли, включая lower-bound pruning. `bash -n`, `python3 -m py_compile` и compile/link `triangle.vert` + `flow.frag` в headless Mesa OpenGL ES 3.2 (llvmpipe, Mesa 25.0.7-2) прошли. Единый `verify.sh` не заявляется как завершённый общий запуск; тестовые наборы выполнялись отдельными/групповыми сериями. Android Gradle/APK, Windows Build Parity, FPS, качество и регистровое давление на Qualcomm Adreno 730 не проверялись.

**Последняя проверка M4.18:** `verify_source.py` прошёл (29 Java, 4 Kotlin, 15 fragment shaders, 173 referenced string keys). Все 50 зарегистрированных Python smoke/regression-тестов и 16 Java smoke-тестов прошли отдельными/групповыми запусками. M4.18 binary32 regression проверил 64 000 кандидатов (16 000 FAST, 48 000 FULL): каждое отсечение по завершённой после угловых выборок нижней границе было безопасным относительно прежней полной оценки; FAST не выполняет повторную проверку после edge tier. `bash -n`, `python3 -m py_compile` и compile/link `triangle.vert` + `flow.frag` в headless Mesa OpenGL ES 3.2 (llvmpipe, Mesa 25.0.7-2) прошли. Единый `verify.sh` не заявляется как завершённый общий запуск; тесты выполнялись группами и отдельно. Android Gradle/APK, Windows Build Parity, FPS, качество и стоимость дополнительного FULL-условия на Qualcomm Adreno 730 не проверялись.


**Последняя проверка M4.19:** ранний gate в `subpixelOffset` переносит проверку `min(left, right) < center` до вычисления кривизны. Побитовое сравнение старой и новой binary32-модели проверило 124 096 троек (120 000 случайных и 4 096 граничных); все offsets совпали, в 82 623 случаях модель пропустила вычисление кривизны. Flow-регрессии M4.2, M4.3, M4.5–M4.10 и M4.12–M4.19 прошли; M4.12 отдельно проверил 24 000 FAST/FULL fit и 96 000 flank scores с побитовым совпадением. Унаследованные M4.4 и M4.11, а также поздний `LiveModeUiGuardSmokeTest.py`, превысили лимит 100 секунд отдельного запуска; полный 51-тестовый Python suite как единый свежий PASS не заявляется. Все 16 Java smoke-тестов прошли; `verify_source.py`, Python byte-compilation, `bash -n` и compile/link `triangle.vert` + `flow.frag` через Mesa OpenGL ES 3.2 (llvmpipe, Mesa 25.0.7-2) прошли. Android Gradle/APK, Windows Build Parity, FPS, качество и ISA/регистровая стоимость на Adreno 730 не проверялись.


**M4.20–M4.22 (локальные инструменты профилирования):** offline parser/comparator, Windows ADB capture script и проверка сопоставимости наборов baseline/candidate добавлены. Parser и matched-set validator проверены синтетическими fixture-файлами; `verify_source.py` и source guard capture kit прошли. Эти тесты не являются измерениями POCO F4 GT. PowerShell/ADB, Android Gradle/APK, Windows Build Parity, реальная thermal equivalence, Adreno timing, image quality и долгосрочная стабильность не проверялись. M4.22 не меняет runtime или GLSL. Переход к evidence-led M4.23/M5 заблокирован до появления реальных парных логов baseline/candidate.


**M4.22.1:** усилен integrity gate baseline/candidate: строгая проверка label, orphan logs, совпадения duration и записанного/фактического числа profiler windows, целостности thermal snapshot; PowerShell capture теперь fail-closed при ошибке `dumpsys thermalservice`. Synthetic regression прошёл. Runtime/GLSL и asset content совпадают с базой M4.19; подтверждено локальной SHA-256 сверкой 29 Java, 4 Kotlin, 18 assets и 2 third-party файлов. Это не заменяет PowerShell/ADB/Android/APK/Adreno device validation.


**M4.23 source preflight:** зафиксирован M4.19 runtime tree (53 файла: 29 Java, 4 Kotlin, 18 assets, 2 third-party) SHA-256 manifest; новый freeze-check зарегистрирован в POSIX/Windows test runners. Все 55 зарегистрированных Python smoke/regression tests прошли при отдельных/групповых запусках; 16 Java smoke tests прошли. `verify_source.py`, checksum guard, `py_compile` и `bash -n` прошли. Единый `verify.sh` не достиг финального exit status в доступном окне последовательного запуска; полного агрегированного PASS не заявляю. Windows PowerShell, Android Gradle/APK, Build Parity и POCO F4 GT/Adreno 730 не проверялись. Это подтверждает source integrity, но не аппаратную готовность. Gate M5: получить baseline captures с POCO F4 GT, выбрать bottleneck по измерениям, затем проверить изменение matched candidate captures. Подробности — `M4.23-VALIDATION-REPORT.md`.

**M4.24 — диагностика сбоя захвата профайлера:** при менее чем трёх окнах live logcat capture теперь выполняет один read-only dump кольцевого буфера, пытается восстановить записи `Pipeline profile` и сохраняет `*-fallback-profile.log` плюс `*-diagnostic.txt`. Это адресует случай, когда live-файл не содержит строк, но записи ещё присутствуют в буфере. Добавлены source regression и регистрация в POSIX/Windows runners. Java/Kotlin/GLSL/assets/third-party/runtime не менялись; M4.19 runtime freeze остаётся обязательным. Source regression, structural verification, runtime-freeze, Python byte-compilation, shell syntax и ZIP overlay parity прошли; подробности — `M4.24-VALIDATION-REPORT.md`. Проверки PowerShell/ADB на Windows, Android Gradle/APK, Build Parity и физического устройства не выполнены. M4.24 улучшает сбор диагностических данных, но не заменяет baseline/candidate измерения и не объявляется M5 performance optimization.

**M4.25 — heartbeat профайлера:** добавлен периодический 5-секундный heartbeat на существующем GPU HandlerThread. При отсутствии pipeline samples он пишет отдельное состояние `surface/window/gpu/suspended/demo/size`; при наличии данных сохраняется прежняя строка `Pipeline profile`. Capture script различает heartbeat и реальные profile windows. Heartbeat-only лог остаётся недопустимым для performance parser. M4.19→M4.25 runtime delta guard подтвердил единственное runtime-изменение в `MotionEngine.java`; остальные 52 tracked runtime файла byte-identical. Новое состояние зафиксировано `M4.25-RUNTIME-SHA256.txt`. Источник/тесты и host проверки выполняются в M4.25; PowerShell/ADB на Windows, Android APK build и POCO F4 GT runtime validation не заявляются. FPS gain не заявляется.


**M4.26 — interpolation soft fallback:** non-context-loss warp errors are isolated inside `GlVideo`. The current genuine source frame continues through the selected spatial scaler/upscaler instead of immediately forcing the entire session into unscaled source-only mode. EGL context loss remains on the context-recovery path; the existing full-session source-only fallback remains the last safety net. Only `GlVideo.java` changed relative to M4.25; cumulative M4.19-to-M4.26 runtime changes are limited to `MotionEngine.java` and `GlVideo.java`, pinned by `M4.26-RUNTIME-SHA256.txt`. Per user instruction, no tests, Android build, PowerShell/ADB execution, or device measurements were run. This is a resilience change, not a performance claim.


**M4.27 — offscreen warp-target failure isolation:** настройка промежуточного framebuffer/viewport теперь выполняется внутри soft-failure boundary. Это закрывает ещё один путь, по которому сбой FBO setup мог выйти наружу и отключить spatial scaling всей сессии. Изменён только `GlVideo.java` относительно M4.26; cumulative M4.19→M4.27 runtime delta по-прежнему состоит из `MotionEngine.java` и `GlVideo.java`, закреплён SHA-256 manifest на 53 runtime/assets/third-party файлах. По просьбе пользователя тесты, сборка, ADB и устройство не проверялись. ZIP integrity и overlay parity — только проверки упаковки. На Adreno 730 поведение не подтверждено.

**M4.28 — GL-state recovery and scaler soft fallback:** после non-context-loss ошибки инвалидируются framebuffer, texture, program и uniform caches; built-in temporal-history failures освобождают повреждённые history textures и переключают текущий кадр на исходный source с bicubic output. FSR/SGSR2 render failures изолируются и переключаются на встроенный bicubic scaler; неисправный путь и неудачные target allocation не повторяются до смены размера capture. Изменены только `GlVideo.java` и `GlProgram.java` относительно M4.27; cumulative M4.19→M4.28 runtime delta состоит из `MotionEngine.java`, `GlVideo.java` и `GlProgram.java`, зафиксирован SHA-256 manifest на 53 runtime/assets/third-party файлах. Тесты, сборка, ADB и устройство не запускались. На Adreno 730 поведение не подтверждено.
