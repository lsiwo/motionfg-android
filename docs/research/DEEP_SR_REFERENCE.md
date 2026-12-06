# MotionFG deep residual SR v1

Independent quality-first experimental CPU model, not NVIDIA code, weights or architecture. Neural SR v1 training succeeded but lost to the analytical bounded projection. This candidate learns the residual relative to that projection rather than LR block mean.

## Design

2x grayscale spatial reconstruction only. Two 5x5 centered LR neighborhoods at dilation 1 and 2, four analytical subpixel residuals, 54 inputs. Bias-free 48/32 tanh hidden layers and four linear zero-mean outputs: 4256 trainable weights. Last layer initialized to zero to preserve the analytic baseline. Two variants: unprojected residual and re-projected residual. Zero-mean corrections preserve continuous box means before final clipping; re-projection restricts local bounds and can discard genuine detail. No guarantee that the trained result is better. No claims of perceptual or temporal reconstruction.

Seeded procedural training uses 24 original generated images with both box and blur-box degradation (3840 patches); validation uses 8 different seeds (1280 patches). Fixed 10 epochs and step-size schedule, no selection using the development or final comparison scenes. Loss is centered HR-minus-analytic-base residual MSE. All input features use only LR and analytic baseline; true HR enters training/evaluation only. Validation/seed splits share the procedural generator, so do not imply real-data generalization. Existing 12 analytic scenes/variants are now a development set because prior results influenced design; 8 unused procedural test seeds at larger geometry are reported separately. Total 120 comparisons (20 references x 2 degradations x 3 modes). No pretrained code/weights/datasets. Original v1 unchanged.

CI exports weights/hash, learning trace, MAE/RMSE/PSNR/global SSIM, edge and observation errors, PGM files. Self-tests include baseline identity at initialization, finite differences across all three layers, single-sample convergence, zero-mean, constant, box and checkpoint checks. Run `python3 tools/motionfg_deep_sr.py --self-test --out out/motionfg-deep-sr-v1`. Standard library only, Linux/Windows source suite hooks. Results pending. No APK integration, RGB, HDR, temporal input or true held-out game footage; further training architecture development remains necessary. Main unchanged.


## Verified results

Head 6c7011231d8f91502eabcba112d1c86363d1f047: push 47713925522 and PR 47713931618 both succeeded on Linux/Windows. Model SHA256 1fbee46c88b13600fa1a1f3212912983b3279370d04e5fa8f568b8a1831a4cc6. Train MSE 0.0034845060 -> 0.0031949510; validation MSE 0.0055882388 -> 0.0051614825. Projected deep model improves mean MAE on development box 14.3721 -> 14.2789, blur-box 17.7052 -> 17.3837, unseen procedural seeds box 8.6474 -> 8.2784 and blur-box 11.2499 -> 11.0329. Edge MAE regresses on both development degradations; mean PSNR regresses on development and unseen box. No broad quality acceptance or runtime promotion.

Next: [NEURAL_TEMPORAL_SR_REFERENCE.md](NEURAL_TEMPORAL_SR_REFERENCE.md), using accepted historical observations, separate model schema and measurement-objective guarded refinement.
