> **Исторический снимок от 2026-11-25.** Указанные ниже `minSdk=34`, наличие FSR/SGSR2 и результаты сборки относятся к состоянию проекта на дату этого отчёта и не описывают текущий исходный код. В M5.13 follow-up (2026-11-29) минимальный API понижен до 33; активный рендерер работает без пространственного/временного апскейлера. Текущие ограничения и проверенные изменения см. в `MOTIONFG-PATCH-REPORT-RU.md` и `PORTABILITY.md`.

# MotionFG 1.1.1 — итог проверки и остаток перед релизом

Дата проверки: 2026-11-25  
Исходный пакет: `MotionFG-1.0.0-rc9-Source(3).zip`  
Версия приложения по Gradle/APK metadata: `1.1.1` (`versionCode=28`, `minSdk=34`, `targetSdk=35`, `compileSdk=37`).

## Критерии и статус

| ID | Требование | Статус | Доказательство / остаток |
|---|---|---|---|
| REQ-01 | Сохранить рабочую архитектуру, исходники и регрессионные проверки | Выполнено на уровне исходников | `tools/verify_source.py`; 16 Java smoke tests и 61 Python smoke test из `verify.sh` прошли отдельными/ограниченными сериями. `python -m py_compile`, `bash -n`, XML, YAML и HTML проверки прошли. Единый `bash verify.sh` был прерван средой на длинной серии M4; единого итогового exit code нет. |
| REQ-02 | Снизить ghosting, двоение контуров и ошибки на окклюзиях/смене сцен | Частично | В текущем коде есть edge-aware flow, forward/backward reliability, scene-cut guards, выбор достоверного source sample и safe fallback. `ArtifactGuard`, `EdgeAwareFlow`, `M2.9` и M4.2–M4.19 численные/source regressions прошли. Нет актуального набора реальных игровых кадров, golden-frame/SSIM приёмки и визуального сравнения до/после на устройстве. |
| REQ-03 | Измеримо ускорить генератор и устранить GPU bottlenecks | Заблокировано для обоснованной настройки | В архиве четыре baseline `.log` пустые; два metadata-файла фиксируют `profiler_windows=0`. Каталога `candidate` нет. Без сопоставимых baseline/candidate профилей нельзя доказать ускорение, локализовать GPU bottleneck или безопасно менять параметры/пороги. |
| REQ-04 | Обеспечить устойчивую работу апскейлеров и fallback | Частично | FSR EASU/RCAS и адаптированный GLES 3.2 SGSR2 присутствуют; source guards для render-pass safety, GSR2, texture lifecycle и fallback прошли. Все 18 shader-файлов в существующем APK побайтно совпали с `app/assets/shaders`. Не выполнены свежая Android-сборка, компиляция шейдеров на целевом GLES-драйвере и проверка качества/скорости на физическом устройстве. |
| REQ-05 | Получить release APK из текущих исходников | Частично | Найден существующий `app/build/outputs/apk/release/app-release-unsigned.apk`: metadata `1.1.1` / code 28, AGP 9.5.2; размер 23,160,321 байт; SHA-256 `24c91a2cddc7aecc5e9fe8c5491cca55507d51d045ed6ef33e98f257888086a7`. Это уже имеющийся unsigned артефакт, а не новая сборка, выполненная в этой проверке. |
| REQ-06 | Подписать и опубликовать релиз | Заблокировано | В окружении нет Android SDK, `apksigner` и доступного Gradle 9.8.0 distribution. Wrapper download завершился `UnknownHostException: services.gradle.org`. В `local.properties` указан Windows SDK path `/c/Users/lsiwo/AppData/Local/Android/Sdk`, отсутствующий на Linux-хосте. APK не содержит APK Signing Block и остаётся unsigned. Подписывающий ключ/пароли для Gradle release signing не предоставлены; существующий локальный `.p12` не использовался и исключается из публичного архива. Git remote не настроен; push/tag/release не выполнялись. |

## Изменения в этом проходе

- Исправлены Git file modes: `gradlew`, `build.sh`, `verify.sh` переведены с `100644` на `100755`. До исправления Linux-инструкции `./gradlew` и `./build.sh` не могли работать после чистого clone из-за отсутствия executable bit.
- Нормализованы окончания строк в семи ранее изменённых документах; их текстовое содержимое сохранено.
- Не менялись GLSL-алгоритмы, пороги optical flow, FSR/SGSR2 и render scheduling. Причина: в архиве нет валидных profile logs или реальных кадров, на которых можно было бы доказать отсутствие регрессии и измерить улучшение.

## Проверки, выполненные в этой среде

- `python3 tools/verify_source.py` — PASS: 29 Java, 4 Kotlin, 15 fragment shaders, 174 string references.
- 16 Java smoke tests из `verify.sh` — PASS.
- 61 Python smoke tests из `verify.sh` — PASS при запуске отдельными/ограниченными группами.
- `python3 -m py_compile tools/*.py tests/*.py` — PASS.
- `bash -n build.sh verify.sh tools/verify_build_parity.sh` — PASS.
- EN/RU string resources XML, GitHub Actions/Pages/Dependabot YAML, `website/*.html` — PASS.
- `git diff --check` — PASS после нормализации CRLF в изменённых текстовых документах.
- Сравнение APK shader assets с исходниками — 18/18 совпадений.
- `bash ./gradlew --version` — BLOCKED: wrapper distribution отсутствует в cache, DNS не разрешает `services.gradle.org`.

## Оставшиеся обязательные действия

1. На Windows build host установить/проверить JDK 17+, Android SDK Platform 37 и Build Tools 36.0.0; исправить `local.properties` только локально, не добавляя его в Git.
2. Выполнить `.\gradlew.bat --stop`, затем `.\gradlew.bat --no-daemon :app:verifySource :app:test :app:lintRelease :app:assembleRelease` и `.\gradlew.bat :app:verifyBuildParity --no-configuration-cache`. Сохранить фактические логи и APK metadata.
3. Подписать релиз ключом владельца через `MOTION_FG_KEYSTORE`, `MOTION_FG_STORE_PASS`, `MOTION_FG_KEY_ALIAS`, `MOTION_FG_KEY_PASS` либо настроенные GitHub Actions secrets. Не использовать и не публиковать ключ из рабочей папки.
4. Установить именно свежесобранный APK на Android 14+ и проверить запуск, разрешения MediaProjection/Accessibility, смену FPS/профиля без перезапуска capture, уведомления/volume shade/жесты и экспорт видео.
5. Записать не менее трёх валидных 5-секундных profiler windows для каждого сценария `pan-camera`, `fast-motion`, `fine-geometry`, `particles-hud`; затем сравнить matched baseline/candidate с одинаковыми настройками и температурными условиями. Для артефактов сохранить paired кадры: HUD, мелкая геометрия, disocclusion, частицы/прозрачность и scene cuts.
6. Перед публикацией проверить fingerprint сертификата, выполнить обязательные CI jobs на Linux и Windows, затем создать tag только по процедуре `M7-RELEASE-PREFLIGHT.md`.

## Граница результата

На текущем этапе подготовлен исходный пакет и обнаруженный unsigned APK. Статусы «собрано заново», «подписано», «установлено на устройство», «производительность подтверждена» и «опубликовано» не достигнуты. Этот файл — точка продолжения; он не заменяет проверку целевой сборки и устройства.
