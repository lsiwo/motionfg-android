# Motion FG 1.5.1 — overlay settings persistence and build/verification repair

A maintenance release for the 1.5.0 in-game panel. The GLES 3.0 engine, shader math, Native/Performance budgets, device-adaptive tiers and the stable source-frame fallback are unchanged.

## Fixed

- **In-game FPS-counter choice is persisted again.** `CaptureService.updateLiveSettings` wrote every live preference except `fps_counter`, so a counter change made from the in-game panel was lost on the next session and an unrelated later settings sync could revert it mid-session.
- **Panel diagnostics no longer depend on the floating counter.** The 1 Hz input/output meter was gated by the counter preference, so with the counter disabled the open panel showed `—` for INPUT and OUTPUT. An open panel now keeps the meter alive through an explicit `setPanelMetricsEnabled` switch, and closing the panel releases it again.
- **"Force VSync" survives EGL context recovery.** Recovery hardcoded swap interval 0 and ignored the persisted VSync choice; it now re-applies the configured swap mode through `updateSwapMode()`.
- **"Show original" is no longer overridden by capture visibility events.** A captured-content visibility round-trip or a resize settle resumed interpolation into the hidden comparison surface. The capture service now re-asserts the overlay's comparison hold after its own suspension update.
- **An external counter change reconciles an open panel.** `setCounterEnabled` refreshed the floating meter but left the panel switch showing the previous state.
- **The target-FPS heading hides with its grid.** In fixed-multiplier mode the panel showed an orphaned "Output FPS target" label above the next control.
- **Switch rollback keeps its protection.** After one failed apply, `Ui.switcher` installed a weaker replacement listener that no longer reverted the checked state; the same listener is now re-installed on every failure.
- **The draggable FPS counter has a real tap action.** `performClick()` was a no-op because the meter had no click listener; a tap now opens the quick panel and the window exposes an accessible label.

## Build and verification

- The Windows source suite now runs the same tests as Linux: `FramePacerMotionDemandSmokeTest`, `DeviceRenderBudgetMatrixSmokeTest`, `GlTextureAllocationLifecycleSmokeTest` and nine Python guards that were previously Linux-only, plus the capture-prompt guard that neither suite registered.
- Checkouts under a non-ASCII path work on Windows: `gradlew.bat` passes a project-relative wrapper classpath, `tools/verify.ps1` passes relative source paths to `javac`, Python runs in UTF-8 mode, and `android.overridePathCheck=true` is set because the app has no NDK/native build step.
- `:app:verifyBuildParity` also works from a non-ASCII Windows checkout: legacy resources are compiled in an ASCII temporary staging directory, and the Android JDK image, `javac`, `jar`, `d8`, `zipalign` and `apksigner` receive relative paths.
- The stale `Android13CapturePromptSourceSmokeTest` guard was aligned with the current API 34+/37 capture contract and registered in both suites.
- `gradle/gradle-daemon-jvm.properties` is no longer tracked; it pinned a JDK 25 daemon toolchain against the documented JDK 17 baseline.
- New regressions cover counter persistence, panel-metric independence, VSync restoration after context loss, comparison-hold re-assertion, target-label visibility, switch rollback and the version/resource parity of `app_release_version`.

## Documentation

- Corrected the supported baseline to Android 14 (API 34) in `docs/PORTABILITY.md`, `docs/BASELINE.md`, `CONTRIBUTING.md` and the website ticker.
- The website now describes the two shipping processing modes (Native/Performance) instead of the retired Quality/Balanced profiles.
- Refreshed stale version statements, broken documentation links, CI artifact names and the F-Droid draft metadata.

Android 14 (API 34)+, OpenGL ES 3.0, the universal non-root path and the Native/Performance modes are unchanged. No FPS, latency, thermal or power improvement is claimed: this release repairs settings persistence, overlay state coordination and the build/verification tooling.

Real-device validation should still cover the in-game counter toggle across sessions, panel metrics with the counter disabled, "Show original" while the captured app is backgrounded and foregrounded, forced VSync after a GPU context loss, and sustained rendering on POCO F4 GT and a device with a different GPU family.
