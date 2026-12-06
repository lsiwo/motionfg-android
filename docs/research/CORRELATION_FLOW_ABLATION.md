# MotionFG 2.0 — correlation flow ablation

2026-12-06. Offline experiment, not runtime integration.

## Observed control results

Exact head 197606ad59f482c40b1a127e352fed745659ea17: push 47696515295 and PR 47696518584 passed Linux and Windows; publishing skipped. Linux job 146230686126 reported 45 frames (96×64 grayscale). Reference MAE 46.1721, edge-aware SDR 44.3669, blend 43.4544, nearest 51.4826; edge-aware SSIM 0.38418 vs reference 0.36188. Edge-aware does not dominate controls. Flash-with-motion reference EPE 27.3916 px, consistency reject ratio 1.0; global photometric variants also reject 1.0. No device claim.

## Hypothesis and implementation

Coarse-to-fine search can lock onto a poor coarse candidate. Raw SAD is sensitive to gain/offset. An exhaustive bounded search with zero-mean normalized correlation tests both effects together (not a single-variable attribution). Uses only captured endpoints, local patch statistics, signed displacement, bounded subpixel refinement and heuristic confidence. Flat patches are rejected, ties favor smaller displacement, target patch must lie in bounds. Work is capped at 100 million estimated patch samples per direction; intended only for small golden scenes. No model or ground-truth inputs. No runtime changes.

Compare `--flow-mode correlation --reconstruction-mode edge-aware-sdr` against `--flow-mode reference --reconstruction-mode edge-aware-sdr` on identical inputs, unchanged consistency and reconstruction. Matching costs have different definitions; do not compare raw costs as a common quality metric. Report EPE, image, regional and temporal errors. The search and metric changes can be isolated in future separate ablations. The correlation path is not a DLSS implementation.

Tests: known forward/backward gain+offset translation, flat-patch rejection, workload cap, complete 45 phase/30 transition dataset coverage, changed motion diagnostics. Full CI pending for this commit. No production promotion or device timing claims.
