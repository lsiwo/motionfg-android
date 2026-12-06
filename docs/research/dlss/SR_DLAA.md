# DLSS Super Resolution and DLAA

Версия 0.1 · 2026-12-06

## SR — публичная функциональная модель
CONFIRMED: NVIDIA describes SR as producing higher-resolution output from lower-resolution input; current product material states that it samples multiple lower-resolution images and uses motion data and feedback from prior frames [S01].

CONFIRMED — Streamline integration contract: DLSS SR guide requires render-resolution input color, final-resolution output color, depth and motion vectors. The guide shows exposure as an additional resource and states that if exposure is not provided or auto-exposure is enabled, the auto-exposure path is used. Dynamic-resolution resources require correct per-resource extents [S03].

CONFIRMED — coordinate metadata: Streamline common constants specify matrix layout and separate jitter offset. Motion-vector scale maps application vector units into the normalized convention expected by Streamline; examples include {1,1} for normalized [-1,1] vectors and {1/renderWidth,1/renderHeight} for pixel-space vectors. Exact sign/direction must be read from the pinned guide and validated with a known-motion test [S03].

UNKNOWN-NOT-PUBLIC: internal neural tensor layout, hidden temporal buffers, exact feature extraction, network weights, training dataset and full reconstruction math.

## DLAA
CONFIRMED: NVIDIA describes DLAA as using the same SR technology for anti-aliasing at native resolution [S01]. It is not FG. Native resolution changes the render/output relationship; it does not turn the operation into frame interpolation.

## Integration checklist
- Bind color, depth and motion vectors from the same frame and viewport.
- Record render/output extents, pixel format, color space, HDR state and exposure mode.
- Record MV coordinate system, sign, units, scale, camera-motion inclusion and object-motion coverage.
- Record jitter in pixel units and whether MVs include jitter; do not bake jitter into camera matrices if API expects separate jitter.
- Set temporal reset on scene/camera discontinuities according to exact SDK semantics.
- Validate static camera, camera pan, moving object, animated/skinned object, disocclusion and camera cut independently.
- Keep requested feature state separate from actual active state and fallback reason.

## MotionFG transfer
MediaProjection can perform post-capture spatial/image-space enhancement. It cannot lower original game's render cost because it receives the already-rendered display image. It lacks true game depth, engine MVs, jitter, pre-tonemap HDR color and engine history. A screen-space estimator is an independent approximation, not DLSS input equivalence.

INFERRED: an image-space temporal reconstruction path may improve some cases but must use explicit confidence/reset/fallback and be evaluated against an unmodified GLES reference. Do not call it DLSS SR or DLAA.


## Quality-first independent spatial SR experiment (2026-12-07)

CONFIRMED — independent academic precedent: Irani and Peleg, Improving resolution by image registration (1991), describes an iterative reconstruction approach related to back-projection and relying on accurately known image shifts and imaging model: https://cris.huji.ac.il/en/publications/improving-resolution-by-image-registration/ . This is not a description of DLSS internals.

INFERRED: a spatial-only reconstruction can enforce an assumed low-resolution observation model before attempting multi-frame reconstruction. The new MotionFG reference uses a constrained projection of a Lanczos initialization, not the paper's multi-frame algorithm. Its input has no engine depth, temporal jitter, or motion vector buffers. See [SPATIAL_SR_REFERENCE.md](../SPATIAL_SR_REFERENCE.md) for precise objective and test limitations. No claim of actual lost-detail recovery, DLSS equivalence or GPU performance.


## Registered temporal reference v1

The quality-first temporal experiment uses explicitly supplied subpixel registration (integer shifts on the output grid), overlapping box observations, a spatial initialization and robust iterative residual back-projection. It deliberately separates known-jitter/translation input from estimated screen-space motion. No HR reference or true visibility mask is passed to the solver. Epoch/time reset and photometric rejection limit inappropriate reuse. See [TEMPORAL_SR_REFERENCE.md](../TEMPORAL_SR_REFERENCE.md). Known-registration results do not prove that MediaProjection supplies those shifts, that arbitrary scene motion is supported, or that DLSS uses this algorithm.


## Native temporal AA reference v1 (quality-first)

Independent native-resolution 1x temporal AA reference; no upscale/sharpen pass. Known integer background camera reprojection excluding subpixel jitter, bounded history, current-neighborhood history clipping and local discontinuity checks. Synthetic subpixel point samples compared with independently integrated 8x8 pixel-area references. Separate moving-layer case lacks per-object vectors on purpose; no analytic visibility mask supplied to solver. Reports temporal derivative error, edge error and revealed-region MAE, in addition to full-image metrics. See [TEMPORAL_AA_REFERENCE.md](../TEMPORAL_AA_REFERENCE.md). This is a controlled input-contract experiment, not NVIDIA DLAA, not evidence that MediaProjection exposes jitter, and not a production feature.


## RGB linear-light spatial warp (quality-first)

CONFIRMED from MotionFG source: GlVideo captured-color storage is ordinary GL_RGBA8 (SDR) or GL_RGB10_A2 (HDR), with GL_LINEAR sampling. The existing engine reconstruction decoded RGB only after hardware interpolation, so even though final source fusion was transfer-correct, intra-source fractional sampling was not. Independent change decodes all four contributing texels to linear-light sRGB or PQ/Rec.2020 working values before mixing and re-encodes the result. Integer-coordinate and constant-color paths preserve source code values. This is a color-domain correction in the existing GLES FG path, not proof of DLSS equivalence or an SR/AA RGB runtime integration. See [RGB_WARP_REFERENCE.md](../RGB_WARP_REFERENCE.md).


## Full-color registered temporal SR v1

Independent offline linear-light reconstruction of 8-bit sRGB or 10-bit PQ box observations, with shared vector residual influence and quantizer-aware local feasibility. See [RGB_TEMPORAL_SR_REFERENCE.md](../RGB_TEMPORAL_SR_REFERENCE.md). Known registration only, not a reconstruction of NVIDIA's private algorithms, training data or network. No claimed Android capture equivalence.
