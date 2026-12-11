# Phase-aware HUD / particles diagnostics

2026-12-06. Gate 1 research-only addition. The existing analytic flow masks intentionally exclude composited layers; image metrics must still assess these difficult areas.

- HUD: fixed opaque overlay footprint. Particle masks: analytic circles at the actual generated-frame phase.
- Per-frame MAE/RMSE/max error for overlay, complement and inner overlay boundary. Boundary is a subset, not an additional disjoint class.
- Temporal metrics: union of the previous/current footprints, partitioned into persistent, entering and leaving pixels; background is the complement. This catches particle trails/disappearance and static HUD flicker.
- Perfect-reference and single-pixel corruption tests require nonempty masks, correct partition counts, zero perfect error, positive local error and zero unaffected-background error. Static HUD has no entering/leaving pixels; moving particles do.
- The masks are only used by evaluation. Candidate rendering is not supplied with the synthetic scene identity, masks or reference images.
- This measures grayscale screen-space compositing error, not true alpha reconstruction, perceptual ghosting, GPU latency or physical-device performance. Existing region_image_metrics and region_temporal_metrics remain source-flow-coordinate diagnostics.
