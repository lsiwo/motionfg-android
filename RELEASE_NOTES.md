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
