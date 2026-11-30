# Motion FG для Android

<p align="center"><img src="docs/branding/motionfg-logo.svg" alt="Логотип Motion FG" width="112" /></p>

[![Android 13+](https://img.shields.io/badge/Android-13%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/13) [![OpenGL ES 3.0](https://img.shields.io/badge/Graphics-OpenGL%20ES%203.0-6C8EBF)](https://www.khronos.org/opengles/) [![License](https://img.shields.io/github/license/lsiwo/motionfg-android)](LICENSE)

[English](README.md) · [Сайт проекта](https://lsiwo.github.io/motionfg-android/) · [История изменений](RELEASE_NOTES.ru.md) · [Архитектура](docs/ARCHITECTURE.md) · [Сборка](BUILDING.ru.md)

Motion FG — Android-проект генерации промежуточных кадров для захвата игр и экспорта видео. Приложение получает уже собранное изображение через Android `MediaProjection`, оценивает движение с помощью optical flow на OpenGL ES и формирует промежуточные фазы. Это не интеграция с игровым движком: приложение не получает настоящие игровые motion vectors или depth buffer.

## Скриншоты

В интерфейсе четыре основных раздела. Ниже размещены контрольные скриншоты интерфейса версии 1.2.

| Главный экран Game | Генерация кадров |
|---|---|
| ![Главный экран Game](docs/screenshots/game-dashboard.webp) | ![Генерация кадров](docs/screenshots/frame-generation.webp) |

| Video laboratory | Настройки экспорта MP4 |
|---|---|
| ![Video laboratory](docs/screenshots/video-laboratory.webp) | ![Настройки MP4](docs/screenshots/mp4-export-settings.webp) |



## Два режима обработки

- **Native** — сохраняет полное разрешение захвата, когда это позволяет бюджет устройства, и использует более плотный анализ движения.
- **Performance** — снижает стоимость захвата и анализа движения для менее производительных устройств.

Аппаратный бюджет может дополнительно облегчить любой режим при ограничениях памяти, времени завершения GPU-команд или перегреве. Если минимальные буферы движения выделить невозможно, приложение продолжает показывать исходные кадры и сообщает о деградации. Это безопасный fallback, но не генерация кадров.

Адаптивная цель вывода выбирается в диапазоне 15–240 FPS. Фактическое число уникальных сгенерированных кадров и видимая плавность зависят от частоты исходной игры, GPU, температуры, частоты дисплея и Android-композитора.

## Требования и ограничения

- Минимальная версия: **Android 13 (API 33)**.
- Графический конвейер генерации: **OpenGL ES 3.0**. Без GLES 3.0 интерполяция не работает.
- Каждая сессия захвата требует системного разрешения `MediaProjection`. На Android 14+ по умолчанию открывается системный выбор одного приложения или всего дисплея; при необходимости можно принудительно включить весь экран. Android 13 использует полноэкранный захват.
- MediaProjection передаёт готовое сведённое изображение. Быстрые повороты камеры, motion blur, частицы, прозрачность, появление объектов и смена сцены всё ещё могут вызывать артефакты.
- Motion FG использует классический optical flow, а не обученную модель генерации кадров NVIDIA DLSS или Lossless Scaling. Эквивалентное качество или задержка не заявляются.

## Контрольное устройство

**POCO F4 GT** — основной смартфон проекта для физических испытаний и профилирования производительности непосредственно на телефоне. Автотесты и CI на компьютерах учитываются отдельно и не выдаются за испытания на смартфоне.

## Диагностика и логи приложения

Приложение записывает сообщения о жизненном цикле, захвате экрана, рендерере, бюджете GPU, температурном ограничении и планировании кадров в Android Logcat с тегом `MotionFG`. Во время активной сессии рендерер также периодически выводит сводку профайлера. Эти сообщения помогают отличить проблемы захвата, ожидание GPU, обратное давление `eglSwapBuffers()` и тепловое ограничение. Пиксели захваченного экрана в лог не записываются.

Чтобы собрать лог во время воспроизведения проблемы:

```bash
adb devices
./tools/capture-motionfg-logs.sh
```

В Windows PowerShell:

```powershell
.\\tools\\capture-motionfg-logs.ps1
```

Логи сохраняются локально в `logs/` и намеренно исключены из Git. При сообщении об ошибке приложи созданный файл `.log`. Подробности: [руководство по диагностике](docs/LOGGING.md).

## Сборка

Требуются JDK 17+, Android SDK Platform 37 и Build Tools 36.0.0. Gradle Wrapper загрузит закреплённую версию Gradle и зависимости, если они ещё не закэшированы.

**Windows PowerShell**

```powershell
.\gradlew.bat --no-daemon clean :app:assembleDebug
```

**Linux / macOS**

```bash
./gradlew --no-daemon clean :app:assembleDebug
```

Готовый debug APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

Проверки исходников и численных регрессий запускаются командой:

```bash
./verify.sh
```

В Windows используй `tools/verify.ps1` или `.\gradlew.bat :app:verifySource`. Проверка совместимости Gradle и старой Java-сборки доступна через `:app:verifyBuildParity`; ей нужны Android SDK и legacy toolchain. Подробности: [BUILD_MIGRATION.md](BUILD_MIGRATION.md) и [BUILD_TROUBLESHOOTING.md](BUILD_TROUBLESHOOTING.md).

Пошаговая настройка Android SDK и Windows-сборки: [BUILDING.ru.md](BUILDING.ru.md).

## Структура проекта

- `app/java`, `app/kotlin` — production-код рендерера, захвата, интерфейса и видеоэкспорта.
- `app/assets/shaders` — шейдеры GLES 3.0.
- `app/res` — Android-ресурсы и манифест.
- `tests` — Java/Python smoke- и regression-тесты; они не включаются в production APK.
- `tools` — проверка исходников, профилирование, SDK и legacy-сборка.
- `legacy/java` — старый Java-интерфейс только для проверки build parity.
- `docs/features` — заметки по функциям; `docs/history` — архив этапов и отчётов.
- `website`, `.github`, `fdroid` — сайт, CI и метаданные пакета.

Исходный архив не содержит готовых APK, Gradle/Kotlin-кэшей, промежуточных файлов, локальных путей к SDK, сырых профилей устройства или ключей подписи. Ключ для локальной legacy-сборки создаётся в игнорируемой папке `out/signing/`. Для release-подписи используй собственную identity через переменные `MOTION_FG_*`; не добавляй ключи в репозиторий.

Решения по очистке структуры и комплектации архива описаны в [отчёте об очистке проекта](docs/CLEANUP-REPORT.ru.md).

## Статус проверок

Последнее резюме source-side проверок и известные ограничения: [отчёт M5.18](docs/history/reports/M5.18-VALIDATION-REPORT-RU.md) и [текущий статус](RELEASE_STATUS.ru.md). Source-тесты не заменяют Android-сборку, тестирование на реальном телефоне, сравнение изображения на Adreno/Mali или измерения FPS/задержки/нагрева.
