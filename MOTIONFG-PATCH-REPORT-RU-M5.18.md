# MotionFG M5.18 — итог доработки

**База:** M5.17 Device Adaptive  
**Публичные режимы:** Native и Performance  
**Платформа:** Android 13+, OpenGL ES 3.0

## Что изменено

1. Добавлен жёсткий per-mode pixel budget для захвата, в том числе emergency budget для software renderer.
2. Возвращена тройная буферизация в Performance: это предотвращает потерю capture slots, когда front и active pair одновременно заняты.
3. Luma pyramid и два downsample-прохода теперь запускаются только при наличии реальной потребности в промежуточной фазе.
4. Cadence estimator больше не принимает одиночный длинный stall за новую устойчивую частоту входа.
5. В Performance уменьшено число texture fetches в contour/HUD guards и motion-support search. Native сохраняет более точный edge-aware путь.
6. Нулевой GL texture-limit query считается неизвестным, а не значением 2 px.
7. Добавлены численные/исходные проверки device matrix, slot ring, motion-demand gate и stall cadence.

## Основные параметры

- Native/Performance pixel budgets на Standard: 6 291 456 / 3 932 160.
- На Extreme: 786 432 / 524 288.
- На software renderer: 393 216 / 262 144.
- Оба режима используют три source slots.
- Grid levels и capture scales по четырём аппаратным классам документированы в `M5.18-VALIDATION-REPORT-RU.md`.

## Проверка

Structural source audit, Java scheduler/device tests, 77 jitter combinations, 1 152 simulated device configurations, M4.2–M4.19 numerical regressions, UI/lifecycle/build-parity/source guards и M4.28 SHA freeze прошли отдельными/групповыми запусками. Десять fragment shaders скомпилированы/слинкованы в headless GLES 3.0; YUV-target shader не проверен из-за отсутствия `GL_EXT_YUV_target` в host renderer.

Единый `verify.sh` превысил 300 секунд; медленные группы выполнены отдельно. Android APK, реальные телефоны, FPS/frametime/latency/thermal measurements и Adreno/Mali image A/B отсутствуют.

## Важное ограничение

M5.18 — реальная оптимизация существующего optical-flow pipeline, но не реализация DLSS или LSFG. MediaProjection не предоставляет game-engine depth и motion vectors, а текущий алгоритм не использует аналогичную обученную LSFG-модель. Производительность и качество на любом конкретном смартфоне должны быть измерены на самом устройстве.
