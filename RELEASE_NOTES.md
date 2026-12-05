# Motion FG 1.5.2 — Native engine quality envelope

This release raises the Native processing mode to the maximum useful quality envelope supported by the existing GLES 3.0 shaders. Performance keeps its previous bounded cost. Shader math, the two public modes, the Android 14 (API 34)+ baseline and the stable source-frame fallback are unchanged.

## Engine

- **Native now searches the full validated motion envelope.** The pyramid depth grows from three to five levels, base displacement from 48 to 64 pixels, the coarse/refinement radii from 4/2 to 8/4 and the photometric patch from 3x3 to 5x5. The full-resolution motion tile stays at 16 pixels: tile 8 would quadruple candidate work and make the measured deadline gate reject generated output on the reference device class.
- **One validated quality policy replaces scattered constants.** `EngineQualityPolicy` defines both profiles and checks pyramid depth, tile size, displacement, search radii, patch radius and consistency thresholds against the allocation planner and shader limits. `GlVideo` and `EngineGpuFramePipeline` now consume the same immutable settings for memory preflight, warm-up and realtime generation, so those paths cannot silently drift apart.
- **Performance is unchanged.** It keeps three pyramid levels, a 32-pixel motion tile, 32-pixel base displacement, 4/2 search radii and a 3x3 patch, preserving its published cost envelope and its role as the fallback for devices that cannot meet the Native deadline.
- **Five-level allocation is regression-tested.** At 1080p with a 16-pixel tile, the five-level Native pyramid fits the 32 MB reference GPU budget without degradation. The planner still degrades explicitly under a constrained budget and fails closed when even the reduced plan cannot fit.
- **Deadline gating is unchanged.** A larger search envelope can cost more GPU time. The existing measured-cost model still withholds synthetic frames when the mandatory stages miss the presentation deadline or the source is stale, so the visible result falls back to real source frames instead of presenting late output.

## Verification

- Added `EngineQualityPolicySmokeTest` for profile values, validation boundaries, the Native-versus-Performance cost separation and the production 1080p preflight.
- Added a five-level NATIVE case to `EngineGpuFrameMemoryPlanTest` and updated the pipeline/integration source contracts to require policy-driven settings.
- Registered the new Java tests in both Linux and Windows verification suites and recorded the changed runtime files in `POST-M4.28-RUNTIME-SHA256.txt`.
- Release gates remain: Linux and Windows suites, Android unit tests, lint, build parity, signed release APK and signing-certificate continuity with v1.3.0.

Android 14 (API 34)+, OpenGL ES 3.0, the universal non-root path and the Native/Performance modes are unchanged. This release does not claim a measured FPS, latency, thermal or power improvement. Because Native performs a wider search, generated-frame rate may be lower than 1.5.1 on devices that sit near the deadline; the source-frame fallback remains stable.

Real-device validation should cover sustained Native and Performance sessions on POCO F4 GT and a device with a different GPU family, generated-frame rate and image stability under large motion, deadline fallback behavior, thermal throttling and the transition between the two modes.
