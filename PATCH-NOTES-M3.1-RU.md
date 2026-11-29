# M3.1 — SGSR2 только для оригинальных SDR-кадров

## Установка
Распаковать ZIP с заменой файлов прямо в корень MotionFG-1.0.0-rc9-Source.

## Изменённые файлы
- `app/java/dev/lsiwo/motionfg/GlVideo.java`
- `tests/Gsr2IntegrationSmokeTest.py`
- `tests/RenderPassSafetySourceSmokeTest.py`

## Что изменено
- SGSR2 теперь допускается только при `phase == 1` (оригинальный кадр), SDR, доступном GLES/ресурсах и успешной подготовке текстур.
- Сгенерированные фазы (`phase < 1`) переходят на существующий temporal reconstruction path; интерполяция/warp больше не подаются на вход SGSR2.
- При SGSR2-pass fallback по-прежнему остаётся существующий spatial fallback.
- Обновлён integration smoke guard для проверки нового ограничения.
- Source guard M0.1 синхронизирован с новым вызовом `drawGsr2Safely(colors[slot], ...)`, не ослабляя проверки единственной оценки flow и GL query/color-mask cleanup.

## Проверки, выполненные на хосте
- `python3 tests/RenderPassSafetySourceSmokeTest.py` — PASS
- `python3 tests/Gsr2IntegrationSmokeTest.py` — PASS
- `python3 tests/M2_9_SceneMotionGuardsSmokeTest.py` — PASS
- `python3 tests/ArtifactGuardSmokeTest.py` — PASS

## Не считается закрытым этим патчем
- Ground-truth SSIM ≥ 0.97, HUD temporal-variance и disocclusion acceptance.
- Восемь требований `third_party/sgsr2-v2/INTEGRATION.md`: канонический файл отсутствует в исходном RC9 архиве.
- Проверка SGSR2 на Adreno 730 и не-Adreno GPU.

Это точечный safety-патч, а не заявление о production-ready SGSR2.
