# MotionFG 1.1.1 — M5.3 drop-in patch (RU)

## Что делает патч

Добавляет в `interpolate.frag` защиту неподвижных пикселей интерфейса/текста над движущимся игровым фоном. Если пиксель на одной и той же координате совпадает между двумя реальными захваченными кадрами, но warped-сэмплы из-за движения фона сильно расходятся и обе оценки движения достаточно надёжны, шейдер сохраняет стабильный пиксель через существующую HDR/SDR-aware функцию смешивания.

Изменение не добавляет render pass, FBO, texture allocation или новые потоки. Дополнительные две выборки выполняются только после достаточного движения, расхождения warped-сэмплов и проверки confidence.

## Установка

1. Сделай копию `C:\MotionFG-1.1.1-source`.
2. Распакуй архив непосредственно в корень `C:\MotionFG-1.1.1-source`.
3. Сохрани структуру путей из ZIP и подтверди замену файлов.
4. Не удаляй предыдущие BuildFix-02, RepoHygiene-Fix-03 и Vulkan-Evaluation-05: этот патч является дополнительным.

## Проверка

```powershell
python .\tests\M5_3StaticOverlayPixelGuardSmokeTest.py
python .\tests\ArtifactGuardSmokeTest.py
python .\tests\M4_25RuntimeDeltaSmokeTest.py
python .\tests\M4_28RuntimeFreezeSmokeTest.py
python .\tools\verify_source.py

.\gradlew.bat --no-daemon `
    :app:verifySource `
    :app:test `
    :app:lintRelease `
    :app:assembleRelease
```

Проверки хостового кода проверяют регрессионные контракты и SHA-pin; они не запускают сам GLSL на GPU. APK нужно проверить на устройстве в сценах с неподвижным HUD поверх панорамирования, мелким текстом, частицами и окклюзиями.

## Важное о Vulkan

Этот патч улучшает реконструкцию в текущем GLES renderer. Он не является native Vulkan backend. Полный Vulkan-перенос не добавлен без измерений целевого телефона: текущий захват проходит через `SurfaceTexture`/EGL, и новая Vulkan interop-граница может добавить копирование или синхронизацию. Не включай ANGLE как постоянную настройку без matched baseline/candidate профилей.
