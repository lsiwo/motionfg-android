# MFM1 final-frame image audit — exact-head result

**Commit:** \`a5cc97454e945005e9b307dd8c7070ae08c29028\`  
**Android CI:** \`48400930452\` — completed successfully; 21 executed jobs succeeded, release publication was skipped.  
**Image audit artifact:** \`MotionFG-learned-motion-image-audit-v1\`, artifact ID \`16332214919\`.  
**Candidate:** augmented MFM1 binary SHA-256 \`ef2f755ad10ff520b06dcadab4da68a8f7c2abcd9ab2e172b56e12f67c485d03\`.

## Result

| Metric | Analytic SAD + analytic splat | Augmented MFM1 + same splat |
|---|---:|---:|
| Mean final-frame MAE | 28.3052 | 25.4395 |
| Relative mean MAE gain | — | 10.12% |
| Frames evaluated | 27 | 27 |
| Scenes / phases | 9 / 3 | 9 / 3 |
| Metric-level regressions | — | 18 |
| Unique frames with ≥1 regression | — | 8 |

**Decision: \`KEEP_ANALYTIC\`.** The aggregate MAE gain does not override the per-frame guard. The 18 regression entries are concentrated in:
- \`thin_foreground\`: 8 metric regressions;
- \`occlusion_foreground\`: 8 metric regressions;
- \`hud_over_motion\`: 2 metric regressions.

The per-scene mean MAE also confirms the issue: thin foreground rises from 22.608 to 24.145, and occlusion foreground rises from 25.501 to 27.717. Other scenes, including particles, flash, translation, diagonal, rotation and scale, improve on average.

## Scope and limitations

This is a deterministic synthetic CPU final-frame comparison. It isolates the motion estimator by holding the analytic splat constant and excludes the MFG1 fusion model. It is not a real-game capture, GLES execution, physical Adreno benchmark, latency/energy/thermal result, or production acceptance.

## Follow-up

A separate research-only visibility-aware MFM1 candidate is being trained by fine-tuning the augmented checkpoint with independently moving 1px/2px foreground lines, foreground-boundary patches, partial target occlusion and unmatched-source negative examples. It retains the existing 6→12→1 / 97-parameter binary contract and does not replace any pinned asset. It must pass the same flow-EPE, Java parity and final-frame image audit before even an opt-in GLES preview is considered. Analytic SAD remains the fallback.

## Visibility-aware MFM1 — exact-head follow-up

**Commit:** \`ecbd628f3720280938bcfa685f7cad8a6b906aa9\`  
**Android CI run:** \`48540380424\` (the research-neural-FG sub-steps below completed successfully; overall workflow was still running when inspected).  
**Artifact:** \`MotionFG-learned-motion-visibility-v1\`, artifact ID \`16401394974\`.  
**Candidate SHA-256:** \`cc727609fd822e0774fa22276e1c7454df908378ffd31437d3a46cf2f7483f78\`.

The visibility-aware candidate passed the synthetic flow-EPE screen and Java parity:
- SAD mean EPE 0.80539 px / p95 4.47214 px / exact rate 71.24%;
- visibility-aware MFM1 mean EPE 0.69161 px / p95 4.12311 px / exact rate 74.39%;
- mean EPE gain 14.13%; zero per-case mean, p95 or exact-rate regressions;
- Java parity step succeeded.

It did **not** pass final-frame image quality:
- mean MAE 28.30519 → 25.69367 (9.23% gain);
- 17 metric-level regressions across 7 of 27 frames;
- thin foreground: 8 regression entries; occlusion foreground: 8; HUD-over-motion: 1;
- scene mean MAE still regresses for thin foreground (22.608 → 23.650) and occlusion foreground (25.501 → 26.734).

**Decision remains \`KEEP_ANALYTIC\`.** The added training examples improved flow EPE and reduced one image-level regression entry, but did not solve the final-frame foreground/occlusion failures. No GLES preview or production promotion.

## Next experiment — confidence-gated hybrid with analytic fallback

Instead of another unconditional learned matcher, calibrate a single learned-confidence threshold on a disjoint synthetic seed set. Per pixel, use the learned vector only when its ranking-confidence heuristic clears the threshold; otherwise retain the analytic SAD vector. Select the threshold on calibration seeds and evaluate it once on a separate held-out seed set using the same final-frame MAE/edge-MAE/temporal-delta guard. Confidence remains a heuristic, not a probability. A passing result is research-only; a failed calibration or test retains analytic SAD.
