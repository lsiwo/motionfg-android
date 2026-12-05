# Behavior & Artifact Atlas

Версия 0.1 · 2026-12-06. Это план контролируемых экспериментов и диагностическая карта; строки без стенда не являются наблюдениями DLSS.

| Scene / artifact | Expected failure mechanism | Observable metric | MotionFG mitigation candidate | Evidence |
|---|---|---|---|---|
| Static scene / subpixel jitter | Temporal sample disagreement or incorrect jitter contract | Edge stability, temporal variance | Correct phase/jitter metadata in engine path; no fake jitter in capture path | INFERRED from SR contract |
| Camera pan/rotation | Wrong vector sign/scale or missing camera motion | EPE, reprojection residual, edge displacement | Bidirectional flow, vector convention tests | CONFIRMED contract importance; mitigation INFERRED |
| Fast independently moving object | Missing object motion / mixed flow | Per-region EPE, boundary error | Layer-aware flow and confidence fallback | INFERRED |
| Thin geometry / wires | Under-sampled structure and flow ambiguity | Edge MAE, topology loss, flicker | Edge-aware matching, nearest real-frame fallback | HYPOTHESIS pending measurements |
| HUD/text | UI pixels move differently from scene or are composited | OCR/text edge stability, duplicate glyph rate | Engine path: hudless + UI alpha; capture path: conservative screen-space guard | CONFIRMED separate UI resources in FG guide |
| Transparency/particles | Multiple layers contribute to one pixel | Temporal residual, ghost area | Reduce confidence; use nearest real frame in ambiguous areas | INFERRED |
| Motion blur | Pixel integrates multiple temporal positions | Blur width and ghosting | Lower confidence / avoid aggressive warp | INFERRED |
| Disocclusion | Newly visible surface absent from one source frame | Invalid warp area, hole area | Bidirectional validity; fallback to visible source | INFERRED |
| Flash/exposure change | Photometric change confounds motion | Luma residual, false-flow rate | Flash/cut detector; reset temporal state if needed | HYPOTHESIS pending dataset |
| Scene cut / pause / menu | Pair/history discontinuity | Timestamp gap, scene-change score | Reset history; disable synthesis on menus | FG guide says disable when not rendering game frames |
| Variable input cadence | Fixed-FPS phase assumption becomes wrong | Timestamp residual, cadence variance | Timestamp-driven phase and deadline scheduler | INFERRED |
| Deadline miss | Generated output becomes stale | p95/p99 stage time, missed deadlines | Drop synthetic frame; present newest real frame | INFERRED from low-latency goal |

## Experiment protocol
For every test: record source build/commit, game/app version, device/GPU/driver/OS, capture/output resolution, refresh rate, frame cadence, feature settings, test scene, duration, thermal state, source frames and privacy-safe logs. Change one variable at a time. Preserve raw metrics and scripts. Distinguish CONFIRMED (public docs/code), OBSERVED (reproducible measurement), INFERRED (expected mechanism), HYPOTHESIS (untested).

No RTX black-box run or physical Adreno/Mali run is claimed in this revision.
