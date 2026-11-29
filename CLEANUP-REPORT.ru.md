# Motion FG 1.1.1 — отчёт об очистке исходного пакета

Дата: 25 ноября 2026 г.

## Что приведено в порядок

- Удалены Gradle/Kotlin-кэши, временные каталоги сборки, промежуточные DEX/JAR, старые APK и результаты диагностики (`.gradle`, `.kotlin`, `build`, `app/build`, `out`, `__pycache__`).
- Удалены локальный `local.properties.disabled`, машинно-зависимая настройка Gradle daemon и файл `motionfg-local.p12`. Ключ подписи не должен распространяться внутри исходного архива.
- Документы актуальных возможностей отделены в `docs/features/`; старые milestone/RC записи и отчёты перенесены в `docs/history/`.
- Удалены устаревшие drop-in/patch-инструкции и сгенерированные инвентаризации, не являющиеся частью исходников или сборки.
- Сохранены `legacy/java`, тесты, инструменты, шейдеры, ресурсы, сайт и CI: `verifyBuildParity` зависит от legacy-кода, а неиспользуемые runtime-файлы нельзя удалять только по названию.
- Исправлены executable-биты `gradlew`, `build.sh`, `verify.sh` и `tools/verify_build_parity.sh`.
- Убрано неиспользуемое свойство `org.gradle.tooling.parallel`; параллельность, build cache и configuration cache Gradle оставлены включёнными.
- Legacy `build.sh` теперь хранит свой временный ключ только в игнорируемом `out/build/`, а не в корне проекта.
- Обновлён SHA-256 pin для `GlVideo.java`: M5.10 FG-only cleanup намеренно удалил из него старые пространственные scaler-пути. Теперь `M4.28` freeze guard фиксирует фактический текущий файл.

## Результаты локальных проверок

- `python3 tools/verify_source.py` — PASS: 28 Java, 4 Kotlin, 11 fragment shaders, 167 ссылок на string resources.
- `python3 -m py_compile tools/*.py tests/*.py` — PASS.
- `bash -n build.sh verify.sh tools/verify_build_parity.sh` — PASS.
- `python3 tests/M4_28RuntimeFreezeSmokeTest.py` — PASS после обновления pin.
- `python3 tests/M4_25RuntimeDeltaSmokeTest.py` — PASS; старые spatial-upscaler/vendor paths отсутствуют.
- `python3 tests/M5_10HudStructureGuardSmokeTest.py`, `NativeCaptureDefaultSourceSmokeTest.py`, `AngleBackendToggleSourceSmokeTest.py` и `PublicRepositoryHygieneSmokeTest.py` — PASS.
- Полный `bash ./verify.sh` прошёл ряд Java/Python/GL source tests, включая M4.28 runtime freeze, GL-state guards и render-pass safety. Единый запуск не завершился: среда остановила его по лимиту времени после M4.3. Поэтому общий агрегированный `verify.sh` здесь не объявляется PASS.

## Что не проверено

- Android Gradle `assembleRelease`, `lintRelease` и `verifyBuildParity` в этой среде не запускались: Android SDK (`ANDROID_HOME` / `ANDROID_SDK_ROOT`, `adb`, `sdkmanager`, `apksigner`) отсутствует, а Gradle 9.8.0 distribution не был в локальном wrapper cache. Попытка `./gradlew --version` завершилась `UnknownHostException: services.gradle.org`, поэтому сборочные задачи здесь недоступны.
- APK не собран и не подписан в этой сессии. В очищенный ZIP намеренно не включён старый APK или локальный ключ подписи.
- Нет новой проверки на физическом Android-устройстве, matched baseline/candidate профилей, golden-frame/SSIM приёмки и замеров FPS/latency/thermal.

Для release сборки на Windows/Linux см. [BUILDING.ru.md](BUILDING.ru.md). Историю предыдущих milestone не следует использовать как текущий статус; см. [RELEASE_STATUS.ru.md](RELEASE_STATUS.ru.md).
