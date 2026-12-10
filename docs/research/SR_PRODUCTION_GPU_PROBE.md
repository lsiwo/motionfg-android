# Production SR shader GPU probe

## Purpose

Validate the actual SDR spatial-SR shader assets used by GlVideo, rather than treating an independently assembled reference shader as proof of production shader behavior.

## Scope

- Load the production color.glsl functions and the exact assets engine_sr_block.frag, engine_sr_resolve.frag, engine_sr_scene.frag, and engine_sr_temporal.frag.
- Link all four assets in an isolated GLES 3.0 context.
- Execute the production block and resolve passes at scale ×2 on 15 synthetic sRGB cases: five source geometries (1×1, 5×3, 7×5, 16×12, 31×19) × three deterministic RGB patterns.
- Decode input sRGB to linear RGB, evaluate EngineSpatialSrReference, encode the reference result back to sRGB, and compare the GPU readback. The acceptance guard is at most one 8-bit code value per RGB channel; alpha must remain 255.
- The probe is test-only, offscreen, and does not change GlVideo, capture, overlay, frame pacing, or production renderer defaults.

## Explicit limitations

- engine_sr_scene.frag and engine_sr_temporal.frag are linked but not executed by this first probe.
- The probe uses synthetic sRGB inputs and a software GLES emulator. It does not test MediaProjection, live presentation, temporal history admission, real game content, Adreno performance, energy, thermals, or release stability.
- A passing result validates only the tested spatial shader assets and fixtures. It does not qualify SR for Alpha or release.

## Next step

Add a separate offscreen test that executes the production temporal shader with exact adjacent-frame motion, scene-cut, invalid-confidence, out-of-bounds, stale-history, and reset fixtures. Physical POCO F4 GT/Adreno qualification remains mandatory before any device-performance or release claim.
