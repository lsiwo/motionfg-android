# Source validation baseline

Baseline: Motion FG 1.5.2, versionCode 52
Recorded: 2026-12-05

## Project configuration

- Minimum Android version: Android 14 / API 34.
- Renderer: OpenGL ES 3.0 with the Native/Performance processing modes.
- Build system: Gradle Kotlin DSL with the checked-in Gradle Wrapper.
- Required build environment: JDK 17+, Android SDK Platform 37 and Android Build Tools 36.0.0.
- Debug build target: `:app:assembleDebug`.
- Host-side source/regression entry points: `./verify.sh` on Unix, `tools/verify.ps1` on Windows.

## Source-side verification

The 1.5.2 validation covers source structure, Android XML/resources, string references, runtime SHA-256 pins, repository hygiene, shell/Python syntax, Java scheduler/quality-policy tests, rendering-state guards and the M4 numerical regressions. The Windows suite runs the same Java and Python tests as Linux.

## Build and device-validation status

A debug APK builds successfully with the documented JDK 17 / SDK 37 / Build Tools 36.0.0 environment. Release signing, certificate continuity and the signed release APK are produced by the tag-triggered CI workflow.

No physical-device installation, real FPS/frame-time measurement, thermal run, Adreno/Mali comparison or visual-quality certification is claimed for 1.5.2. Use `docs/DEVICE-VALIDATION-RU.md` for the mandatory on-device checklist. The Native upgrade raises the search envelope, so real-device generated-frame rate and thermal behavior must be checked before claiming a measurable frame-rate benefit.

Previous machine-specific SDK/JDK paths and old test assumptions are intentionally not retained here. Use environment variables and the current build guides rather than hard-coded workstation paths.
