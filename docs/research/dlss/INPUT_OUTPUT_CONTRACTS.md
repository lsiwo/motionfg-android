# DLSS Input / Output Contracts

Версия 0.1 · 2026-12-06. Сводка; точные поля закреплять за tag/version.

| Feature | Inputs | Temporal / synchronization contract | Output | MediaProjection availability |
|---|---|---|---|---|
| SR | Render-resolution color, depth, motion vectors, final-resolution output; per-frame camera constants/jitter; exposure or auto-exposure; correct extents | Same frame token/viewport; vector units and scale; reset on discontinuity; resource lifetime per guide | Reconstructed high-resolution color | Flattened color only; no true depth/MVs/jitter/exposure |
| DLAA | SR-family input set at native output resolution | Same SR temporal and reset semantics | Native-resolution anti-aliased image | Independent image-space AA only |
| FG | Backbuffer/color, depth, dense camera + object MVs; optional/guide-dependent HUD-less and UI buffers | Frame index must match present; tagged resources valid through declared lifetime; pacing and swapchain integration | One or more generated display frames | Image-space interpolation approximation; no engine buffers or true UI layers |
| MFG | FG resources + generated-frame count/capability state | Hardware/driver/display and frame-pacing constraints | Multiple generated frames | Only own tested multipliers; no NVIDIA 6× promise |
| Dynamic MFG | FG resources + supported dynamic options/target and state | Supported limiter/VSync/VRR configuration and runtime state | Adaptive generated-frame count | Independent deadline policy only |
| RR | Noisy RT color; diffuse/specular albedo; normalized normals; linear roughness; dense MVs; linear or hardware depth; specular MVs or (instead) specular hit distance + matrices; optional transparency and pre-transparency color guides | Input-resolution guides; linear non-sRGB albedo; normals RGB_F16/F32; MVs RG16F/RG32F; matching depth/MV scene state; packed normal/roughness mode must match | Reconstructed RT image | No ray/material/depth guides |
| Reflex | Renderer CPU/GPU scheduling, frame token, sleep point and latency markers | Markers correspond to real events; scheduling occurs in game render loop | Lower queueing/latency where supported; measurement data | Controls only MotionFG's own queue |
| DLSS 5 | Current rendered frame, engine MVs, carried temporal state, artistic-direction values; renderer-derived scene attributes for consistency supervision in training | Causal, deterministic inference; trained for frame-to-frame stability | Final displayed appearance | Missing engine-side conditioning |

## Contract fields to record per resource
Name/type; format; resolution/extent; color space and transfer function; HDR/pre/post-tonemap; coordinate space; vector direction/sign/units/scale; jitter units and inclusion; timestamp/frame token; resource lifetime/fence; reset/cut state; required/optional status; source guide/tag/section.

## Important caveats
- Streamline SR public guide states required depth, motion vectors, render-resolution input color and final-resolution output color; exposure handling is option-dependent [S03].
- Streamline common constants normalize motion-vector units and keep jitter separate from camera matrices [S03].
- DLSS-G has a renderer/present integration contract, not just an image pair [S04].
- RR v2.14.16 section 4.1 explicitly lists Albedo, SpecularAlbedo, NormalRoughness/Normals, Roughness, ScalingInputColor, MotionVectors, LinearDepth/Depth, SpecularMotionVectors or SpecularHitDistance, and optional TransparencyLayer/Opacity and ColorBeforeTransparency [S05].
- DLSS 5 inference/training inputs above are only the published summary [S07].
