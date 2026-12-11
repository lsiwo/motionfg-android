# DLSS 5 — 3D-Guided Neural Rendering

Версия 0.1 · 2026-12-06

## Public description
CONFIRMED: NVIDIA ADLR page published 2026-09-01 describes DLSS 5 as a real-time generative rendering stage that complements conventional rendering. It describes a one-step pixel-space diffusion model. At inference it is conditioned on the current rendered frame, engine motion vectors, carried temporal state and artistic-direction values. During training, consistency supervision from renderer-derived scene attributes grounds generation in authored scene structure. The page says inference is causal and deterministic and trained for frame-to-frame temporal stability [S07].

DLSS 5 runs locally as a rendering stage inside existing game pipelines on GeForce RTX 50 Series GPUs according to the same source [S07].

## Explicit distinction
DLSS 5 generates final displayed appearance. It is not SR, DLAA, Frame Generation/MFG, Ray Reconstruction or a post-capture screenshot beautifier.

## Unknown / not publicly disclosed
UNKNOWN-NOT-PUBLIC: full network topology, exact model weights, training corpus, complete renderer attribute schema, full loss function, data curation, optimizer, deployment graph, internal tensor formats and all runtime scheduling details. Do not guess.

## MotionFG implication
MediaProjection does not provide engine motion vectors, renderer-derived scene attributes or authored 3D context described by the research page. Screenshot-only appearance enhancement would be a different research project and must not be called DLSS 5 or a port. No DLSS 5-inspired runtime implementation is authorized by this document; first complete the required evidence base and preserve current production behavior.


## Public integration evidence — Omniverse ovrtx 0.6.0 (2026-12-08)

CONFIRMED [S23]: this specific experimental integration uses rendered image, depth, motion and history. It is Windows/Blackwell-only, conditional on NGX capability and real-time path tracing with LDR output. When HDR and LDR are both requested, only LDR receives the effect. The documented control surface includes overall influence, global/local tone, local/skin structure, automatic masking, style and model preset. Preset and image-size changes rebuild the feature and invalidate history. Optional chained evaluations maintain separate histories and consume additional resources. These observations are about ovrtx 0.6.0, not a universal DLSS-NR binary interface.

Independent design implications: keep an appearance-enhancement stage distinct from reconstruction and frame interpolation. If later authorized by the project scope, use explicit strength=0 identity, bounded per-frame controls, independent history per stage, reset on stream/geometry/model/color-contract discontinuities, and original-frame fallback. A flattened capture cannot recover true geometry, artistic intent or physically correct materials. Never silently change appearance in the default FG/SR mode. The report PDF linked by S07 could not be retrieved during this inspection; no assertions from an unread PDF or third-party reverse engineering are accepted. No NR runtime or proprietary weights added.
