# DLSS Ray Reconstruction

Версия 0.1 · 2026-12-06

## Purpose
CONFIRMED: NVIDIA positions Ray Reconstruction as an AI-based reconstruction technology for ray-traced scenes, replacing multiple hand-tuned denoisers and generating higher-quality pixels between sampled rays [S01]. RR is tied to ray-tracing renderer data and is not a generic post-filter for any screenshot.

## Public integration boundary
The Streamline DLSS-RR Programming Guide is the normative integration source for the selected SDK tag [S05]. It documents feature support checks, resource tagging, common per-frame constants, motion-vector scale and jitter requirements. 

The research dossier should distinguish:
- noisy ray-traced lighting/color inputs;
- depth and motion vectors;
- material/geometry guides such as albedo, normals and roughness where exposed by the selected RR contract;
- optional specialized guides (specular/transparency/SSS/DoF) only when exact guide/header confirms them;
- temporal state and reset semantics.

## Exact public buffer contract — Streamline v2.14.16, section 4.1

The pinned guide lists these resources [S05]:

| Resource | Tag | Public requirement |
|---|---|---|
| Diffuse albedo | kBufferTypeAlbedo | Standard 3-channel input-resolution format; linear, not sRGB |
| Specular albedo | kBufferTypeSpecularAlbedo | Standard 3-channel input-resolution format; linear, not sRGB |
| Normals | kBufferTypeNormals or kBufferTypeNormalRoughness | Normalized view-space or world-space; RGB_F16 or RGB_F32 at input resolution |
| Roughness | kBufferTypeRoughness or kBufferTypeNormalRoughness | Linear; standalone single-channel encouraged, or packed into normal alpha when normalRoughnessMode=ePacked |
| Noisy RT color | kBufferTypeScalingInputColor | Standard 3-channel input-resolution format |
| Motion vectors | kBufferTypeMotionVectors | Dense camera + dynamic-object field; RG16_FLOAT or RG32_FLOAT at input resolution |
| Depth | kBufferTypeLinearDepth or kBufferTypeDepth | Same depth data used to generate MVs; view-space linear or hardware depth; one-channel/depth-stencil at input resolution |
| Specular motion vectors | kBufferTypeSpecularMotionVectors | Dense reflected-geometry motion vectors; RG16_FLOAT or RG32_FLOAT at input resolution |
| Specular hit distance | kBufferTypeSpecularHitDistance | World-space ray-origin-to-hit distance; only needed if specular MVs are not supplied; requires world/view and view/clip matrices |
| Transparency overlay (optional) | kBufferTypeTransparencyLayer / kBufferTypeTransparencyLayerOpacity | Premultiplied RGBA with alpha blend factor, or separate 3-channel color and opacity inputs |
| Color before transparency (optional) | kBufferTypeColorBeforeTransparency | Snapshot of noisy color before transparency; same format as noisy color input |

The guide also requires the normal/roughness packing mode to match the supplied resources. These public tags and formats describe the renderer integration boundary, not the model's internal tensors. Do not generalize this list to other SDK versions without rechecking the guide and headers.

## What is not public
Do not infer network architecture, internal feature tensors, denoiser internals, training data or exact weights from the integration contract. A guide buffer being accepted does not reveal the full model's internal representation.

## MotionFG feasibility
CONFIRMED by input-boundary reasoning: MediaProjection delivers a flattened displayed image, not ray samples, material guides or renderer depth. Therefore it cannot provide an RR-equivalent input set.

INFERRED: any screen-space denoising applied by MotionFG must be described as a separate image enhancement filter, not Ray Reconstruction. An eventual engine-integration plugin would require a renderer that intentionally exports compatible ray-tracing guides and a separately validated algorithm.
