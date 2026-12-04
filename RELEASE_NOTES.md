# Motion FG 1.4.9 — render-fence pacing optimization

- Remove the duplicate 1–2 ms Handler retry loop while the GPU owns the next render slot.
- Resume the frame scheduler from the shared non-blocking completion poll once that slot becomes reusable.
- Keep the 2–4 ms bounded fence-poll cadence, GLES 3.0 path, quality modes and stable fallback unchanged.
- No real-device FPS, latency or thermal uplift is claimed without handset measurements.

See the [complete English 1.4.9 notes](release-notes/v1.4.9.en.md) and [Russian notes](release-notes/v1.4.9.ru.md).

---

# Motion FG 1.4.0 — custom GPU frame-generation engine

- Make the custom OpenGL ES 3.0 backend the default on supported Android 14+ devices.
- Run GPU luma pyramids, bidirectional coarse-to-fine optical flow, forward/backward consistency maps and phase-aware reconstruction.
- Preflight GPU memory and framebuffer formats, warm up timing without blocking, and reject stale/late synthetic output.
- Keep the stable 1.3.0 renderer as automatic fallback; show real source frames while the 1.4 pipeline warms up or misses a deadline.
- Enable the engine by default for new installs and upgrades unless the user explicitly opted out. The setting remains available.
- Maintainer-confirmed device-test cycle completed before release. No unmeasured FPS multiplier or DLSS-equivalence claim is made.

See the [complete English 1.4.0 notes](release-notes/v1.4.0.en.md) and [Russian notes](release-notes/v1.4.0.ru.md).

---

# Motion FG 1.3.0 — adaptive low-FPS motion reconstruction and frame pacing

- Extend FAST optical-flow search with a bounded outer-ring rescue, gated by boundary evidence and residual motion score.
- Detect sustained EGL swap backpressure earlier and switch to display-paced staging with hysteretic recovery.
- Add a persistent, live VSync control in the main UI and in-game panel. Default off requests EGL swap interval 0; enabling requests interval 1.
- Add separate telemetry for VSync dispatch, VSync period and successful presentation intervals, alongside per-pass CPU submission timings.
- Preserve Native and Performance profiles, Android 13+ support and fresh-source-frame fallback when reconstruction cannot complete in time.
- The compositor still controls final scanout; device drivers may reject EGL swap-interval requests.
- The engine uses MediaProjection-composited frames and classic optical flow; it does not receive game motion vectors/depth and is not an NVIDIA DLSS implementation.

See the [complete English 1.3.0 notes](release-notes/v1.3.0.en.md) and [Russian 1.3.0 notes](release-notes/v1.3.0.ru.md).

**Validation:** Linux and Windows CI, Android tests, lint, build parity and runtime integrity must pass on the final release candidate. CI does not replace physical-device testing. No numerical FPS or latency uplift is claimed without matched POCO F4 GT measurements.

---

# Motion FG 1.2.2 — Liquid Glass UI and Android system-bar compatibility

## Interface and usability
- Rebuild the app's visual system around a Material You palette with translucent, layered surfaces, soft borders and reduced visual clutter.
- Add two persistent appearance modes: AMOLED (true black background) and Light.
- Simplify the in-app appearance controls and expose the theme selector in the main settings area.
- Update the application mark, adaptive launcher icon and monochrome launcher icon to communicate frame generation through layered display frames and a motion bolt.
- Keep the existing Native and Performance processing profiles and video export workflow.

## Game screen and Android system UI
- Stop forcing immersive mode in the game/demo screen. Android status and navigation bars remain available while the game output is displayed.
- Respect status-bar and navigation-bar insets for the top controls and bottom generation panel, so controls do not sit underneath system UI.
- Preserve the existing SurfaceView / MotionEngine attach-detach lifecycle and keep the rendering pipeline suspended while the Activity is in the background.

## Compatibility and validation
- Minimum Android version remains Android 13 (API 33).
- Version: 1.2.2, versionCode 37.
- **Reference handset: POCO F4 GT.** Physical-device testing and performance profiling are conducted on this device; Linux/Windows CI remains a separate source/build validation layer.
- CI and source tests do not establish that every OEM shade gesture, navigation mode, or overlay interaction behaves identically. Confirm the system shade, gesture navigation, three-button navigation, touch passthrough and in-game settings panel on the POCO F4 GT before public release.
- The glass appearance uses translucent Compose surfaces and gradients; it does not claim a hardware backdrop-blur effect.

---

# Motion FG 1.2.1 — source-bounded pacing and stale input-queue shedding

- Keep the adaptive content clock anchored to the latest genuine capture while no valid source pair is available. The scheduler no longer advances beyond available input content during a capture gap.
- Detect source frames that have waited in the engine/render queue longer than the larger of three output periods or half the estimated source cadence. Promote such frames as genuine images rather than spending GPU time on an optical-flow pass whose result is already stale.
- Fresh frame pairs continue through the existing bidirectional, confidence-aware motion reconstruction and normal adaptive phase progression.
- Expand jitter regression coverage to 165 source/target combinations, including 8–45 FPS input and 15–45 FPS output; add a deterministic stale-queue test.
- Preserve Native/Performance processing profiles and existing resolution/quality budgets; no unmeasured shader or capture-scale reductions are introduced.

**Test device:** all physical-device testing and performance profiling are conducted on **POCO F4 GT**. Automated tests and Linux/Windows CI are supplementary and do not reproduce the phone's real game load. Compare the same scene on 1.2.0 and 1.2.1 at low source FPS and check GPU load, missed deadlines and device temperature. No universal stutter elimination or FPS/latency uplift is claimed before physical-device measurement.
---

# Motion FG 1.2.0

Liquid Glass-inspired interface refresh, draggable FPS counter, Android System UI coexistence, display-vsync adaptive pacing with drift-free timeline commits, adaptive EGL swap-backpressure scheduling, and expanded Native/Performance stability and regression coverage. No measured FPS uplift or latency reduction is claimed before target-device profiling. Adaptive scheduling is aligned to Choreographer frame callbacks; transient Android System UI hides only generated pixels and never pauses capture.

---

# Motion FG 1.1.7

- Fix the Android 13 (API 33) output-resize path. The previous implementation reflected `Surface.setBuffersGeometry()`, which is not present in the Android 13 `android.view.Surface` API. The failed call caused the output surface to be marked unsafe and kept the presentation host at 1×1.
- Resize the app-owned EGL child layer exclusively through the public `SurfaceControl.Transaction.setBufferSize()` API. Keep `SKIP_SCREENSHOT` applied to that child so its generated frames do not feed back into full-display MediaProjection.
- Add regression checks that reject the missing `Surface.setBuffersGeometry()` reflection and require the supported buffer-size transaction.
- Preserve the secure-layer fix from 1.1.6 and the Android 14+ app-window capture path.

**Validation limit:** CI can confirm compilation, source regressions, lint and parity. The hidden `SKIP_SCREENSHOT` runtime behavior still needs validation on the target Android 13 device.

---

# Motion FG 1.1.6 — Android 13 black capture correction

- Remove `FLAG_SECURE` from the always-visible quick-settings bubble and from the in-game settings panel. Android 13 uses full-display MediaProjection; secure overlay layers can be blanked by screen capture and can cause capture denial/black output on affected implementations.
- Add Android 13 output-layer exclusion using SurfaceFlinger's `SKIP_SCREENSHOT` flag on the Motion FG output SurfaceView. The source game remains in the mirrored display while the generated output is shown only on the physical display.
- Apply the exclusion as soon as the SurfaceView is created and again after surface changes.
- Fail closed on OEM builds that block the hidden SurfaceControl transaction: keep the output SurfaceView at 1×1 and show a clear warning instead of feeding the output back into input.
- Android 14+ continues using the system app-window chooser; Android 17 retains app-only source filtering.

**Important validation limit:** Linux/Windows CI can verify compilation and source regressions, but cannot verify SurfaceFlinger behavior on every Android 13 OEM. The exclusion bridge uses a hidden Android framework method and is runtime-detected; physical-device validation remains necessary.

---

# Motion FG 1.1.5 — app-window capture freeze fix

- Prevent false app-hidden notifications from suspending the renderer while the selected game remains the foreground application underneath Motion FG's accessibility overlay.
- Keep capture and EGL surfaces attached for a matching foreground package; suspend only after the user actually leaves the selected app.
- Add foreground-package and visibility-decision diagnostics plus focused source regression checks.
- Retain the existing Android 13 and Android 14–17 capture-source behavior.

CI and signed-APK verification are required before publication. No physical-device test is claimed.

---

# Motion FG 1.1.4 — capture source and black-output correction

- Do not expand the fullscreen presentation SurfaceView merely because EGL swaps successfully. The source stream must first produce a verified non-black frame.
- Add source readiness and black/probe state to the renderer heartbeat.
- Android 17 (API 37) now offers app-window projection only; display-wide capture is excluded to prevent the full-screen output layer feeding back into its own input.
- Android 14–16 use the system source chooser; select one app (the game), not the entire display.
- Android 13 retains standard full-display projection; the public API does not provide app-window selection on that release.
- Update regression tests and the runtime SHA-256 manifest.

CI/build checks are required before publication. No physical-device test is claimed.

---

# Motion FG 1.1.3 — full-screen capture black-frame hotfix

- Removed `FLAG_SECURE` from the full-screen output SurfaceView. Android excludes secure surfaces from screenshots and MediaProjection; since this surface expands to the display bounds, the captured game could become a full-screen black frame.
- The transparent presentation host and render surface remain capturable; secure flags remain only on independent quick-settings windows.
- Android 14+ retains the app/display source chooser. Choose one app for the cleanest source/overlay separation.
- Android 13 remains full-display capture via the standard MediaProjection consent flow.

This correction has a regression guard and is subject to Linux/Windows CI. Physical-device image validation is not claimed.

---

# Motion FG 1.1.2 — capture-source and full-display patch

- Android 14+ defaults to the system source chooser for one app or the entire display.
- Android 13 (API 33) remains full-display only in Motion FG: it uses the standard MediaProjection consent flow and does not expose the Android 14+ app-source selector.
- The transparent full-screen presentation host is no longer marked `FLAG_SECURE`, avoiding whole-window redaction by affected OEM MediaProjection implementations. The output SurfaceView remains secure to prevent self-capture.
- Full-display capture no longer suspends rendering in response to inconsistent app/window visibility callbacks.
- Minimum platform and renderer requirements remain Android 13 (API 33) and OpenGL ES 3.0.

CI publication is gated on successful Linux and Windows checks. Physical-device testing and measured performance gains are not claimed.

---

# Motion FG 1.1.1 — M5.18 device-budget and low-latency refinement

- Add hard per-mode capture pixel budgets for Standard, Low, Constrained, Extreme and software-renderer tiers.
- Keep a three-slot source ring in Native and Performance so the active interpolation pair cannot starve the next capture.
- Skip luma-pyramid downsample passes when the current source interval has no interpolated presentation phase.
- Require repeated agreement before accepting a slower source cadence; one long stall is treated as a discontinuity instead of a new FPS estimate.
- Reduce Performance contour/HUD sampling and flow-support candidates while retaining the more detailed Native edge-aware path.
- Treat a zero GLES max-texture query as unknown; the independent pixel budget still bounds source allocation.

Host-side scheduler/device tests, 77 jitter combinations, 1,152 simulated device configurations, M4.2–M4.19 optical-flow numerical regressions, UI/lifecycle/build-parity/source guards and runtime SHA verification passed in separate/grouped runs. Ten fragment shaders compiled/linked in headless GLES 3.0; the YUV-target shader was not testable on the host renderer. The aggregate `verify.sh` exceeded the 300-second execution ceiling; heavy groups were run separately. No fresh APK or physical-device FPS/latency/thermal benchmark is claimed.

# Motion FG 1.1.1 — frame-generation/UI refinement patch

- Removed FSR EASU/RCAS, Qualcomm SGSR2, auxiliary spatial/temporal scaler passes, vendor shader assets and their selectors. The output path now uses only ordinary `GL_LINEAR` sampling to fit the generated/source image to its surface.
- The UI exposes only two integrated modes: Native (100% capture with precise motion search) and Performance (85% capture with the fast motion path). Legacy Quality/Balanced preferences migrate to Native; the former Performance value is retained. Video export never enlarges its source.
- Unified HUD protection across bidirectional interpolation and the predictive path: static pixels are preserved at screen coordinates; animated/translucent elements use local temporal support and edge-orientation consistency. Changing HUD pixels are selected from the nearer real frame to avoid doubled glyphs.
- Added host-side regression checks for HUD classification and for the removal of spatial upscaler passes.

## Validation limits

Source guards and host-side tests are run locally. A complete Android Gradle build, Lint, `verifyBuildParity`, and visual validation on a physical Adreno/Mali device must be performed in the Android build environment. This patch does not claim measured FPS gains or perfect UI segmentation: MediaProjection provides an already-composited image.
