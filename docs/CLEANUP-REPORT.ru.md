# Отчёт об очистке исходного проекта Motion FG

Дата: 29 ноября 2026 года  
Базовая версия: Motion FG 1.1.1 / versionCode 28 / runtime M5.18

## Что было исправлено

- Удалены 15 дублирующих Java smoke-тестов из `app/java`. Они находились внутри production source-set и могли включаться в APK как обычные классы. Поддерживаемые тесты остаются в корневом `tests/`.
- Усилен `tools/verify_source.py`: теперь он отклоняет Java-тесты, случайно помещённые в production `app/java`.
- Усилен `PublicRepositoryHygieneSmokeTest.py` тем же правилом.
- Удалены локальные и генерируемые данные: `.gradle`, `.kotlin`, `build`, `app/build`, `out`, Python `__pycache__`, миграционные/временные резервные каталоги, локальный `local.properties`, отключённая копия properties и локальный PKCS#12 keystore.
- Удалены старые APK/DEX/class build outputs, дубликаты отчётов в корне, устаревшие drop-in patch overlays и дублирующие копии документации.
- Документация приведена к единой структуре: текущие архитектурные и portability документы находятся в `docs/`, сведения по функциям — в `docs/features/`, исторические milestone/release/report записи — в `docs/history/`.
- Исправлены ссылки на перенесённые документы.
- Удалён неиспользуемый Gradle property `org.gradle.tooling.parallel`.
- Legacy Linux и Windows build scripts теперь по умолчанию создают локальный signing key в игнорируемом `out/signing/`, а не в корне проекта. Пользовательский `MOTION_FG_KEYSTORE` продолжает поддерживаться.
- README и пакетный manifest переписаны под фактическую структуру и текущие ограничения.
- Исправлены Unix-права запуска `gradlew`, `build.sh`, `verify.sh` и shell-инструментов проверки.

## Что намеренно сохранено

- `gradle/wrapper/gradle-wrapper.jar` — требуется Gradle Wrapper.
- `legacy/java` — требуется альтернативному build-parity пути.
- `tests/` и `tools/` — актуальные регрессионные тесты и инструменты.
- `profile-captures/README.md` — описывает место для локальных захватов; сами захваты не упаковываются.
- `M4.28-RUNTIME-SHA256.txt` и `POST-M4.28-RUNTIME-SHA256.txt` — контролируют целостность runtime.
- `tests/fixtures/render-profile/*.log` — синтетические данные для теста сравнения профилей, не пользовательские диагностические логи.
- Исторические документы — сохранены для трассируемости, но сгруппированы, чтобы не загромождать корень.

## Структура после очистки

- `app/` — Android manifest, Java/Kotlin source, ресурсы и шейдеры.
- `legacy/` — исходники альтернативного build-parity пути.
- `tests/` — Java и Python тесты и синтетические fixtures.
- `tools/` — source/build verification, profiling и SDK helpers.
- `docs/` — актуальная документация и отчёт об очистке.
- `docs/features/` — актуальные функциональные заметки.
- `docs/history/` — исторические записи по milestones, releases и reports.
- `website/`, `.github/`, `fdroid/` — сайт, CI и метаданные публикации.

## Проверки

Успешно выполнены:

- `python3 tools/verify_source.py` — структурная проверка исходников, ресурсов и строк.
- `python3 tests/M4_28RuntimeFreezeSmokeTest.py` — контроль baseline и разрешённых изменений runtime.
- `python3 tests/PublicRepositoryHygieneSmokeTest.py` — публичная структура и отсутствие локальных секретов/артефактов.
- `bash -n build.sh verify.sh tools/verify_build_parity.sh` — синтаксис Bash.
- `python3 -m compileall -q tests tools` — синтаксис тестов и утилит Python (созданные `__pycache__` удалены перед упаковкой).
- Java smoke tests для scheduler, pacing, capture geometry, GPU/thermal budgeting и generation policy.
- Source guards для GL state caches, texture allocation lifecycle, render-pass safety, capture latency, HUD/overlay/lifecycle, EGL recovery, video export и build parity.
- Численные регрессии M4.14–M4.19; каждая группа завершилась успешно, в том числе битовые сравнения binary32 и субпиксельных результатов.
- Markdown-ссылки внутри документации проверены; все локальные относительные ссылки разрешаются.
- Итоговый ZIP проверен тестом целостности и контрольной суммой SHA-256.

Полный `verify.sh` был запущен, но единый прогон превысил 300-секундный лимит среды после успешных тестовых групп. Оставшиеся группы запускались отдельно и прошли. Это не следует трактовать как единый полный PASS всего агрегированного скрипта.

## Ограничения

- Android APK в этом окружении не собран: Android SDK не настроен. Поэтому здесь не подтверждены Gradle Android compile/package задачи.
- Не проводились установка и тесты на физическом Android-устройстве.
- Не выполнялись реальные измерения FPS, frame time, задержки, нагрева или потребления памяти на Adreno/Mali.
- Локальная генерация APK и release-подпись должны выполняться на машине разработчика с Android SDK/JDK и собственным signing identity.

Очистка не меняет архитектурные возможности платформы и не обещает эквивалент DLSS/Lossless Scaling. Её цель — сделать исходный пакет воспроизводимым, безопасным, компактным и структурно понятным, не удалив необходимые компоненты.
