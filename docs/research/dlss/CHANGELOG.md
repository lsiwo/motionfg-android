## 2026-12-06 — v1.7

- Updated benchmark self-test expectations from 42 to 45 eligible intermediate frames after adding the thin-foreground sequence; adjacent eligible-phase transitions now total 30 instead of 28.
- Kept the expected counts aligned across nearest-control, CPU-reference, photometric-candidate, perfect-match and temporal checks.
- The preceding CI failure was a stale test-count assertion, not a renderer or Android build regression.

# DLSS Knowledge Pack Changelog

## 2026-12-06 — v1.6

- Expanded the deterministic synthetic suite with a narrow, independently moving foreground strip (2 px at the default 96×64 size) over a translating background.
- Added analytic foreground/background flow and destination-occlusion validity for the thin-object sequence.
- Added regression checks for foreground/background motion, destination disocclusion, and non-empty regional temporal categories on every transition.
- This is a synthetic stress case for thin-object motion and boundary instability, not evidence of real-scene reconstruction quality.

## 2026-12-06 — v1.5

- Strengthened the regional temporal-metric regression test: the foreground-occlusion sequence must populate all valid-pixel, motion-boundary, validity/disocclusion-boundary and region-interior categories for every adjacent-phase transition.
- This guards against silently empty categories in temporal reports.

## 2026-12-06 — v1.4

- Added region-aware temporal derivative metrics for all valid pixels, motion boundaries, validity/disocclusion boundaries and region interiors.
- Reports per-category temporal-delta MAE/RMSE, candidate/reference temporal activity and activity ratio; analytic masks remain evaluation-only.
- Extended self-tests: perfect-reference output must have zero regional temporal error, and a one-frame flicker injection must be detected by regional temporal metrics.
- These are synthetic screen-space diagnostics, not perceptual ghosting scores, physical presentation-cadence measurements or device performance results.

## 2026-12-06 — v1.3

- Added image-space reconstruction error metrics grouped by analytic motion boundaries, validity/disocclusion boundaries and region interiors.
- Metrics include per-category pixel counts, MAE and maximum absolute error; masks are evaluation-only and never supplied to candidate implementations.
- Added regression checks for category coverage on the occlusion scene and zero per-region MAE for a perfect-reference candidate.
- These synthetic image metrics support ghosting/edge-artifact analysis but do not measure perceived quality, display cadence or device latency.

## 2026-12-06 — v1.2

- Added per-category reconstruction coverage and genuine-source fallback accounting to the edge-aware tile-flow ablation, separately for all valid pixels, motion boundaries, validity/disocclusion boundaries and region interiors.
- Added accounting invariants: eligible pixels must equal reconstructed plus genuine-frame fallback pixels; coverage and fallback rates must sum to 1 for every populated category.
- This prevents a lower EPE from appearing better merely because a method silently falls back on difficult boundary pixels. The experiment remains synthetic/offline and does not measure perceptual quality or latency.

## 2026-12-06 — v1.1

- Added a controlled offline tile-flow sampling ablation: bilinear baseline, confidence/matching-cost weighting, local motion-consistency rejection, and nearest-valid-region selection.
- Candidate selection uses only tile vectors, confidence and matching costs; analytic pixel motion/validity masks are reserved for scoring to avoid ground-truth leakage.
- Reports EPE separately for all valid pixels, motion boundaries, validity/disocclusion boundaries and region interiors, plus genuine-source fallback rate. Thresholds are explicitly experimental.
- Added self-test coverage for all four methods and all three pixel categories. This remains a synthetic host-side experiment, not evidence of perceptual ghosting, latency or device performance.

## 2026-12-06 — v1.0

- Split bilinear-flow error samples into true motion-region boundaries, validity/disocclusion boundaries, and region interiors. Invalid-neighbor edges are no longer conflated with independently moving object boundaries.
- Added a self-test requiring all three pixel classes in the occlusion scene. This keeps boundary-leakage diagnostics semantically distinct from mask/disocclusion behavior.
- Offline synthetic host-side diagnostics only; no production renderer or confidence policy changes.

## 2026-12-06 — v0.9

- Added per-pixel evaluation of bilinearly interpolated tile-flow vectors, split into motion-boundary and region-interior samples.
- Added a controlled two-region regression probe that verifies bilinear tile interpolation leaks motion across an independently moving foreground boundary.
- The new metric is offline synthetic flow-field diagnostics only; it does not alter runtime reconstruction and does not establish device or perceptual quality.


## 2026-12-06 — v0.8

- Corrected framebuffer-allocation failure handling so GL context loss is surfaced and marked before any cleanup call is attempted on the lost context.
- Added a source guard for context-loss-safe initialization cleanup ordering.

## 2026-12-06 — v0.7

- Hardened GLES capture adapter partial-construction cleanup: all generated PBO names are deleted on allocation/storage failure, including names beyond the first failing slot.
- Moved initialization state capture inside the guarded allocation transaction and restore the previous PBO binding only after it was successfully queried.
- Extended source guards to cover partial-allocation cleanup and initialization query ordering.

## 2026-12-06 — v0.6

- Extended the deterministic golden-frame evaluator with adjacent-phase temporal-delta MAE/RMSE and candidate/reference temporal-activity ratio.
- Added per-sequence and per-scene temporal reports; a synthetic single-frame flicker injection verifies that the temporal metric detects cadence-localized image instability.
- Temporal metrics are offline synthetic-image diagnostics only. They do not measure device presentation cadence, input latency, GPU time or physical-display behavior; those remain end-of-project device tests.

## 2026-12-06 — v0.5

- Moved the GLES output adapter from the app main source set to app/src/test/java so it is compiled for local tests but excluded from the production APK.
- Extended source guard to fail if the adapter appears in the main source tree.
- Corrected the synthetic occlusion/particle self-test sample coordinates to derive from scene geometry; latest CI rerun pending.

## 2026-12-06 — v0.4

- Added isolated GLES 3.0 asynchronous RGBA8 output capture adapter using a bounded PBO ring, zero-timeout fences and delayed map/copy.
- Added Linux/Windows source guard and registered it in both verification scripts.
- Added adapter design/limitations document; explicitly no production renderer wiring and no physical-device result.
- Added Android GLES30 API reference S19.

## 2026-12-06 — v0.3

- Added primary-paper comparison of RAFT, RIFE, Softmax Splatting and DAIN; explicitly documented that no pretrained models, code or weights were integrated.
- Added source IDs S15–S18 and four learning-check questions that distinguish optical-flow estimation from full interpolation and DLSS renderer contracts.

## 2026-12-06 — v0.2

- Pinned Streamline SDK v2.14.16 to full commit 625db07d4bca5abc67d781c42af7e7fb0761f1b6; recorded guide and header blob IDs and the source license notes.
- Added exact DLSS-RR input resource names, formats, depth/MV and transparency requirements from the v2.14.16 guide.
- Expanded FG UI/HUD composition, resource lifetime, generated-frame multiplier mapping and VSync capability notes from the v2.14.16 guide/header.
- Clarified Reflex Low Latency versus cross-vendor PCL Stats.
- Added DLSS 5 to the main reverse-engineering dossier as a separate rendering stage.

## 2026-12-06 — v0.1
- Created required docs/research/dlss/ structure per MotionFG AI Agent ТЗ v1.2, section K1.6.
- Added source register with NVIDIA Streamline v2.14.16, NVIDIA ADLR DLSS 5, NVIDIA DLSS product page, Android MediaProjection/Android 14 and ONNX Runtime QNN references.
- Split SR/DLAA, FG/MFG, RR, Reflex and DLSS 5 into separate guides.
- Added taxonomy, selective version history, consolidated input/output contracts, Android feasibility, behavior atlas, independent design and learning checks.
- Marked black-box RTX A/B, full tag-level header audit, full historical version timeline, automated learning-check runner and physical Android GPU validation as open.
- Pinned Streamline v2.14.16 to full commit 625db07d4bca5abc67d781c42af7e7fb0761f1b6 and recorded guide/header blob IDs.
- Expanded Ray Reconstruction guide with the exact public resource list, formats and optional transparency inputs from section 4.1.
- No production code, renderer, main branch or release changed in this knowledge-pack step.
