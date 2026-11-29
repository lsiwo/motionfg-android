# MotionFG 1.1.1 — выполнение технического чек-листа

Дата: 25 ноября 2026 г.  
Версия исходников: `1.1.1` (`versionCode=28`, `minSdk=34`, `targetSdk=35`, `compileSdk=37`).  
База проверки: `MotionFG-1.1.1-source-finalization.zip` + drop-in `BuildFix-02` + `RepoHygiene-Fix-03`.  
Это распакованный source bundle, а не Git clone: каталог `.git`, HEAD и remote в доступной копии отсутствуют.

## Итог

Архитектура проекта и host-регрессии проверены. Подтверждённые ошибки упаковки/проверок из логов владельца исправлены предыдущими drop-in патчами. Новых изменений runtime/GLSL в этом проходе не внесено: в проекте нет реальных matched baseline/candidate профилей и игровых кадров, поэтому тюнинг flow-порогов, FSR/SGSR2 или частоты обработки «на глаз» не имеет доказательной основы.

Полная готовность релиза не подтверждается одним только `BUILD SUCCESSFUL`: отдельно нужны итоговые `verifySource`, `lintRelease`, `assembleRelease`, проверка подписи и L5-проверка на телефоне.

## 1. Фактическая структура и стек

- Gradle Kotlin DSL: `settings.gradle.kts`, `build.gradle.kts`, `app/build.gradle.kts`.
- Android Gradle Plugin `9.5.2`; Compose compiler plugin `2.4.10`.
- Код приложения: `app/java` (рендерер, захват, EGL/GLES, overlay, MediaCodec pipeline), `app/kotlin` (три Compose Activity и общие composables), `app/res`, `app/assets/shaders`.
- `legacy/java` — предыдущие экраны, сохраняемые для build-parity проверки; это не главный runtime UI.
- Источники расположены не в стандартном `app/src/main/...`: это явно задано в `sourceSets` модуля `app`.
- Gradle-зависимости: Compose BOM/Foundation/UI/Material3, `activity-compose`, `lifecycle-viewmodel`. FFmpeg, OpenCV, TensorFlow Lite и RenderScript в зависимостях проекта не обнаружены.
- Видео использует Android `MediaExtractor`/`MediaCodec`; обработка кадров игры идёт через MediaProjection, Surface/SurfaceTexture и GLES. `Bitmap` не является основным путём real-time рендеринга.

## 2. Ошибки и результаты проверок

### Исправлено предыдущими drop-in патчами

1. `RenderProfileComparisonToolSmokeTest` падал, потому что синтетические `baseline.log` и `candidate.log` отсутствовали, а общий `.gitignore` игнорировал `*.log`. `BuildFix-02` вернул тестовые fixtures и точечное исключение в `.gitignore`.
2. Legacy `DemoActivity` вызывал `MotionEngine` без обязательного аргумента `PerformanceHintManager`. `BuildFix-02` синхронизировал конструкторный вызов.
3. `PublicRepositoryHygieneSmokeTest` требовал `profile-captures/README.md`, объясняющий приватность локальных device captures. `RepoHygiene-Fix-03` добавил этот файл, оставив сырые логи и метаданные исключёнными из публичного репозитория.

### Выполнено в этой проверочной среде

- `python3 tools/verify_source.py` — PASS: 29 Java, 4 Kotlin, 15 fragment shaders, 174 ссылок на string resources.
- Java smoke suite из `verify.sh` — PASS при выполнении скрипта.
- Python/GL source regression группы — PASS: profiler/capture guards, GL framebuffer/texture/program/uniform state, texture allocation lifecycle, render-pass safety, GSR2, overlay/lifecycle, EGL recovery, Compose migration, video export timeline и build-parity source guards.
- Численные flow regressions M4.5–M4.13 и M4.15–M4.19 — PASS в отдельных запусках. M4.4 и M4.14 в этом Linux-контейнере не завершились в лимите; в переданном владельцем Windows-логе обе проверки завершились PASS.
- `PublicRepositoryHygieneSmokeTest.py` — PASS после `RepoHygiene-Fix-03`.
- `python3 -m py_compile tools/*.py tests/*.py` — PASS.
- `bash -n verify.sh build.sh tools/verify_build_parity.sh` — PASS.
- Полный `./verify.sh` в текущем Linux-контейнере превысил лимит 300 секунд после `GlTextureStateSourceSmokeTest`; единого exit code 0 нет, поэтому агрегированный запуск отмечен как TIMEOUT, а не PASS.

### Windows evidence из логов владельца

- `:app:verifyBuildParity` завершился `BUILD SUCCESSFUL`. Лог сообщает `applicationId=dev.lsiwo.motionfg`, version `1.1.1 (28)`, `minSdk=34`, `targetSdk=35`; общие renderer/capture DEX descriptors, Android assets и manifest metadata сопоставлены.
- Другой переданный Windows-лог показал полный проход большинства source regressions, но `:app:verifySource` завершился ошибкой на `PublicRepositoryHygieneSmokeTest` из-за отсутствующего README. Этот конкретный файл добавлен в `RepoHygiene-Fix-03`, и тест теперь проходит в проверочной копии.
- Сообщение владельца «BUILD SUCCESSFUL» после Fix-03 принято как положительный сигнал, но без полного свежего лога нельзя определить, какие именно задачи были в успешном запуске. Оно не подменяет проверку release APK и подписи.

### Недоступно здесь

В этой среде отсутствуют Android SDK, `adb`, `apksigner`, системный Gradle и кэш Gradle wrapper distribution; `ANDROID_HOME`/`ANDROID_SDK_ROOT` не заданы. Поэтому здесь не запускались Android Gradle/Kotlin компиляция, `lintRelease`, `assembleRelease`, установка APK или физическое устройство. Наличие старого APK в предыдущем исходном пакете не доказывает свежую сборку.

## 3. Генератор кадров — что уже реализовано

- `MotionEngine` владеет отдельным `HandlerThread("MotionFG GPU")`; EGL/GL context и `GlVideo` сериализованы на одном GPU-потоке.
- `FramePacer` поддерживает фиксированный/adaptive cadence; используется трёхслотовая схема (`SLOT_COUNT=3`), а presentation синхронизируется с `Choreographer`.
- GPU completion отслеживается non-blocking fence polling; таймер/планировщик не должен ждать GPU busy-loop.
- Есть `PerformanceHintManager` как advisory API, GPU completion latency budget controller, thermal-status controller и profiler.
- Профайлер разделяет CPU submit/swap и факт завершения GPU fence; это не per-shader GPU timer.
- При GPU texture allocation failure `configureSource()` пробует последовательно меньшие размеры capture: 100%, 85%, 75%, 67%, 58%, 50% (для пользовательского canvas — относительно заданного размера).

Не следует переносить GL draw calls в произвольный `ExecutorService`: один EGL context имеет явного владельца. Параллелить можно только независимую CPU-работу после измерения bottleneck и без передачи GL-объектов между потоками. Пакетная обработка нескольких кадров не является автоматически полезной для live frame generation: она может увеличить end-to-end latency и устаревание кадров.

## 4. Апскейлинг — фактические backend

- AMD FSR 1 port: `fsr_easu.frag` + `fsr_rcas.frag`; spatial upscale/sharpen, не frame generation. Текущая интеграция ограничивает его SDR и применяет fallback при неподдерживаемом пути/ошибке target allocation.
- SGSR2: адаптированный GLES 3.2 двухпроходный путь (`gsr2_convert.frag`, `gsr2_upscale.frag`, vertex shader); ограничен условиями поддержки драйвера и SDR source frame.
- Встроенный bicubic scaler остаётся last-resort fallback при сбое FSR/SGSR2.
- RenderScript и TFLite в проекте не используются; миграция с них или FP16/INT8 quantization к текущему renderer не относится.

## 5. Артефакты и память

- Ключевые участки: `flow.frag`, `reliability.frag`, `scene.frag`, `interpolate.frag`.
- В коде есть edge-aware flow, forward/backward reliability, scene-cut guards, отказ от слабого смешивания на окклюзиях и soft fallback при сбоях reconstruction/upscaler.
- Есть учёт GL texture allocation/lifecycle и кэши состояния framebuffer/texture/program/uniform; host tests проверяют их транзакционность и инвалидирование.
- Рекомендации про `Bitmap` leaks, `LruCache` или Room не соответствуют текущему горячему пути GLES. Увеличение Java heap не лечит нехватку GPU texture memory; для GPU OOM важны фактический размер буферов, texture limits и fallback/retry.

Синтетические guards подтверждают свойства кода, но не отсутствие ghosting в конкретной игре. MediaProjection не предоставляет engine motion vectors/depth; HUD, частицы, прозрачность, motion blur, disocclusion и scene cuts остаются фундаментально сложными сценариями. Golden-frame/SSIM acceptance set отсутствует.

## 6. Следующий обязательный профильный прогон на телефоне

Собирать baseline и candidate тем же устройством, игрой, разрешением, FPS, HDR-режимом и настройками питания. Сравнивать только сопоставимые сценарии и отдельно просматривать thermal/battery snapshots.

Из корня проекта в PowerShell для каждого сценария выполнить сначала на baseline APK, затем на candidate APK:

```powershell
$scenarios = @('pan-camera', 'fast-motion', 'fine-geometry', 'particles-hud')
foreach ($scenario in $scenarios) {
    .\tools\Capture-MotionFGProfile.ps1 -Label baseline -Scenario $scenario -DurationSeconds 180
}
```

Для candidate заменить `-Label baseline` на `-Label candidate`. Capture tool требует не менее трёх реальных окон `Pipeline profile (5s, ...)`; heartbeat без данных не считается performance sample. Сырые файлы могут содержать build fingerprint, battery и thermal metadata — не публиковать их в GitHub.

После сбора:

```powershell
python .\tools\validate_render_profile_set.py `
    --baseline-dir .\profile-captures\baseline `
    --candidate-dir .\profile-captures\candidate
```

Затем для каждой парной пары логов:

```powershell
python .\tools\analyze_render_profile.py `
    --baseline .\profile-captures\baseline\<baseline-log>.log `
    --candidate .\profile-captures\candidate\<candidate-log>.log
```

Только после определения измеренного bottleneck имеет смысл менять density, flow thresholds, capture size или scaler settings. Изменение принимается после matched capture и проверки качества кадров, а не только по среднему FPS.

## 7. Release APK на Windows

Из корня `C:\MotionFG-1.1.1-source`:

```powershell
.\gradlew.bat --no-daemon `
    :app:verifySource `
    :app:test `
    :app:lintRelease `
    :app:assembleRelease
```

Файлы находятся в `app\build\outputs\apk\release\`. При настроенной release signing конфигурации ожидается `app-release.apk`; без полного набора `MOTION_FG_KEYSTORE`, `MOTION_FG_STORE_PASS`, `MOTION_FG_KEY_ALIAS`, `MOTION_FG_KEY_PASS` Gradle выдаёт unsigned APK, обычно `app-release-unsigned.apk`.

Найти артефакт:

```powershell
Get-ChildItem .\app\build\outputs\apk\release -Filter *.apk |
    Select-Object FullName, Length, LastWriteTime
```

Проверить подпись (SDK Build Tools 36.0.0):

```powershell
$Apk = (Get-ChildItem .\app\build\outputs\apk\release -Filter *.apk |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
$ApkSigner = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\apksigner.bat"
& $ApkSigner verify --verbose --print-certs $Apk
```

Не используй APK из `out\MotionFG-legacy.apk` как основной Gradle release: это legacy parity artifact. `verifyBuildParity` сравнивает debug/legacy paths и не заменяет `assembleRelease` с подписью.

## 8. Установка и L5 приёмка

После проверки сертификата установи APK через `adb install -r <путь-к-apk>` только если он подписан совместимым ключом с уже установленной версией; при смене сертификата Android может отказать в обновлении. Не удаляй существующее приложение без резервного плана, если нужно сохранить локальные данные.

На Android 14+ проверить: MediaProjection consent; accessibility overlay; смену профиля и target FPS в активной игре без перезапуска capture; notification shade/Quick Settings; hardware volume panel; навигационные жесты/IME; lock/unlock; rotation; возврат в игру; source-only fallback; export timing/audio; HUD, тонкие линии, частицы, прозрачность, быстрые панорамы, disocclusion и scene cuts. Подробная процедура: `docs/DEVICE-VALIDATION-RU.md`.

## Статус после этого прохода

- Структура/стек: проверено.
- Подтверждённые ошибки BuildFix-02 и RepoHygiene-Fix-03: исправления присутствуют; связанные точечные тесты проходят.
- Host source regressions: большая часть пройдена; единый `verify.sh` завершился TIMEOUT, а не PASS.
- Windows `verifyBuildParity`: PASS по присланному логу.
- Полный свежий Windows `verifySource + test + lintRelease + assembleRelease`: требует итогового лога после Fix-03.
- Signed release APK: требует подтверждённого файла и `apksigner verify`.
- Performance / visual artifacts / Android System UI / thermal: требуют реального устройства и matched captures.
- GitHub publish: не выполнялась из этой рабочей копии; Git-история и remote отсутствуют.


## 9. Решение по Vulkan и следующий измеримый шаг (M5.2)

Владелец разрешил native Vulkan migration при условии доказанного выигрыша производительности/качества. По архитектуре текущий pipeline проходит через MediaProjection → SurfaceTexture/GL_TEXTURE_EXTERNAL_OES → EGL/GLES и EGL Surface. Vulkan снижает CPU driver overhead только при подходящем профиле нагрузки; тот же набор алгоритмов/шейдеров сам по себе не повышает качество изображения. Прямой перенос требует новой capture/output interop границы, SPIR-V pipeline и полноценного Vulkan fallback.

Выполнено: добавлены `M5.2-VULKAN-DECISION-GATE-RU.md`, reversible API-35+ ANGLE settings helper, renderer identity в profile metadata, matched-set backend consistency checks и их source/synthetic tests. Runtime M4.28/M5.1 pins не изменены.

Не выполнено/блокирует runtime оптимизацию: в `profile-captures/` отсутствуют реальные matched baseline/candidate profiles и контрольные игровые кадры. Полный native Vulkan перенос и изменения flow/FSR/SGSR2 не выполнялись. Сначала нужен baseline device-default, затем ANGLE на том же телефоне/игре/сценах, renderer identity check, сравнение CPU `motion`/`render` и `gpuComplete`, затем визуальный контроль артефактов. `gpuComplete` не является изолированным GPU shader time.
