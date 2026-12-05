# DLSS Ray Reconstruction

Версия 0.1 · 2026-12-06

## Purpose
CONFIRMED: NVIDIA positions Ray Reconstruction as an AI-based reconstruction technology for ray-traced scenes, replacing multiple hand-tuned denoisers and generating higher-quality pixels between sampled rays [S01]. RR is tied to ray-tracing renderer data and is not a generic post-filter for any screenshot.

## Public integration boundary
The Streamline DLSS-RR Programming Guide is the normative integration source for the selected SDK tag [S05]. It documents feature support checks, resource tagging, common per-frame constants, motion-vector scale and jitter requirements. The precise resource names, formats, extents and required/optional status must be extracted from the pinned v2.14.16 guide and corresponding headers before any engine plugin implementation.

The research dossier should distinguish:
- noisy ray-traced lighting/color inputs;
- depth and motion vectors;
- material/geometry guides such as albedo, normals and roughness where exposed by the selected RR contract;
- optional specialized guides (specular/transparency/SSS/DoF) only when exact guide/header confirms them;
- temporal state and reset semantics.

## What is not public
Do not infer network architecture, internal feature tensors, denoiser internals, training data or exact weights from the integration contract. A guide buffer being accepted does not reveal the full model's internal representation.

## MotionFG feasibility
CONFIRMED by input-boundary reasoning: MediaProjection delivers a flattened displayed image, not ray samples, material guides or renderer depth. Therefore it cannot provide an RR-equivalent input set.

INFERRED: any screen-space denoising applied by MotionFG must be described as a separate image enhancement filter, not Ray Reconstruction. An eventual engine-integration plugin would require a renderer that intentionally exports compatible ray-tracing guides and a separately validated algorithm.
