# Статус Motion FG

## Версия 1.4.5 — опубликована

Стабильный APK **Motion FG 1.4.5** опубликован 2 декабря 2026 года: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.4.5>

- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.4.5/MotionFG-Android-1.4.5.apk>
- SHA-256 APK: `35655bde9f7a7eb1f90b10e30d0883cf2ab96fd91243b124cba1d2129ea1a6c5`.
- Размер APK: 23 323 187 байт.
- Версия приложения: `1.4.5`; `versionCode`: 45.
- Исходный код релиза: <https://github.com/lsiwo/motionfg-android/commit/a53bc7e35464991006ba98dd18668d109d3372d0>
- Минимальная ОС: Android 14 (API 34); графический API: OpenGL ES 3.0.
- Root, Magisk и привилегированные службы не требуются.
- Рендерер 1.3.0 сохранён как fallback.
- Release APK успешно собран и подписан; сертификат совпал с опубликованной версией 1.3.0: `7937af1ab713990462b10bbcb311b0e17f1fda50f010435fadc7933640be08ec`.

## Изменения движка в 1.4.5

- Edge-aware интерполяция четырёх соседних векторов движения учитывает confidence и подавляет смешивание несовместимых foreground/background-векторов на границах объектов.
- Перед fusion сравнивается расхождение двух motion-compensated сэмплов в линейном рабочем цветовом пространстве: linear sRGB для SDR и linearized PQ/Rec.2020 для HDR. Конфликтующий, менее надёжный временной вклад ослабляется — это направлено на уменьшение ghosting и двойных контуров при окклюзиях.
- Optical-flow patch search использует точное раннее прекращение SAD-кандидатов, которые уже не могут войти в top-2. Контрольная регрессия подтвердила неизменность лучшего вектора и confidence при сокращении выборок в тестовом случае с 4050 до 3140.
- Не добавлены полноразмерные render-target, CPU readback или синхронные ожидания GPU. Сохраняются адаптивный планировщик по дедлайнам и fallback на исходный кадр при недостатке времени.

## Проверка 1.4.5

- GitHub Actions завершился успешно: Linux и Windows source suite, Android unit tests, lint, build parity и release build.
- Новые численные smoke-тесты прошли: exact SAD pruning, edge-aware flow interpolation и линейная фотометрическая проверка конфликтующих реконструированных сэмплов.
- Release signing проверена сравнением сертификата с 1.3.0; SHA-256 сертификата совпадает.
- Workflow: <https://github.com/lsiwo/motionfg-android/actions/runs/46962608870>

CI и численные smoke-тесты не заменяют длительную проверку на физических телефонах. После установки 1.4.5 отдельно нужно сравнить с 1.3.0 качество в движении, артефакты на окклюзиях/HUD, фактический FPS, capture-to-present latency и нагрев на разных GPU. Для новой 1.4.5 здесь не заявляется неподтверждённый универсальный коэффициент прироста FPS.

## Предыдущая стабильная версия: 1.4.0

- Релиз: <https://github.com/lsiwo/motionfg-android/releases/tag/v1.4.0>
- APK: <https://github.com/lsiwo/motionfg-android/releases/download/v1.4.0/MotionFG-Android-1.4.0.apk>
- SHA-256 APK: `d87eafd8e6d607078d3786d4df05e34d4148085bfd761caa6de422874408f063`.

## Архитектурные ограничения

Motion FG получает изображение через MediaProjection и оценивает движение классическим optical flow. У него нет игровых motion vectors или depth buffer, поэтому это не NVIDIA DLSS и не эквивалент нативного движка генерации кадров игры. Доступность GLES-функций, память, разрешение, HDR-формат, частота дисплея и тепловой запас проверяются во время работы; одинаковая производительность на каждом Android-устройстве не гарантируется.
