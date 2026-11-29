# Initial baseline — Motion FG 1.1.1

This note is retained as historical project context. It describes an early baseline and is superseded by `docs/BASELINE.md`.

## Build system

- Gradle Kotlin DSL is the primary Android build system.
- The legacy `build.sh` path is retained for compatibility and build-parity checks.
- The build requires a locally configured Android SDK and JDK.

## Core components originally identified

1. `MotionEngine.java` — interpolation engine.
2. `GlVideo.java` — OpenGL video pipeline.
3. `CaptureService.java` — MediaProjection capture.
4. `MotionOverlay.java` — overlay rendering.
5. `FramePacer.java` — output timing.
6. `flow.frag` and `interpolate.frag` — motion estimation and reconstruction shaders.

The old references to experimental renderers and machine-specific SDK paths are not authoritative for the current runtime.
