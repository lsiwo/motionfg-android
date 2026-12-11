# MotionFG 2.0 — full-color linear-light warp candidate

Quality-first runtime improvement. The actual engine reconstruction shader was changed, not the legacy fallback shader or the Android capture format. No root dependency.

## Source evidence
GlVideo chooses GL_RGBA8 for SDR and GL_RGB10_A2 for HDR captured color; ordinary GL_LINEAR filtering mixes encoded numeric values. engine_reconstruct.frag previously used texture(source,uv).rgb for fractional source coordinates, then decoded for disagreement and fusion. This order darkens an SDR black/white midpoint and can substantially underestimate PQ luminance. Existing color.glsl already contains sRGB and ST2084/PQ transfer functions; no new external code or model.

## Independent design
Clamp pixel coordinate to actual texture extent, fetch four level-zero texels and decode each RGB triplet before bilinear interpolation; encode the interpolated result. Keep exact stored values on integer coordinates and all-equal neighborhoods. Bounds include 1x1 textures. Keep output format, reliability, phase policy, flow, occlusion logic, allocation bounds and nearest-frame fallback otherwise unchanged. The existing final fusion already blends in linear light. This corrects spatial resampling inside FG, not final display scaling or all temporal reconstruction stages.

## Validation
Host numerical/source guards: 100 fractional positions per transfer (four RGB fixtures x 25 coordinates), 300 channel comparisons, explicit known-linear convex-combination contract, sRGB/PQ roundtrip, integer/border/constant samples. These tests mirror shader mathematics but do not execute GLSL. Linear MAE here is a contract error, not actual image reconstruction error. PQ values are normalized to 10000 nits; no new HDR transfer/gamut or metadata support is claimed. Unknown true subpixel radiance and visibility remain open; bilinear interpolation may blur real edges. Extra fetches and transfer operations can increase GPU cost, deliberately deferred to optimization stage. Device/GPU testing required. Full-color spatial/temporal SR and native AA remain separate incomplete work.

Historical M4 baseline manifest untouched; current explicit patch digest updated, with rollback by reverting this commit. No main, release or tag change. CI pending.


## Phase-aware fusion and confidence-floor correction

Prior shader treated reliability as the entire blend weight, regardless of requested temporal phase. It also divided by max(total,1e-5), introducing source-A bias for small positive sums, even if the remaining evidence was from B. The correction retains existing conflict gating, then weights A by (1-t) and B by t; only directions with reliability >1e-5 and valid coordinates participate. Neither valid direction uses existing temporal-nearest real pixel fallback. A surviving direction after conflict gating has a strictly positive weighted sum (phase clamped to [.001,.999]); no denominator floor is needed. Exact source/constant encoded values preserved at degenerate fusion weights. Same policy applied to offline Java edge-reconstruction candidate; its fractional SDR warp also now decodes before mixing to align with the earlier GPU color correction. This changes that candidate's historical benchmark outputs; do not compare across revisions without labeling. It remains a host approximation, not shader parity.

Quality-first design decision: provisional confidence floor is a numerical guard, not a calibrated visibility threshold. Existing hard tie at t=.5 under strong conflict remains. Neither phase weighting nor confidence floor recovers truly hidden surfaces; may increase temporal-nearest fallback or reduce legitimate low-confidence motion. No claim of automatic scene-cut detection or actual Android MFG output-rate improvement. Tests include 2x/3x/4x phase values, valid/invalid directional combinations, low-confidence fallback, conflicting colors, exact constant/endpoint codes and 192 reciprocity cases away from tie. Java host self-tests cover actual reconstruction and linear warp. No runtime resource or scheduling change; original/fallback renderer untouched. New explicit runtime SHA256 updated. CI pending.
