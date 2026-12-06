# MotionFG native temporal AA v1

Owner-directed quality-first reference. This follows the public distinction between SR (larger output) and DLAA (native output anti-aliasing), not proprietary implementation details. Public contract: pinned Streamline DLSS guide in the source register. No NVIDIA code or weights.

## Independent algorithm
Input grayscale 8-bit point-sampled frames at the same native geometry, timestamps, explicit epoch, sampling phase, and integer current-to-previous background-camera offset (excluding jitter). This is an authorized/synthetic known-motion contract; MediaProjection does not provide true camera jitter or engine MVs. No high-resolution reference, object masks or layer geometry enters TemporalAA.process.

Compare current-only, unguarded bounded history accumulation, and guarded accumulation. Reproject prior mean and count by integer camera offset, reset outside valid extent or on epoch/time discontinuity; reject adjacent repeated jitter phases. At most eight effective samples (running mean until cap, then recursive weighting, not a sliding exact eight-sample buffer). Guarded path compares current and previous reprojected 3x3 neighborhood means with provisional spread-dependent threshold; clips prior mean to current neighborhood range with eight-code-value allowance, reduces weight if clipped. These heuristic rules can discard valid subpixel detail or fail to detect motion/occlusion; no claim of solved ghosting.

## Evaluation
40x28 pixels, five synthetic sequences, twelve frames each, three modes = 180 output images. Subpixel jitter from eight fixed phase positions; HR truth replaced by native pixel-area integration with independent 8x8 quadrature. Static slanted edge, fine lines, known camera pan, independently moving layer, declared scene cut. Measure per-frame MAE/RMSE/PSNR/global SSIM approximation/edge MAE, consecutive-frame temporal derivative error within epoch, newly revealed center-sample background MAE (evaluation mask only), reuse/rejection/clipping counts. No HDR, RGB, real captures, dense estimated motion or actual Android GPU measurements. Report all conditions and preserve current-only and unguarded controls.

Run `python3 tools/motionfg_temporal_aa.py --self-test --out out/motionfg-temporal-aa-v1`. Host source suites for Linux/Windows include deterministic self-tests for constant preservation, cap, reset/gap, integer reprojection sign and bounds, repeated phase, abrupt uniform discontinuity, and nontrivial accumulation. CI comparison artifacts pending. No runtime promotion before validation. Prior local feasibility v2 dedicated Linux evaluation/upload and Windows source/build checks passed, while full workflow was still in progress at experiment start.


## Verified grayscale results and RGB extension

Exact 5aa2e1ad57ad0b99c49ba567bf12d2b9e74638f9 passed both push 47707380733 and PR 47707385449 on Linux/Windows, including grayscale AA comparison and RGB warp source/numerical contract. Guarded grayscale MAE vs original: static edges 1.1584 vs 1.9905, fine lines 17.8683 vs 49.4191, camera pan 4.9204 vs 17.2167, moving layer 4.7509 vs 8.2963. Revealed-region MAE guarded 15.0730 vs unguarded 56.4298 vs original 12.8650; residual ghosting remains. Temporal fine-line derivative MAE 15.2537 vs original 56.1875. These synthetic known-motion results do not prove screen-space performance.

Next independent color reference: [RGB_TEMPORAL_AA_REFERENCE.md](RGB_TEMPORAL_AA_REFERENCE.md). Existing grayscale reference kept unchanged.
