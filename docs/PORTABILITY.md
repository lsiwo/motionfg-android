# Device compatibility and portability

## Supported baseline

- Android 14 (API 34) or newer (`minSdk = 34`).
- OpenGL ES 3.0 or newer, including a working external-image sampling path.
- A device GPU/driver capable of allocating the renderer's EGL, texture and framebuffer resources.
- Android Accessibility overlays and MediaProjection support.

The application does not use a vendor/SoC whitelist or a pre-capture hardware gate. Graphics capabilities are tested when a capture session starts; an unsupported EGL/GLES path is reported as a session error rather than silently replaced by a CPU renderer.

## Android-version differences

- Android 14 (API 34) and newer: uses the system user-choice capture picker. A new MediaProjection consent is requested for each session.
- Android 17 (API 37) and newer: the public source filter restricts that picker to a single application, so Motion FG's own presentation layer cannot be captured back into the input.
- Android 13 and newer: the app-language selector uses the platform per-app language API (the supported runtime baseline is Android 14+).
- Android 14 and newer: MediaProjection foreground-service permission and consent timing rules are enforced by the OS; the app declares the corresponding service type and permission.
- HDR output is capability-dependent. If the requested EGL color space is unavailable, the renderer falls back to a supported output mode or SDR.

## Build

The Gradle build uses JDK 17+, Android SDK Platform 37 and Android Build Tools 36.0.0. `compileSdk` does not raise the runtime minimum; the minimum installable API remains 34. See [`BUILDING.ru.md`](../BUILDING.ru.md) for Windows and Linux build commands.

## Important limitations

"Universal" cannot mean every Android phone: GLES 3.0, compatible external-image sampling, sufficient texture limits, and working EGL drivers are required by this GPU renderer. Vendor firmware can restrict accessibility overlays or screen capture. Test on Android 14 and newer devices and across GPU families before calling a build production-ready.

## Graphics backend

The runtime compositor uses OpenGL ES 3.0. The capture path consumes an Android `SurfaceTexture` external-OES stream; a native Vulkan renderer would require a separate hardware-buffer import and synchronization path. Vulkan/ANGLE evaluation is diagnostic only and does not change the production renderer. A future native Vulkan backend should be optional and benchmarked against GLES with matched device captures and an automatic GLES fallback.

## Frame-generation scope

Motion FG is not a neural/AI frame-generation model. It receives completed images through MediaProjection and estimates motion with a GPU optical-flow pipeline, validates forward/backward motion, applies scene-cut and occlusion guards, then reconstructs intermediate phases. Android MediaProjection does not provide in-game depth, engine motion vectors, camera matrices, or separate game/UI layers. Complex transparency, particles, blur, large disocclusions, scene cuts and rapidly changing HUD elements can therefore still produce artifacts.

The linear present pass is the default. The opt-in spatial filter uses GLES 3.0 `texelFetch` with three selectable budgets. Performance uses four central reads with smooth interpolation. Balanced uses up to eight reads along the stronger gradient. Quality uses up to twelve reads and blends the two cubic directions using the gradient magnitudes. It runs in the presentation draw for SDR when the image is enlarged and the GPU/thermal policy permits it. The direct legacy interpolation path and raw stage copy use their existing sampling. Compile or draw failure resolves to linear output. `spatialDraws` in the pipeline heartbeat counts successful CPU submissions through the spatial shader, so it is distinct from display scanout. Temporal and neural upscaling require separate implementations.

## Video codec fallback

Video export enumerates supported MediaCodec implementations, tries hardware-accelerated candidates first, and then attempts compatible software codecs when they support the requested input/output characteristics. Software codecs may be considerably slower and are not used by the live screen-capture renderer.
