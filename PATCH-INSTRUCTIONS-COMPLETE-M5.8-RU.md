# MotionFG 1.1.1 — единый накопительный Drop-in патч M5.8

Этот архив заменяет необходимость накладывать предыдущие отдельные патчи BuildFix-02, RepoHygiene-03 и M5.3–M5.7. Он собран как overlay-патч поверх исходного дерева `MotionFG-1.1.1-source` из пакета finalization.

## Состав

- BuildFix-02: legacy `DemoActivity` передаёт optional `PerformanceHintManager`; возвращены synthetic render-profile fixtures; `.log` fixtures разрешены `.gitignore`.
- RepoHygiene-03: privacy guidance `profile-captures/README.md`.
- Vulkan/ANGLE evaluation: обратимый helper, проверка renderer identity и matched-profile validation. Это диагностическая оценка ANGLE/Vulkan, не native Vulkan renderer.
- M5.3: консервативное сохранение стабильных HUD/text-пикселей в обычной interpolation-ветке.
- M5.4: generated frames сначала восстанавливаются Optical Flow, затем обрабатываются SGSR2 spatial-only без повторного использования capture temporal history.
- M5.5: та же HUD-защита добавлена в predictive `forecast()`.
- M5.6: опциональный noise-aware RCAS gate; обычный FSR остаётся прежним.
- M5.7: RCAS clipping limiter приведён к 32-bit FSR1 reference equations (ring-only bounds и center-luma lower limiter).
- M5.8: для GLES 3.1/3.2 добавлен EASU `textureGather` shader; прежний GLES 3.0 `texelFetch` shader остаётся автоматическим fallback.

## Установка

1. Сделай резервную копию `C:\MotionFG-1.1.1-source`.
2. Распакуй содержимое ZIP непосредственно в корень `C:\MotionFG-1.1.1-source`, сохраняя относительные пути, и подтверди замену файлов.
3. Не накладывай старые патчи 02–08 поверх этого архива: они уже включены.
4. Не копируй в проект keystore, `local.properties`, `.gradle`, `app/build` или другие локальные signing/build материалы.

## Быстрые проверки

Из корня проекта PowerShell:

```powershell
python .\tools\verify_source.py
python .\tests\PublicRepositoryHygieneSmokeTest.py
python .\tests\M5_3StaticOverlayPixelGuardSmokeTest.py
python .\tests\M5_4Gsr2GeneratedSpatialSmokeTest.py
python .\tests\M5_5PredictiveHudPixelGuardSmokeTest.py
python .\tests\M5_6FsrRcasNoiseGateSmokeTest.py
python .\tests\M5_7FsrRcasReferenceConformanceSmokeTest.py
python .\tests\M5_8EasuGatherFastPathSmokeTest.py
python .\tests\Gsr2IntegrationSmokeTest.py
python .\tests\RenderPassSafetySourceSmokeTest.py
python .\tests\M4_25RuntimeDeltaSmokeTest.py
python .\tests\M4_28RuntimeFreezeSmokeTest.py
```

Затем полный Windows host/build набор:

```powershell
.\gradlew.bat --no-daemon `
    :app:verifySource `
    :app:test `
    :app:lintRelease `
    :app:assembleRelease
```

Parity gate:

```powershell
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

## Что ожидать от EASU fast path

`GlContext` предпочитает ES 3.2, затем ES 3.1, затем ES 3.0. На ES 3.1/3.2 `GlVideo` пытается собрать `fsr_easu_gather.frag` с `triangle_310.vert`. При отсутствии поддержки или ошибке сборки шейдера включается прежний `fsr_easu.frag` версии ES 3.00. Проверка активного пути по logcat:

- `FSR EASU textureGather fast path enabled (GLES 3.1+)`
- `FSR EASU ES 3.0 texelFetch fallback enabled`

На software Mesa GLES 3.2 оба шейдера были скомпилированы/связаны, затем одинаковые входные текстуры дали pixel-identical выходы для пяти размеров. Это доказывает корректность выборок в этой среде, но не прирост FPS на телефоне.

## APK и подпись

Основной Gradle APK находится в `app\build\outputs\apk\release\`. `out\MotionFG-legacy.apk` — отдельный parity artifact. Подпись Gradle берётся из переменных окружения `MOTION_FG_KEYSTORE`, `MOTION_FG_STORE_PASS`, `MOTION_FG_KEY_ALIAS`, `MOTION_FG_KEY_PASS`. Приватный ключ в ZIP не включён.

## Ограничения, которые нельзя скрывать

- В текущей среде нет Android SDK/NDK, ADB или физического Adreno/Mali GPU, поэтому свежие Android `lintRelease`/`assembleRelease`, shader compilation на телефоне и device performance не подтверждены.
- Native Vulkan renderer не добавлен. Наличие `textureGather` и ANGLE evaluation не является native Vulkan backend. Пользовательский код продолжает работать через OpenGL ES; ANGLE helper только позволяет обратимо проверить внешний ANGLE driver path.
- Native Vulkan требует отдельного backend для MediaProjection `SurfaceTexture`/external-image import, синхронизации acquire/release fences, swapchain/Surface lifecycle, resource ownership и fallback. Без matched profile measurements нельзя утверждать, что такой перенос улучшит FPS или latency.
- Полное визуальное качество HUD/particles/disocclusion и задержка на конкретном телефоне требуют одинаковых игровых capture и проверки на устройстве.
