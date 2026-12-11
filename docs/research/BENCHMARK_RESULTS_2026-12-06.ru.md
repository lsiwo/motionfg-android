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


## Flow diagnostics v0.7 — где теряется движение

CI: [run 47581232593](https://github.com/lsiwo/motionfg-android/actions/runs/47581232593), Linux and Windows **success**.  
Code revision: `f368bfa4a958ad8ec21b5c23dca222f8c21cd207` (+ documentation/CI revisions).  
Generator: `motionfg-golden-v0.4`.  
Manifest SHA-256: `d7fdfa51eded094f5c31e9c50542bae71a89397371cee573ec5f8f589baf363e`.  
Coverage: 16 scene definitions; 14 eligible sequences × 3 phases = 42 comparisons.

For scenes with one known global translation, the adapter reports mean forward vector over tiles with confidence > 0, EPE against the known translation, matching confidence/cost, and forward consistency rejection. This is a per-tile aggregate diagnostic, not pixel-wise optical-flow EPE.

### Forward flow diagnostics — CPU reference

| Scene | Expected dx/dy | Mean dx/dy | EPE px ↓ | Confidence ↑ | Consistency rejection ↓ |
|---|---:|---:|---:|---:|---:|
| Static | 0 / 0 | -0.000 / -0.001 | 0.023 | 1.000 | 0.0% |
| Integer translation | 8 / -4 | 2.584 / -2.195 | 7.566 | 0.751 | 36.5% |
| Subpixel translation | 5.5 / -1.25 | 0.660 / -0.674 | 19.510 | 0.033 | 100.0% |
| Diagonal translation | -6 / 5 | -3.588 / -1.379 | 21.120 | 0.128 | 100.0% |
| Variable interval | 4 / 3 | 1.725 / 0.258 | 12.369 | 0.423 | 96.9% |
| Flash + translation | 6 / -2 | -2.921 / 4.913 | 27.392 | 0.036 | 100.0% |

### Photometric ablation on flash + translation

| Candidate | Mean dx/dy | EPE px ↓ | Confidence ↑ | Consistency rejection ↓ |
|---|---:|---:|---:|---:|
| No normalization | -2.921 / 4.913 | 27.392 | 0.036 | 100.0% |
| Mean/std normalize | -1.343 / -3.281 | 21.068 | 0.147 | 100.0% |
| Gain-only normalize | -2.289 / -3.570 | 20.884 | 0.148 | 100.0% |

On the pure flash scene, normalization removes the apparent global flow: no-normalization confidence is 0.040 with 100% rejection, while mean/std and gain-only confidence are approximately 0.990 and 0.993, with zero consistency rejection. That confirms the photometric ablation handles a broad global luminance change when the scene itself is static.

On flash + motion, all candidates still have 100% forward consistency rejection. The normalizers reduce EPE by about 23–24% relative to the CPU reference, but the remaining vector is still far from ground truth and no tile is accepted by the consistency pass. The flow/consistency chain, not reconstruction alone, is therefore a primary failure point for this combined case.

The same diagnostics show additional weaknesses: subpixel translation has only 0.033 mean confidence and 100% rejection; diagonal translation has 21.12 px EPE and 100% rejection; variable-interval translation has 12.37 px EPE and 96.9% rejection. Integer translation is the strongest motion case, but still has 7.57 px mean EPE.

### Engineering consequence

Do not enable either photometric normalizer in the production GLES path. The evidence supports only an offline experiment and does not justify a universal fallback. The next controlled algorithm studies should isolate:
1. subpixel refinement and cost-curve conditioning;
2. diagonal/coarse-to-fine search prediction;
3. forward/backward consistency thresholds, especially when flow confidence is low;
4. a flash-with-motion detector that distinguishes global photometric shift from genuine displacement.

No renderer or shader was changed in v0.7. These remain synthetic grayscale CPU diagnostics, not Adreno/Mali performance measurements or a DLSS-equivalence result.


## Parameter sweep v0.8 — patch radius, search bound and tile size

CI: [run 47582511782](https://github.com/lsiwo/motionfg-android/actions/runs/47582511782), Linux and Windows **success**.  
Commit with sweep profiles: `849499bd229e315f0ec2f80e123bf558f4e0bb29`; artifact-path fix: `77c0e3cc4032c957c781fe9e2bf56f92d9badd23`.  
Generator: `motionfg-golden-v0.4`. Manifest SHA-256: `d7fdfa51eded094f5c31e9c50542bae71a89397371cee573ec5f8f589baf363e`.  
Each candidate rendered the same 42 eligible phases and was evaluated against the same manifest references.

### Profiles

| Candidate | Tile / patch radius / max displacement | MAE ↓ | RMSE ↓ | PSNR ↑ | Global SSIM ↑ | Edge MAE ↓ |
|---|---:|---:|---:|---:|---:|---:|
| Default CPU reference | 8 / 3 / 32 | 45.4016 | 57.4335 | 17.3555 | 0.36218 | 58.5028 |
| Larger patch | 8 / 5 / 32 | **42.1544** | **54.9700** | **18.4050** | **0.39997** | **53.9524** |
| Wider search | 8 / 3 / 48 | 46.0102 | 58.0171 | 17.2957 | 0.35585 | 59.3507 |
| Coarser grid | 16 / 4 / 48 | 46.7245 | 58.5634 | 17.6341 | 0.34905 | 60.2393 |
| Blend control | — | 43.3626 | 53.5154 | 15.2625 | 0.29589 | 57.4729 |

The larger-patch profile reduces aggregate MAE by about **7.15%** versus the default CPU reference and improves the whole-image global SSIM approximation and edge MAE. It is the strongest profile on these aggregate image metrics, and its MAE is also lower than the simple blend control. The wider-search and coarser-grid profiles regress aggregate MAE and edge MAE.

### Per-scene MAE

| Scene | Default | Larger patch | Wider search | Coarser grid |
|---|---:|---:|---:|---:|
| Integer translation | 27.345 | 35.287 | 26.198 | 35.600 |
| Subpixel translation | 59.921 | 59.921 | 59.921 | 59.921 |
| Diagonal translation | 74.134 | 71.992 | 74.134 | 74.134 |
| Variable interval | 69.487 | 47.534 | 72.452 | 75.730 |
| HUD over motion | 57.536 | 34.106 | 63.703 | 61.031 |
| Foreground occlusion | 62.646 | 57.052 | 62.646 | 62.646 |
| Rotation | 57.585 | 58.209 | 57.724 | 58.209 |
| Scale | 53.611 | 54.007 | 54.007 | 54.007 |
| Transparent particles | 42.668 | 42.668 | 42.668 | 42.668 |
| Motion blur | 52.607 | 52.110 | 52.607 | 52.607 |
| Flash | 16.265 | 16.265 | 16.265 | 16.265 |
| Flash + translation | 60.517 | 60.517 | 60.517 | 60.517 |

### Flow diagnostic on flash + translation

| Candidate | Mean dx/dy | EPE px ↓ | Confidence ↑ | Consistency rejection ↓ |
|---|---:|---:|---:|---:|
| Default | -2.921 / 4.913 | 27.392 | 0.0357 | 100% |
| Larger patch | 0.288 / -9.780 | 25.534 | 0.0262 | 100% |
| Wider search | -11.077 / 17.497 | 39.073 | 0.0357 | 100% |
| Coarser grid | -8.964 / 17.526 | 38.465 | 0.0306 | 100% |

### Interpretation and decision

- The larger patch is a promising **scene-dependent experimental profile**: it helps variable-interval, HUD-over-motion and occlusion MAE in this synthetic set, but worsens integer-translation MAE and does not change subpixel or flash-with-motion reconstruction.
- Wider search is not beneficial in this run; increasing the displacement bound to 48 px causes severe vector errors on flash-with-motion and no aggregate gain.
- Coarser 16 px tiles lose spatial detail and perform worst overall.
- All three profiles still have 100% forward consistency rejection on flash-with-motion. Larger patches do not solve the combined photometric/motion failure.
- **No profile is promoted to production.** A possible next step is a confidence-aware profile selection experiment, but it must be evaluated against the full scene matrix and must preserve integer translation as a regression guard.

These are CPU synthetic grayscale quality measurements. They are not production GLES output, FPS, latency, thermal, power or physical-device performance measurements.

## Исследовательское расширение v0.9 — pixel-flow ground truth (CI pending)

В текущей ревизии benchmark-кода добавлена генерация per-pixel previous-to-current displacement и validity mask из известных synthetic transforms и правил композитинга:

- global translation, rotation and scale;
- independently moving foreground over translated background;
- screen-space HUD, который исключается из background-flow scoring;
- transparent-particle regions, исключаемые в source и destination;
- invalid/out-of-frame samples, disocclusion и mixed-motion tile rejection.

CPU solver по-прежнему выдаёт один вектор на tile. Поэтому EPE считается только для однородных tiles: не менее 75% пикселей должны иметь valid ground truth, а не менее 90% valid pixels — принадлежать одной motion region. Остальные tiles считаются ambiguous/occluded и не получают искусственный единый ground-truth vector. Пять confidence bins строятся по тем же valid tiles.

**Статус доказательности: IMPLEMENTED IN RESEARCH SOURCE; CI PENDING.** На момент этой записи завершённого CI результата для этой ревизии нет, поэтому численные результаты, улучшение качества и прохождение self-test не заявляются. После успешного CI отчёт должен быть дополнен измеренными per-scene EPE, valid/ambiguous tile counts и confidence-bin distributions.

Это по-прежнему synthetic grayscale CPU diagnostics. Это не production GLES output, real-game ground truth, GPU performance test или DLSS-equivalence result.
