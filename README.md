# Motion FG for Android

<p align="center"><img src="docs/branding/motionfg-logo.svg" alt="Motion FG logo" width="112" /></p>

[![Android 14+](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/14) [![OpenGL ES 3.0](https://img.shields.io/badge/Graphics-OpenGL%20ES%203.0-6C8EBF)](https://www.khronos.org/opengles/) [![License](https://img.shields.io/github/license/lsiwo/motionfg-android)](LICENSE)

[Русский](README.ru.md) · [Website](https://lsiwo.github.io/motionfg-android/) · [Release notes](RELEASE_NOTES.md) · [Architecture](docs/ARCHITECTURE.md) · [Build guide](BUILDING.ru.md)

**Current version: 1.5.2** — an engine-quality release: Native now uses the full validated search envelope (five pyramid levels, 64-pixel base displacement, 8/4 search radii and a 5x5 photometric patch), while Performance keeps its bounded cost. Both profiles come from one validated policy, so warm-up, memory preflight and realtime generation cannot drift apart. The GLES 3.0 engine, stable source-frame fallback and the two public modes are unchanged. See the [1.5.2 release notes](release-notes/v1.5.2.en.md).

**Engine behavior:** enabled by default; users can switch it off in settings. Capability, memory and output-format checks run before activation. During warm-up or a missed deadline the app presents a genuine source frame; unsupported configurations and runtime faults return to the stable renderer.

Motion FG is an Android frame-interpolation project for game-screen capture and offline video export. It captures the composited image through Android `MediaProjection`, estimates motion with an OpenGL ES optical-flow pipeline, and renders intermediate phases. It is not a game-engine integration and does not receive engine depth buffers or motion vectors.

## Launch a game from Motion FG

On launcher builds, open **Game**, choose the frame-generation mode and optionally enable **Spatial upscaling**. Tap **Choose game and start** and select the game in Android's capture picker. First-time setup requires enabling the accessibility service that displays the processed frames over the game.

Select single-app capture on Android 14–16. On Android 17 the launcher limits the picker to that source. This rootless path supports games that permit app capture, and Android requests consent for every session. Protected surfaces can appear black.

Spatial upscaling runs on SDR when the capture buffer is smaller than the output, for example with a reduced capture in Performance mode. It processes finished game pixels and falls back to linear sampling when budget is limited. Neural FG/SR, DLAA, and Ray Reconstruction are unavailable in this build.

## Screenshots

The project UI is organized into four views. The screenshots below are the reference captures supplied for the 1.2 interface.

Screenshot assets are not yet present in the repository; the gallery will be enabled once the original image files are committed.



## Current processing modes

- **Native** — preserves the full capture size where the device budget allows and uses the denser motion-analysis path.
- **Performance** — reduces capture and motion-analysis cost for lower-end devices.

The device-aware budget can reduce either mode further when memory, GPU completion time, or thermal headroom is limited. If minimum motion buffers cannot be allocated, the app keeps presenting real source frames and reports degraded operation; that fallback is not frame generation.

Adaptive output targets are selectable from 15 to 240 FPS, but actual unique generated frames and visible presentation are bounded by source cadence, GPU capacity, thermal state, display refresh, and Android's compositor.

## Platform requirements and limitations

- Minimum Android version: **Android 14 (API 34)**. The 1.4.0 engine uses runtime capability checks rather than manufacturer/model allow-lists.
- Frame-generation renderer: **OpenGL ES 3.0**. Devices without GLES 3.0 cannot run the interpolation pipeline.
- Every screen-capture session requires the system `MediaProjection` consent flow. Select a single app on Android 14–16. On Android 17 the launcher enables only the app source.
- MediaProjection supplies the finished composited image. Fast camera movement, motion blur, particles, transparency, disocclusion and scene cuts can still produce interpolation artifacts.
- Motion FG is a classical optical-flow implementation, not NVIDIA DLSS or Lossless Scaling's trained frame-generation model. Equivalent image quality or latency is not claimed.

## Reference test device

**POCO F4 GT** is the first physical validation device, not a hardware requirement. The engine is designed to adapt to supported Android 14+ devices across manufacturers and GPU families; capability detection and a device test matrix—not model-name whitelists—govern feature selection.

## Runtime diagnostics and logs

The app writes structured lifecycle, capture, renderer, GPU-budget, thermal-budget, and frame-pacing messages to Android Logcat under the `MotionFG` tag. The renderer also emits a periodic profiler heartbeat while a session is active. These diagnostics are intended to help distinguish capture stalls, GPU completion pressure, swap backpressure, and thermal throttling; they do not include captured screen pixels.

Capture a focused log while reproducing an issue:

```bash
adb devices
./tools/capture-motionfg-logs.sh
```

On Windows PowerShell:

```powershell
.\\tools\\capture-motionfg-logs.ps1
```

Logs are saved locally under `logs/` and are intentionally excluded from Git. Share the generated `.log` file when reporting a problem. See [diagnostics guide](docs/LOGGING.md) for filters and a safe collection checklist.

## Build

Use JDK 17 or newer and install Android SDK Platform 37 plus Build Tools 36.0.0. The Gradle wrapper downloads the pinned Gradle distribution and dependencies when they are not cached.

**Windows PowerShell**

```powershell
.\gradlew.bat --no-daemon clean :app:assembleDebug
```

**Linux / macOS**

```bash
./gradlew --no-daemon clean :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Run the source and numerical regression suite with:

```bash
./verify.sh
```

On Windows, run `tools/verify.ps1` or `.\gradlew.bat :app:verifySource`. Build parity against the retained legacy Java UI is available through `:app:verifyBuildParity`; it requires the Android SDK and a working legacy toolchain. See [BUILD_MIGRATION.md](BUILD_MIGRATION.md) and [BUILD_TROUBLESHOOTING.md](BUILD_TROUBLESHOOTING.md).

For SDK setup and the full Windows workflow, see [BUILDING.ru.md](BUILDING.ru.md).

## Repository layout

- `app/java`, `app/kotlin` — production renderer, capture service, UI and video pipeline.
- `app/assets/shaders` — GLES 3.0 shaders.
- `app/res` — Android resources and manifest.
- `tests` — Java and Python smoke/regression tests; test code is not part of the production APK.
- `tools` — verification, profiling, SDK and legacy-build utilities.
- `legacy/java` — retained Java UI for build-parity checks only.
- `docs/features` — focused implementation notes; `docs/history` — historical milestones and reports.
- `website`, `.github`, `fdroid` — project website, CI and package metadata.

The source archive intentionally excludes generated APKs, Gradle/Kotlin caches, intermediate build files, local SDK paths, raw device captures and signing keys. A local legacy-build signing key is generated under the ignored `out/signing/` directory. Supply your own release signing identity through the documented `MOTION_FG_*` environment variables; never commit it.

The repository cleanup and packaging decisions are documented in [the source cleanup report](docs/CLEANUP-REPORT.ru.md).

## Validation status

The latest source-side validation summary and known gaps are recorded in [the M5.18 validation report](docs/history/reports/M5.18-VALIDATION-REPORT-RU.md) and [release status](RELEASE_STATUS.ru.md). Source tests do not replace Android builds, physical-device tests, matched Adreno/Mali image comparisons, or real FPS/latency/thermal measurements.
> **Appearance:** AMOLED and Light modes are shared by the main interface and in-game quick panel. Switching themes does not restart the active capture session.
