# MotionFG RC9 — накопительный DROP-IN до M5.1

## Как применить

1. Сделать резервную копию текущего проекта.
2. Распаковать содержимое этого ZIP непосредственно в корень `MotionFG-1.0.0-rc9-Source/`.
3. Разрешить замену существующих файлов.
4. Выполнить команды проверки из раздела ниже.

Архив уже содержит согласованные версии общих тестовых файлов. Не нужно поверх него повторно накладывать старые M0.1/M3.1/M4.29/M5.1 ZIP в другом порядке.

## Содержимое

- M0: `BUGS.md`, `ASSUMPTIONS.md`, `M0-PLAN.md`.
- M2: сборщик lifecycle-диагностики `tools/Collect-M2-LifecycleDiagnostics.ps1` и инструкция.
- M3.1: `GlVideo.java` ограничивает SGSR2 исходными SDR-кадрами; синтезируемые фазы остаются на существующем temporal path. Обновлены связанные source guards.
- M4.29: необязательная Android PerformanceHintManager session на GPU HandlerThread. При отсутствии поддержки/ошибке она отключается, а существующие frame-pacer/GPU/thermal механизмы остаются основным fallback.
- M5.1: ограничен размер аудиопакета для direct ByteBuffer, обработан OutOfMemoryError, добавлены EN/RU строки и regression guard.

## Проверки, выполненные на объединённой копии

Успешно выполнены на объединённой копии:

```bash
python3 tests/RenderPassSafetySourceSmokeTest.py
python3 tests/Gsr2IntegrationSmokeTest.py
python3 tests/PerformanceHintSessionSourceSmokeTest.py
python3 tests/VideoExportLifecycleSourceSmokeTest.py
python3 tests/VideoExportTimelineSourceSmokeTest.py
python3 tests/M2_9_SceneMotionGuardsSmokeTest.py
python3 tests/ArtifactGuardSmokeTest.py
python3 tools/verify_source.py
bash -n verify.sh
```

Также проверены исторический M4.25–M4.28 delta guard, M4.28 freeze + точечный post-M4.28 SHA-256 overlay, XML EN/RU и синтаксис Python smoke tests.

Полный последовательный `bash verify.sh` не получил общий exit code 0 в лимите 180 секунд: длительные binary32 flow-equivalence smoke tests превышают общий лимит при последовательном запуске. Их группы M4.5–M4.19 прогнаны отдельно и завершились PASS; остальные проверки из хвоста `verify.sh` также прогнаны отдельно и завершились PASS. Поэтому это не помечается как успешный единый запуск `verify.sh`.

## Что ещё НЕ подтверждено

- Android APK compile/install на целевом toolchain в этой среде не выполнен: Android SDK/ADB отсутствуют, Gradle wrapper не смог получить Gradle distribution из сети.
- Не выполнены физические device stress tests M2 (50 start/stop, 100 rotations, 30 минут, PSS/window leak).
- Не выполнены ground-truth SSIM/HUD/disocclusion tests и SGSR2 validation на Adreno + non-Adreno. Канонический `third_party/sgsr2-v2/INTEGRATION.md` отсутствует в исходном архиве.
- Не измерены GPU pass durations через `GL_EXT_disjoint_timer_query`; текущая profiler fence-completion latency не считается GPU execution time.
- M5.1 закрывает только дополнительный OOM-риск аудиобуфера. Цели A/V sync ≤40 ms и HEVC Main10/HDR10/audio passthrough ещё требуют реальной проверки на устройствах и наборах исходных видео.

Этот накопительный пакет доводит source-level работу до M5.1, но не является подтверждением полного release Definition of Done.

## ВАЖНО: локальный signing key

В исходном загруженном source ZIP находился `motionfg-local.p12` с PrivateKeyEntry. Он не включён в этот DROP-IN. Считайте исходный ключ раскрытым: удалите его из публикуемого исходного архива; если им подписывались доверенные APK, замените signing identity перед релизом. Не коммитьте и не распространяйте `.p12`.
