# MotionFG neural FG fusion v1

Independent offline reference, not DLSS or imported model weights. Quality-first baseline for a learned fusion stage, not a fully neural motion estimator or inpainting model.

## Method
8-bit grayscale SDR, bounded integer per-pixel 3x3 SAD matching in both directions (radius 4), same valid patch support for candidates, texture/ambiguity/photometric confidence and forward/backward reciprocal consistency. These are heuristic confidence measures, not calibrated visibility. Forward splat each endpoint at phase t or 1-t into the target grid, with bilinear geometric weights and confidence-dependent collision weights in linear sRGB light. No true flow, depth, camera jitter, masks, intermediate images or scene identity enters preparation or inference. If only one direction contributes, use it; if neither contributes, use nearest real pixel. Soft collisions do not solve true occlusions, and the bounded displacement cannot capture all benchmark motion. Do not equate this CPU candidate to the existing Java/GLES engine.

12 features describe warped values, disagreement, confidence, coverage, phase, analytic prior, original-coordinate motion magnitudes and endpoint difference. 16 tanh units and one logistic residual on the analytic blend logit (225 parameters including biases). Zero head reproduces prior, trained from scratch by backprop on linear-light pixel MSE. Cannot generate values outside the two warped sources or fill unseen details. Timing reset/long-gap/duplicate/endpoint paths return real frames; caller must explicitly supply scene reset (not automatic scene-cut detection). Host reference only, does not alter runtime frame pacing.

## Evaluation
12 training seeds, six separate validation seeds, nine unused test seeds of the existing synthetic renderer family. Scene types include translations, rotation, scaling, HUD, particles, moving/occluding foreground and flash with motion. Test geometry 48x32, train 40x24; three phases .25/.5/.75, four controls (nearest, linear crossfade, analytic splat, neural fusion), 108 comparisons, image and temporal derivative errors, edge errors, model hash and learning traces. Existing renderer families are not a held-out real footage dataset. Test only fixed known target times; metadata used to generate target images is unavailable to candidate. No actual game data, RGB/HDR, NPU, GPU, cadence or latency result claimed. Test source checks motion signs, initial identity, timing fallback, finite differences, single-patch convergence and checkpoint roundtrip. Full training results pending. Main and release unchanged.

Run `python3 tools/motionfg_neural_fg.py --self-test --out out/motionfg-neural-fg-v1`. Standard library, Linux/Windows self-tests and Linux research artifact.

## Validation notes

Local reproduction of the isolated integer-match and training functions: both expected translation signs were exact, three finite-difference gradient deviations below 3.2e-12, and single-sample residual MSE ratio 0.0269116681 after the test sequence. This is not a full-file or complete repository execution. Preserve active research workflows rather than canceling on a new commit (main/tag cancellation unchanged). A newer queued run can still replace an older pending run under GitHub Actions concurrency semantics. Prior Neural Temporal SR full CI remained active at preparation; no success or quality claim for it yet.

Next coverage-repair experiment: [FG_COVERAGE_REPAIR.md](FG_COVERAGE_REPAIR.md). Full neural FG training still pending on the cumulative branch at preparation. The new experiment is separate, not promotion of the fusion model.

## Verified fusion result and reference export

Head 83ce1386486c288282590bfe0285a99be3783c9d push 47716432357 succeeded Linux/Windows, including phase contract and neural FG training. Train MSE .0197746278 -> .0187495531; validation .0271526291 -> .0256948373. Model SHA256 8053dc2e24632f00350445fe965e33bdea2c5ad0ea468cd246e8980dfa2462c4. Analytic splat MAE 28.30519 vs neural 28.23818; temporal derivative MAE 29.39876 vs 29.15802. SSIM .655054 -> .653044 and edge MAE 34.27352 -> 34.31708 regress. No production promotion. New [NEURAL_ANDROID_REFERENCE.md](NEURAL_ANDROID_REFERENCE.md) adds portable checkpoint and parity reference, not activation. Coverage and joint MFG training remain pending at preparation.
