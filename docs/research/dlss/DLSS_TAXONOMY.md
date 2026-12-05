# DLSS Taxonomy

Версия 0.1 · 2026-12-06

| Компонент | Задача | Стадия / входной смысл | Не путать с |
|---|---|---|---|
| Super Resolution (SR) | Восстановить output-resolution image из lower-resolution rendered input с временными и геометрическими данными | Renderer-integrated reconstruction: color, depth, motion vectors, per-frame constants/history | Простое bilinear/bicubic resize или sharpening |
| DLAA | Native-resolution anti-aliasing/reconstruction с использованием SR technology | SR-family path с native output resolution | FG или произвольный spatial blur |
| Frame Generation (FG) | Вставить synthetic frame(s) между rendered frames | Frame/present pipeline с color/backbuffer, depth, motion vectors, UI handling and pacing | Увеличение частоты рендеринга движка |
| Multi Frame Generation (MFG) | Несколько synthetic frames на один rendered frame | FG path с поддерживаемым generated-frame count и presentation scheduling | Гарантия 3×/4×/6× на любом GPU |
| Dynamic MFG | Менять multiplier в зависимости от supported policy/budget/target | FG state/options + supported display/limiter configuration | Универсальная адаптация на любом устройстве |
| Ray Reconstruction (RR) | Реконструкция/denoising RT-изображения вместо hand-tuned denoising stages | Ray-tracing renderer с ray/G-buffer guides и temporal data | Denoise произвольного flattened screenshot |
| Reflex | Снизить системную/рендерную задержку через scheduling/markers | Интеграция в CPU-GPU-submit-present path приложения | Optical flow или image synthesis |
| DLSS 5 | 3D-guided neural rendering для формирования final displayed appearance | Отдельная rendering stage, condition on rendered frame, engine MVs, carried temporal state and artistic-direction values | SR, DLAA, FG, MFG или RR |

## Evidence
- CONFIRMED: NVIDIA DLSS product page перечисляет отдельные DLSS technologies и различает их задачи [S01].
- CONFIRMED: NVIDIA ADLR описывает DLSS 5 как real-time generative rendering stage с one-step pixel-space diffusion model, engine motion vectors, carried temporal state и artistic-direction values [S07].
- UNKNOWN-NOT-PUBLIC: закрытая архитектура сетей, точные weights, training corpus, полный runtime tensor graph и внутренние implementation details не раскрыты в перечисленных источниках.
- INFERRED: image-space processing не может восстановить исходные renderer-only buffers с той же достоверностью, что прямой engine integration.

## Product paths in MotionFG
- MediaProjection: image-space interpolation/enhancement of flattened display frames.
- Engine SDK/plugin: отдельный добровольный интерфейс разработчикам игр/движков для передачи настоящих buffers.
- Не использовать имена DLSS/DLAA/RR/DLSS 5 для MotionFG функций без доказанной функциональной эквивалентности и правомерных оснований.
