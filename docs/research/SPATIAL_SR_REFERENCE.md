# MotionFG 2.0 quality-first spatial reconstruction reference v1

Owner-directed quality-first order. Existing Native GLES correlation candidate 29ba84920c1336a2c4c1d2220c2b0bce8e0d7a8c passed Linux and Windows push 47701787946 and PR 47701792173. This does not certify actual shader output/device timing.

## Public evidence and independent design

CONFIRMED: Streamline SR public guide requires low-resolution color, output color, depth and motion vectors, with exposure/camera metadata. Source: https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS.md . The captured screen has no genuine game depth/MVs/jitter. No closed model or weights are known or used.

CONFIRMED: Irani and Peleg, *Improving resolution by image registration*, 1991, describes resolution enhancement from registered image sequences with a known imaging model, related to back-projection. Source (abstract): https://cris.huji.ac.il/en/publications/improving-resolution-by-image-registration/ .

INFERRED / implemented independently: use a single-frame constrained least-squares projection of Lanczos-3 onto observed LR block means and a local LR intensity interval. This is a simple box-model projection, not the multi-frame paper algorithm, not a neural model and not NVIDIA DLSS. Pixel centers are aligned via (out+0.5)/scale-0.5. For each non-overlapping HR block, minimize squared distance to initialization subject to mean equaling the LR sample and a bound from the neighboring 3x3 LR samples. Solve using monotone bisection on the common additive shift, then round to 8-bit. Exact continuous mean is feasible because the LR sample is in its local interval; quantization can introduce at most a half-code-value discrepancy before LR rounding. Local bounds reduce invented contrast but may erase legitimate detail; no quality superiority is assumed.

## Test protocol

Six analytic scenes (slanted edge, fine lines, glyph strokes, radial pattern, textured and smooth), two fixed phase variants, 2x/3x/4x, two degradation models: box and blur+box. 72 distinct input/reference cases, 360 candidate images across five methods. HR is evaluation-only. Explicit mismatch case (blur+box) tests sensitivity to assumed box model. Methods: nearest, bilinear, Catmull-Rom bicubic, Lanczos-3 and bounded projection. Report MAE, RMSE, average finite per-image PSNR, global SSIM approximation, edge MAE, box observation residual and local range violations. Report by scale/degradation with hashes and per-scene values. No metric is asserted to be semantic text readability. Two variants are controlled synthetic cases, not real-world held-out validation. Code-value grayscale only; RGB/linear light/HDR, native AA, temporal multi-frame SR and real captured footage remain open.

Run `python3 tools/motionfg_spatial_sr.py --self-test --out out/motionfg-spatial-sr-v1`. Standard library only, host tests on Linux and Windows; research CI exports PGM outputs and report.json. Current commit CI pending; no numerical improvement claim before results. Production shader and stable main unchanged. Next quality step: independent motion-registered temporal SR with validity and reset, then RGB/HDR and natural-scene evaluation. Optimize after quality reference is established.
