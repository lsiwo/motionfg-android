# Learning Checks

Версия 0.1 · 2026-12-06

The agent must answer each question with a source and evidence label. Passing this written check does not substitute for code tests or hardware validation.

1. SR vs sharpening? SR reconstructs higher-resolution output from lower-resolution render input and temporal/geometry data; sharpening modifies local contrast/detail and cannot restore missing scene samples. [S01][S03] — CONFIRMED.
2. Why is DLAA not FG? DLAA is native-resolution anti-aliasing using SR technology; FG synthesizes intermediate display frames. [S01] — CONFIRMED.
3. What does public SR contract require? Render-resolution input color, final-resolution output, depth and motion vectors; frame constants/jitter and optional exposure follow exact guide. [S03] — CONFIRMED.
4. Why is screen-space optical flow not game motion vectors? It is inferred from already composited image changes and lacks object transforms, true depth and renderer motion for hidden/occluded surfaces. [S04][S10][S11] — INFERRED.
5. Why does FG use depth and HUD/UI resources? Depth/MVs help describe scene motion; separate HUD-less/UI resources allow UI recomposition instead of treating all pixels as world geometry. [S04] — CONFIRMED.
6. MFG vs FG? MFG generates multiple synthetic frames per rendered frame; supported count depends on hardware/configuration. [S01][S04] — CONFIRMED.
7. What does 6× mean? Up to five generated frames for one rendered frame on supported RTX 50/RTX PRO Blackwell configurations; not six engine-rendered frames and not MotionFG capability. [S01] — CONFIRMED.
8. Why does RR need ray guides? It is designed for ray-traced scene reconstruction/denoising, not arbitrary flattened image enhancement. [S01][S05] — CONFIRMED at product/integration boundary.
9. Reflex vs interpolation? Reflex is CPU/GPU scheduling and latency instrumentation, not image synthesis. [S06][S09] — CONFIRMED.
10. Why is DLSS 5 not FG? It generates final appearance as a renderer stage; it is not described as intermediate frame insertion. [S07] — CONFIRMED.
11. What does MediaProjection lose? It provides flattened captured pixels and capture lifecycle metadata, not internal game depth/MVs/jitter/material guides. [S10][S11] plus product-path boundary — INFERRED.
12. What is disclosed about DLSS 5 consistency supervision? Training uses consistency supervision from renderer-derived scene attributes; exact attributes, dataset, weights and full training pipeline remain undisclosed in cited public page. [S07] — CONFIRMED / UNKNOWN-NOT-PUBLIC.
13. What does RAFT provide? A learned optical-flow estimator based on all-pairs correlation volumes and recurrent flow updates; it is not a frame-generation/presentation system. [S15] — CONFIRMED.
14. What does RIFE provide? End-to-end intermediate-flow estimation with temporal encoding for arbitrary timestep interpolation; it is a separate VFI method, not DLSS. [S16] — CONFIRMED.
15. What problem does Softmax Splatting address? Many-to-one forward-warp collisions using softmax importance, followed by synthesis. [S17] — CONFIRMED.
16. What does DAIN add? Depth-aware flow projection to improve foreground/background handling under occlusion; it requires depth cues unavailable in flattened MediaProjection. [S18] — CONFIRMED / INFERRED.

## Status

Agent self-check: 16/16 written answers reviewed against the cited primary sources on 2026-12-06; expected answers carry explicit CONFIRMED / INFERRED / UNKNOWN-NOT-PUBLIC labels. This is a source-backed self-check, not an independent reviewer sign-off. Independent reviewer check remains open. Automated scoring is optional tooling and is not represented as a requirement already satisfied. No RTX observation or physical Android-device test is implied by passing this document review.
