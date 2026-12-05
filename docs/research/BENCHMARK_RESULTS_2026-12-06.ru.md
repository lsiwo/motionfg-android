# Benchmark Results — MotionFG CPU reference v0.3

Дата: 6 декабря 2026 года  
Доказательность: **OBSERVED** — результаты воспроизводимого GitHub Actions прогона  
CI: [run 47578473322](https://github.com/lsiwo/motionfg-android/actions/runs/47578473322)  
Commit с CI benchmark workflow: `c30d1a0ebcf1727bfc432ef5e6362a96c38bbe3f`  
Исходная версия runtime: MotionFG 1.5.2, `55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4`  
Dataset generator: `motionfg-golden-v0.2`  
SHA-256 `manifest.json`: `a51358e0e893fd686e2a24fdaad22de3f3d30fe4f9a1065b788ffd96b1c1aa37`

## 1. Условия

- Размер synthetic frames: 96×64, grayscale PGM-P5, linear synthetic intensity.
- 15 sequence definitions, 13 synthesis-eligible sequences × 3 phases = 39 candidate/reference comparisons.
- Scene cut и excessive source gap были намеренно исключены из synthesis; manifest сохраняет причины fallback.
- CPU MotionFG candidate использует существующие `ReferenceMotionSolver`, `EngineFlowConsistency` и `EngineBidirectionalReconstruction`.
- Параметры CPU reference: tile size 8, patch radius 3, max displacement 32 px.
- Controls: nearest source frame и равномерный pixel blend.
- Все три кандидата оценивались на одном наборе входных пар и reference phases.

Это synthetic CPU correctness benchmark. Он не измеряет production GLES shader output, реальный FPS, GPU time, input-to-photon latency, power или thermal response.

## 2. Aggregate results

| Метрика | CPU MotionFG reference | Nearest control | Blend control |
|---|---:|---:|---:|
| MAE ↓ | 44.2388 | 50.3163 | 43.0204 |
| RMSE ↓ | 56.2144 | 61.5593 | 53.1386 |
| PSNR mean per phase ↑ | 17.8380 dB | 11.6400 dB | 15.4737 dB |
| Global grayscale SSIM approximation ↑ | 0.3872 | 0.3183 | 0.3153 |
| Edge MAE ↓ | 57.0148 | 65.3361 | 57.0269 |
| Exact matches | 0 / 39 | 6 / 39 | 6 / 39 |

Lower is better for MAE/RMSE/Edge MAE; higher is better for PSNR/SSIM. PSNR is averaged per output image, not derived from aggregate MAE. Global SSIM is a simplified whole-image statistic, not standard windowed SSIM or LPIPS.

## 3. MAE by scene

| Scene | CPU reference | Nearest | Blend |
|---|---:|---:|---:|
| Static | 0.666 | 0.000 | 0.000 |
| Duplicate | 0.635 | 0.000 | 0.000 |
| Integer translation | 27.345 | 83.655 | 74.897 |
| Subpixel translation | 59.921 | 59.921 | 55.310 |
| Diagonal translation | 74.134 | 74.134 | 60.261 |
| Variable interval | 69.487 | 75.730 | 64.979 |
| HUD over motion | 57.536 | 74.270 | 63.229 |
| Foreground occlusion | 62.646 | 62.646 | 51.653 |
| Rotation | 57.585 | 58.209 | 51.462 |
| Scale | 53.611 | 54.007 | 49.087 |
| Transparent particles | 42.668 | 42.668 | 42.027 |
| Motion blur | 52.607 | 52.607 | 46.166 |
| Flash | 16.265 | 16.265 | 0.194 |

Scene-cut and long-gap rows are absent by design: the expected behavior is safe fallback, not an intermediate reconstruction.

## 4. Interpretation

1. **Integer translation is the clearest positive case.** CPU reference MAE is 27.35 versus 83.66 nearest and 74.90 blend. Bidirectional flow/reconstruction recovers useful motion that simple controls cannot.
2. **HUD-over-motion improves against both simple controls in this synthetic case.** CPU reference MAE is 57.54 versus 74.27 nearest and 63.23 blend. This does not establish robust UI separation; it is one fixed synthetic overlay pattern.
3. **Flash is a failure case for current CPU flow.** The CPU candidate is worse than blend (16.27 versus 0.19 MAE). A global photometric change can be mistaken for motion; exposure/brightness normalization or a flash guard deserves a separate controlled experiment.
4. **Subpixel, diagonal, occlusion, rotation, scale, particles and motion blur remain weak.** In several scenes CPU output is identical or close to nearest, consistent with low confidence/fallback; in others it is worse than blend. The benchmark does not yet expose per-pixel confidence masks, so this is a symptom, not a fully localized diagnosis.
5. **No candidate dominates all aggregate metrics.** CPU has the best global SSIM approximation and edge MAE close to blend, but its aggregate MAE is slightly worse than blend (44.24 versus 43.02). No threshold has been set and no post-hoc acceptance claim is made.

## 5. Engineering consequences

- Keep the CPU reference and production GLES path separate in reports. This result cannot predict GLES throughput or quality directly.
- Next investigations should isolate photometric flash normalization, subpixel refinement confidence, diagonal-motion search, and occlusion/motion-boundary rejection one at a time.
- For every candidate change, retain this exact dataset SHA and report all 13 eligible scenes; do not optimize only the integer-translation case.
- Implement/validate a GLES output adapter before comparing production shader output against these references.
- Add timing sidecar and queue/fallback/cadence accounting before making latency or performance claims.

## 6. Limitations

- Grayscale synthetic images only; no real game captures, color/HDR, perspective camera, realistic UI assets, depth maps, ground-truth pixel flow masks, or LPIPS.
- The SSIM statistic is global and simplified.
- No CPU wall-time breakdown, GPU timings, capture-to-present latency, memory, battery, thermal or sustained-session measurements were collected in this artifact.
- No physical Adreno 730/Mali test and no RTX black-box DLSS experiment was conducted.
- These results are not a DLSS-equivalence claim and do not close Gate 0A.


## Эксперимент v0.6: фотометрическая нормализация и движение одновременно

CI: [run 47580459014](https://github.com/lsiwo/motionfg-android/actions/runs/47580459014) — Linux и Windows success.  
Commit benchmark: `7940e91b5d7ff7506c1d7319beb50503402b3e1f`.  
Generator: `motionfg-golden-v0.3`.  
Manifest SHA-256: `588d00459388f08aab9d71fa6c824b3003e6eef6d1fdaa0bf11ce8a349ce8f19`.  
Coverage: 16 scene definitions; 14 eligible sequences × 3 phases = 42 comparisons.

### Aggregate image metrics

| Metric | CPU reference | Mean/std normalization | Gain-only normalization | Blend |
|---|---:|---:|---:|---:|
| MAE ↓ | 45.4016 | 44.8479 | 44.8478 | 43.3626 |
| RMSE ↓ | 57.4335 | 56.8540 | 56.8537 | 53.5154 |
| PSNR per image mean ↑ | 17.3555 dB | 17.7710 dB | 17.7711 dB | 15.2625 dB |
| Global SSIM approximation ↑ | 0.36218 | 0.36327 | 0.36327 | 0.29589 |
| Edge MAE ↓ | 58.5028 | 58.1362 | 58.1356 | 57.4729 |

Both normalization modes activated on 2 of 14 eligible pairs, with a 12% global-mean-shift threshold. Gain-only preserves per-frame contrast ratios and scales the brighter flow input down to the darker frame's mean. Both reduce aggregate MAE by about 1.22% versus CPU reference, but blend remains better on aggregate MAE.

### Flash-specific results

| Scene | CPU reference MAE | Mean/std MAE | Gain-only MAE | Blend MAE |
|---|---:|---:|---:|---:|
| Static brightness flash | 16.2649 | 8.5137 | 8.5115 | 0.1939 |
| Flash + translation | 60.5175 | 60.5175 | 60.5175 | 47.8109 |

**Interpretation:** photometric normalization substantially helps the pure global-flash case (~47.7% MAE reduction), but it does not help the combined movement-plus-flash case. The flow estimate/reconstruction remains the limiting factor under simultaneous motion and photometric change. Do not enable either normalization mode in production based on this evidence.

### Scope

Synthetic grayscale CPU quality results only. No production GLES shader output, device FPS, GPU timing, capture-to-present latency, power, thermal or memory measurement was collected. The composite case is one analytic translation + global gain scene, not a substitute for real gameplay captures.
