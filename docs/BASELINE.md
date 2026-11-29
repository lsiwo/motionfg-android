# Source validation baseline

Baseline: Motion FG 1.1.1, versionCode 28, runtime M5.18  
Recorded: 2026-11-29

## Project configuration

- Minimum Android version: Android 13 / API 33.
- Renderer: OpenGL ES 3.0.
- Build system: Gradle Kotlin DSL with the checked-in Gradle Wrapper.
- Required build environment: JDK 17+, Android SDK Platform 37 and Android Build Tools 36.0.0.
- Debug build target: `:app:assembleDebug`.
- Host-side source/regression entry point: `./verify.sh`.

## Source-side verification

The cleanup validation checked source structure, Android XML/resources, string references, runtime SHA-256 pins, repository hygiene, shell syntax, Python syntax, Java scheduler/policy tests, rendering-state guards, and M4.14–M4.19 numerical regressions.

The aggregated `verify.sh` exceeded the 300-second execution ceiling in this environment. Remaining groups were run separately. This should not be described as a single successful full-suite run.

## Build and device-validation status

No fresh APK build is claimed: an Android SDK was not configured in the cleanup environment. No physical-device installation, real FPS/frame-time measurement, thermal run, Adreno/Mali comparison, or visual quality certification was performed.

Previous machine-specific SDK/JDK paths and old test assumptions are intentionally not retained here. Use environment variables and the current build guides rather than hard-coded workstation paths.
