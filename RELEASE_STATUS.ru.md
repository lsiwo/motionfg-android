# Статус Motion FG

## Версия 1.5.2 — опубликована 5 декабря 2026 года

Стабильный релиз **Motion FG 1.5.2** опубликован: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.5.2>

- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.5.2/MotionFG-Android-1.5.2.apk>
- SHA-256 APK: `5844dff90b3f73d15fbed7a1857f1722f908e60e53af64f6841a7d29aeea7631`.
- Размер APK: 23 344 967 байт.
- Версия приложения: `1.5.2`; `versionCode`: 52.
- Исходный код: <https://github.com/lsiwo/motionfg-android/commit/55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4>.
- GitHub Actions: <https://github.com/lsiwo/motionfg-android/actions/runs/47519994594> — Linux и Windows verification, Android tests, lint, build parity и signed release build завершились успешно.
- Минимальная ОС: Android 14 (API 34); графический API: OpenGL ES 3.0. Root и Magisk не требуются.
- Заметки о выпуске: <https://github.com/lsiwo/motionfg-android/blob/main/release-notes/v1.5.2.ru.md>.

### Что изменилось в 1.5.2
- Native использует пять уровней пирамиды, базовое смещение до 64 пикселей, радиусы поиска 8/4 и патч 5×5.
- EngineQualityPolicy стала единым источником настроек Native/Performance для preflight, warm-up и realtime dispatch.
- Performance сохраняет прежний ограниченный бюджет.
- Fallback на genuine source frame и GLES 3.0 сохранены.

Улучшения FPS, latency, thermal behaviour и энергопотребления не заявляются: release notes прямо указывают, что эти показатели не измерялись. Физическая проверка на POCO F4 GT и устройстве с другой GPU family остаётся обязательной для дальнейших claims.

---

## Архивный релиз 1.5.1 — опубликован 5 декабря 2026 года

Стабильный релиз **Motion FG 1.5.1** опубликован: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.5.1>

- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.5.1/MotionFG-Android-1.5.1.apk>
- SHA-256 APK: `fe43b07d285c42937b17826ed89798934c7b2a1370249e6fb750ebb4bf95e605`.
- Размер APK: 23 344 967 байт.
- Версия приложения: `1.5.1`; `versionCode`: 51.
- Исходный код тега: <https://github.com/lsiwo/motionfg-android/commit/46f696c00fee3d6692fc845760e2ca668d3d0a4b>.
- GitHub Actions: <https://github.com/lsiwo/motionfg-android/actions/runs/47516548072>.
- Linux и Windows source suite, Android tests, lint, build parity и signed release build завершились успешно.
- Проверка подписи APK и непрерывности сертификата с опубликованной v1.3.0 прошла.
- Минимальная ОС: Android 14 (API 34); графический API: OpenGL ES 3.0. Root и Magisk не требуются.
- Заметки о выпуске: [русские](release-notes/v1.5.1.ru.md) · [English](release-notes/v1.5.1.en.md).

### Что изменилось в 1.5.1

- Выбор FPS-счётчика в игровой панели снова сохраняется между сессиями и не откатывается более поздней синхронизацией настроек.
- Диагностика INPUT/OUTPUT в панели работает при отключённом плавающем счётчике: измеритель включается на время открытия панели.
- Принудительный VSync сохраняется после восстановления EGL-контекста.
- «Показать оригинал» больше не сбрасывается событиями видимости захваченного приложения и завершением изменения размера.
- Внешнее переключение счётчика обновляет открытую панель; заголовок целевого FPS скрывается вместе с сеткой в режиме фиксированного множителя.
- Откат переключателей сохраняет одинаковую защиту при любой ошибке; короткое нажатие на FPS-счётчик открывает панель и имеет доступную подпись.
- Windows-набор проверок доведён до паритета с Linux; исправлена работа сборки и проверок в каталоге с не-ASCII символами.
- Документация и сайт приведены к Android 14 (API 34) и двум режимам обработки Native/Performance.

Движок, шейдеры, разрешение захвата и качество поиска движения не изменялись. Улучшения FPS, задержки, нагрева и энергопотребления не заявляются. Автоматические проверки не заменяют физическое тестирование на POCO F4 GT (Snapdragon 8 Gen 1) и устройстве с GPU другой архитектуры.

---


## Архивный релиз 1.5.0 — опубликована 5 декабря 2026 года

Стабильный релиз **Motion FG 1.5.0** опубликован: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.5.0>

- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.5.0/MotionFG-Android-1.5.0.apk>
- SHA-256 APK: `6188b52285ec3397f3c3382daded54fe73d85417eec9b3e0cf4b5df4152bb893`.
- Размер APK: 23 344 967 байт.
- Версия приложения: `1.5.0`; `versionCode`: 50.
- Исходный код тега: <https://github.com/lsiwo/motionfg-android/commit/151123b327314b21d616d4a4420662f8ce0131b9>.
- GitHub Actions: <https://github.com/lsiwo/motionfg-android/actions/runs/47509820023>.
- Linux и Windows source suite, Android tests, lint, build parity и signed release build завершились успешно.
- Проверка подписи APK и непрерывности сертификата прошла.
- Минимальная ОС: Android 14 (API 34); графический API: OpenGL ES 3.0. Root и Magisk не требуются.

### Что изменилось в игровом интерфейсе 1.5.0

- Переработана игровая панель: отдельные входные FPS, выходные FPS и частота дисплея; явные состояния LIVE, ожидание первого кадра и сравнение с оригиналом.
- Выбор целевого FPS встроен прямо в панель, без отдельного диалогового окна, отбирающего фокус у игры.
- Основные параметры генерации и качества вынесены вперёд; лимит входного FPS, VSync, счётчик, HDR и дополнительные сведения находятся в Advanced.
- Добавлены закрытие по нажатию снаружи и остановка Motion FG с подтверждением. Остановка сервиса не завершает саму игру.
- Панель продолжает показывать диагностические FPS, даже если плавающий FPS-счётчик отключён.
- Исправлено сохранение выбора experimental engine при изменении настроек игрового overlay.
- Внешние изменения настроек синхронизируются с открытой панелью; локальные клики не пересоздают окно при совпадающем состоянии.
- Сохранена отдельная некликабельная EGL-поверхность вывода, поэтому игровые касания продолжают проходить сквозь неё.

Автоматические проверки подтверждают код и сборки, но не заменяют физическое тестирование касаний, поворота экрана, системных панелей и длительной нагрузки. После установки проверь overlay на POCO F4 GT (Snapdragon 8 Gen 1) и устройстве с GPU другой архитектуры.

---


## Архивный релиз 1.4.9 — опубликован 4 декабря 2026 года

Стабильный релиз **Motion FG 1.4.9** опубликован: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.4.9>

- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.4.9/MotionFG-Android-1.4.9.apk>
- SHA-256 APK: `e96fc4f204081d2f877006b79f8e432f8f955bb3de0fa600106b63d5438dde86`.
- Размер APK: 23 324 147 байт.
- Версия приложения: `1.4.9`; `versionCode`: 49.
- Исходный код релиза: <https://github.com/lsiwo/motionfg-android/commit/28b009f300a14047391c2db4ffd67487a67a9a63>.
- GitHub Actions: <https://github.com/lsiwo/motionfg-android/actions/runs/47414851176>.
- Linux и Windows source suite, Android tests, lint, build parity и signed release build завершились успешно.
- Проверка подписи и непрерывности сертификата с установленной стабильной версией 1.3.0 прошла.
- Минимальная ОС: Android 14 (API 34); графический API: OpenGL ES 3.0. Root и Magisk не требуются.

### Изменения 1.4.9
- Удалён дополнительный цикл повторного вызова `drawTick` с интервалом 1–2 мс, который запускался, пока GPU удерживал слот рендера.
- Общий неблокирующий GPU fence poll возобновляет планировщик, когда слот записи становится доступен.
- Сохранены ограниченный интервал проверки fence, GLES 3.0, режимы качества, Native/Performance budgets и fallback на 1.3.0.
- Добавлена регрессионная проверка против повторного короткого цикла планировщика.

CI подтверждает исходные проверки и сборку, но не измеряет FPS, input-to-photon latency, нагрев и энергопотребление на физическом устройстве. После установки проверьте плавность и качество изображения на POCO F4 GT (Snapdragon 8 Gen 1) и смартфоне с GPU другой архитектуры.

---


## Архивный релиз 1.4.7 — опубликован

Стабильный APK **Motion FG 1.4.7** опубликован 3 декабря 2026 года: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.4.7>

- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.4.7/MotionFG-Android-1.4.7.apk>
- SHA-256 APK: `c448d0f807c65e3c1440c1d90207fad3271ae1bdb883bc4a870538ac40a3552c`.
- Размер APK: 23 324 147 байт.
- Версия приложения: `1.4.7`; `versionCode`: 47.
- Исходный код релиза: <https://github.com/lsiwo/motionfg-android/commit/221bfe93bdf251e580646d4828a969277fba235a>
- Минимальная ОС: Android 14 (API 34); графический API: OpenGL ES 3.0.
- Root, Magisk и привилегированные службы не требуются.
- Рендерер 1.3.0 сохранён как fallback.
- Release APK успешно собран и подписан; сертификат совпал с опубликованной версией 1.3.0: `7937af1ab713990462b10bbcb311b0e17f1fda50f010435fadc7933640be08ec`.

## Изменения интерфейса в 1.4.7

### Основное приложение
- Перестроены экраны Game и Video: отдельные стабильные keyed элементы настоящего Compose LazyColumn вместо одной большой колонки внутри единственного lazy-элемента.
- Game screen показывает состояние сессии, цель выходного FPS, краткую информацию о захвате и основное действие запуска/остановки.
- Режим генерации и профиль Native/Performance стали самостоятельными секциями с пояснениями.
- Редкие настройки перенесены в раскрываемый Advanced: лимит входного FPS, счётчик, VSync, HDR/уровень белого, custom canvas и experimental engine.
- Сохранены AMOLED/Light и Android Monet динамические акценты. Изменение темы не перезапускает MediaProjection или renderer.

### Игровой overlay
- Quick panel сфокусирована на сравнении с оригиналом, адаптивной генерации, множителе/цели FPS, низкой задержке, профиле качества и live readout.
- Лимит входного FPS, VSync, счётчик FPS, HDR white и дополнительные сведения находятся в Advanced.
- Исправлена гонка отложенного восстановления scroll position после закрытия/повторного открытия панели.
- FG-пузырёк запоминает положение между сессиями.
- При изменении ориентации/конфигурации активные bubble, FPS meter и панель заново позиционируются в безопасных границах экрана.
- Во время Android notification shade, quick settings и других transient System UI плавающая touchable-кнопка уступает системному интерфейсу и возвращается после его закрытия.
- Обновление быстрых настроек перестраивает только дочерние элементы текущего окна. Корневое окно панели и EGL output не пересоздаются.
- Полноэкранный SurfaceView остаётся некликабельным, поэтому касания игры проходят сквозь него.

### Производительность и поведение настроек
- Не добавлены backdrop blur, постоянно работающие glass-анимации, новые GPU shader passes или изменения render pipeline.
- Передача управления Android System UI меняет compositor visibility и не должна перезапускать MediaProjection/EGL.
- FPS counter можно менять в активной сессии.
- HDR и изменение размера/canvas требуют пересоздания ресурсов и поэтому честно помечены как применяемые при следующем запуске сессии; UI не обещает мгновенное переключение, которого сервис не выполняет.

## Проверка 1.4.7

- GitHub Actions завершился успешно: Linux и Windows source suite, Android unit tests, lint, build parity и release build.
- Добавлены source-регрессии для keyed lazy sections, основных/расширенных настроек, темы, pass-through окна, сохранения положения bubble, конфигурационного reflow, безопасного callback панели и передачи касаний Android System UI.
- Release signing проверена сравнением сертификата с 1.3.0; SHA-256 сертификата совпадает.
- Workflow: <https://github.com/lsiwo/motionfg-android/actions/runs/47062474741>
- Изменения интерфейса: <https://github.com/lsiwo/motionfg-android/pull/31>

Автоматические проверки не заменяют физическое тестирование. После установки 1.4.7 отдельно нужно проверить на POCO F4 GT и устройстве с другим GPU: касания игры, поворот/изменение конфигурации, масштаб шрифта, notification shade/quick settings/панель громкости, восстановление bubble, отсутствие чёрного изображения и перезапуска захвата, а также frame pacing при открытии и закрытии панели.

## Предыдущая стабильная версия: 1.4.5

- Релиз: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.4.5>
- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.4.5/MotionFG-Android-1.4.5.apk>
- SHA-256 APK: `35655bde9f7a7eb1f90b10e30d0883cf2ab96fd91243b124cba1d2129ea1a6c5`.

## Архитектурные ограничения

Motion FG получает изображение через MediaProjection и оценивает движение классическим optical flow. У него нет игровых motion vectors или depth buffer, поэтому это не NVIDIA DLSS и не эквивалент нативного движка генерации кадров игры. Доступность GLES-функций, память, разрешение, HDR-формат, частота дисплея и тепловой запас проверяются во время работы; одинаковая производительность на каждом Android-устройстве не гарантируется.
