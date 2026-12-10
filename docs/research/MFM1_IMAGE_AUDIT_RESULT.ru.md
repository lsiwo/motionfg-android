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
