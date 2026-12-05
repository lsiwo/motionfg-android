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
