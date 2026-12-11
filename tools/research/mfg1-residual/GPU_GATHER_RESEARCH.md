# GPU-resident gather reconstruction (research)

The existing MFG1 4096-row bridge uses forward-splat features. It must not be
expanded to screen resolution by feeding inverse-gather features into its
weights. The repository already has a distinct gather-domain trainer
`tools/motionfg_pull_fusion.py`. This exporter specializes the exact existing
GLES reconstruction shader with that schema, after analytic visibility gating.

```sh
python3 tools/motionfg_pull_fusion.py --out out/pull-fusion
sha256sum out/pull-fusion/model.json
python3 tools/research/mfg1-residual/export_gather_shader.py \
  --model out/pull-fusion/model.json --sha256 <verified-digest> \
  --out out/gather-gles
```

The generated fragment uses the existing six textures, FP32 12→16→1 residual
and linear-light blend in one pass. No CPU readback or per-pixel feature buffer
is required. The source and color helpers are pinned to exact Git blobs.
The initial research contract admits only SDR grayscale samples, tile size 8,
radius/range 4, valid two-sided open prior; otherwise unchanged analytic
reconstruction. Explicit `--rgb-luma-research` adapts brightness features to
RGB with one shared fusion weight, not RGB-trained weights. Hard exclusions
remain hard; HDR remains analytic. The existing flow estimator differs from
the trainer's tiled SAD surrogate; matching feature layout alone is not model
qualification. A digest checks integrity, not training quality or approval.
No model downloaded or promoted, no APK or live renderer modification.

Next: compile the exported shader, compare against the gather reference with
identical textures/fields/masks, train/qualify on actual renderer observations
and compare quality and stage timing, then consider an opt-in runtime path
with unchanged analytic fallback and existing memory/deadline admission.
Full-resolution execution and model quality are not yet established.

## Executable research probe

The existing research-neural-fg CI job now trains the distinct gather model,
exports it and runs `probe_gather_shader.py` against system software GLES.
The probe exercises full-HD constant fields, matched textured 128x72 fields
and exact out-of-domain fallback. The output readback is diagnostic only;
no full-HD performance, Android execution or production approval is implied.

## Observed execution (a53e3cb)

Exact exported trained shader from artifact 16300358685 compiled and linked on
local Mesa GLES 3.2 llvmpipe. Full-HD constant SDR fixture returned code 139
in all RGB channels, exactly matching CPU calculation. See
`gather_fullhd_local_evidence.json` for hashes and scope. This was an independent
local diagnostic, not the complete CI probe (the latter failed before GL
initialization because libEGL.so.1 was absent). The normal research job now
installs Mesa EGL dependencies explicitly. Held-out synthetic MAE and SSIM
slightly regressed despite tiny RMSE improvement; no production promotion.

## Shader observation learning

`train_gather_observations.py` derives an offline three-plane feature output
from the exact strict gather shader. The existing diagnostic context captures
FP32 observations only for admitted two-sided grayscale samples, trains a
separate checkpoint with validation-only epoch selection, and exports held-out
sample metrics. It still uses surrogate tile fields; it is not live motion
estimator training, full-frame quality evidence or deployment approval. The
normal shader contains no feature readback. Runtime remains analytic.

## Matched renderer shader fields

The optional observation training stage now also produces a separate checkpoint
from pinned GLES luma, bidirectional flow and consistency shaders using R8,
RGBA16F and RGBA8 targets, respectively. Single-level SAD tile 8/range 4/patch 1
is a bounded diagnostic configuration, not the live Android owner's default
multilevel configuration. Field readback is offline only. Both surrogate and
renderer-field reports retain distinct provenance; neither is approved.

## Full-frame selection

`qualify_gather_frames.py` renders the exact renderer-field checkpoint and
analytic baseline on matched fields for all three intermediate phases,
measuring complete frames, edges and adjacent temporal derivatives including
the final real-frame anchor. Validation and new evaluation seeds must pass the
existing neural-strength research policy, otherwise the exported selected
shader is byte-for-byte analytic. This is an offline artifact decision, not a
new release gate or an automatic runtime/Alpha promotion. Training and
qualification are still restricted to synthetic grayscale SDR.

## Separate RGB-supervised gather candidate

The grayscale renderer-field candidate was rejected on whole frames (exact
1e15e71 research-neural-fg job 148479317676, KEEP_ANALYTIC). The new RGB
training path uses `motionfg-pull-fusion-rgb-sdr-v1`, a channel-difference
feature and joint linear RGB supervision of a single common blend weight.
Five offline observation planes include the actual warped RGB colors. Eight
existing synthetic RGB scene families and disjoint seeds supply labels;
no live game inputs, HDR, default multilevel motion or production approval.
`build_rgb` accepts only the new schema, while the existing grayscale and
explicit luminance-adaptation exporter retain their original contract.

## RGB full-frame qualification

The prepared `qualify_gather_rgb.py` module is now invoked after RGB training.
It checks exact checkpoint provenance and compares the candidate against the
analytic baseline on identical renderer fields, all color channels, edges,
linear-light temporal derivatives and the final real-frame anchor. The
existing research policy and a fresh disjoint seed split determine an offline
shader selection only; a failed comparison keeps the analytic shader.
Execution and benefit are not yet established. No runtime or Alpha approval.

## RGB observation support fixtures

Run 48355080760 (b0217f6) failed in RGB collection with `Empty RGB split: train`.
The original eight scene families and all original seed identities remain.
Two independent textured translation families add bounded integer endpoint
motion and small color variation; they do not supply motion to inference.
Admission/sample counts are emitted per family before an empty split fails.
Existing guards and thresholds are unchanged, and the original eight scenes
must pass the full-frame research comparison separately. These are synthetic
support fixtures, not a fix proven by execution or a deployment approval.

## Learned RGB motion field research

Exact 57922b2 CI succeeded, but the SAD-field RGB model affected only eight
pixels and was rejected; the original eight families had zero admitted
observations. The new isolated experiment uses the existing pinned MFM1
motion checkpoint and RGB learned matching mode 2 on single-level fields,
without altering visibility or consistency limits. Separate field provenance
binds training and whole-frame replay. Empty splits in this additional
experiment emit a negative evidence report, never a checkpoint or approval.
The original SAD path and its checks remain mandatory. No deployment claim.

## Pair-stable adaptive field selector

`adaptive_gather_fields.py` chooses the entire SAD or MFM1 bidirectional
field pair using only endpoint RGB patch costs, support and existing
consistency evidence. Both directions must pass a fixed conservative support
requirement and the existing boundary-guard cost improvement threshold.
One choice covers all intermediate phases, retaining the chosen field's masks.
The offline replay reuses the same-run SAD full-frame baseline and existing
research quality comparison; previously evaluated seeds are regression data,
not blind validation of the new architecture. No live path or approval.

## Single-search RGB photometric candidate

The adaptive selector retained SAD (1/20 learned pairs; evaluation gain
16.089%, insufficient overall qualification). `rgb_photometric_flow.py`
constructs a separate single-search RGB rank from the pinned flow shader,
without MFM1 weights. It retains existing valid support, RGB variance,
confidence, subpixel and consistency logic. Compare analytic reconstruction
against the existing SAD control with identical sequence metrics and policy.
No runtime asset replacement or model admission. Not yet executed.
