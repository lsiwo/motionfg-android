# M7 / 1.1.1 release preflight

## Source changes

- CaptureService -> MotionOverlay now receives the effective settings snapshot after applying live changes.
- Routine profile/FPS changes do not rebuild the quick-settings panel or recreate the capture/GL session. Resource/layout changes may rebuild the panel.
- Accessibility window inspection is coalesced by an 80 ms main-thread debounce to avoid repeating expensive window enumeration during system UI animation bursts.
- `OverlayLiveSettingsAndSystemUiSmokeTest.py` guards these source-level properties.
- `PublicRepositoryHygieneSmokeTest.py` guards public-source ignore patterns, local website assets, and version parity.
- Added the bilingual static website under `website/`, Pages workflow, repository documentation, SECURITY policy, and public-source ignore rules.
- Version is 1.1.1 / versionCode 28.

## Host checks

Record actual results here before tagging. Do not convert a skipped or timed-out command into PASS.

- [x] `python3 tools/verify_source.py`
- [x] `python3 tests/OverlayLiveSettingsAndSystemUiSmokeTest.py`
- [x] overlay lifecycle, CaptureService state machine, LiveMode UI guard, and GSR2 source tests
- [x] `python3 -m py_compile tools/verify_source.py tests/*.py`
- [x] `bash -n verify.sh build.sh`
- [x] YAML parsing and website HTML/assets validation
- [ ] complete `bash verify.sh` / `tools/verify.ps1` with exit code 0
- [ ] Android Gradle tests, lint, build parity, debug APK build

## Physical-device acceptance

- [ ] Change preset and target FPS repeatedly while a game is actively captured; confirm no capture restart or black frame.
- [ ] Open notification shade and quick settings from both game and overlay; confirm system UI receives touch and swipe gestures.
- [ ] Use hardware volume buttons and confirm the Android volume panel remains interactive.
- [ ] Test navigation gestures, keyboard/IME, rotation, screen lock/unlock, incoming notifications, and returning to the game.
- [ ] Capture paired baseline/candidate sequences for static HUD over motion, scrolling text, minimap, fine lines, particles, transparency, disocclusion and scene cuts.
- [ ] Compare matched frames and inspect for ghosting, doubled HUD edges, tearing, and temporal flicker; do not accept only subjective smoothness.
- [ ] Measure input/output FPS, GPU frame time, temperature and capture/presentation latency on Adreno and at least one non-Adreno GPU.

## Known limitations / no unsupported claims

The renderer operates on MediaProjection screen captures, not engine motion vectors or depth. Static UI layered over moving 3D content, particles, translucent effects, disocclusion and scene cuts can produce artifacts. The shader thresholds are intentionally unchanged in this update because no matched real-game capture set or golden-frame reference was provided.

This source preparation does not claim that Android system UI gestures have been certified on all OEM builds, that the frame generator is artifact-free, or that the application has reached a specified FPS/GPU/thermal budget.

## Signing and distribution

Configure these GitHub Actions repository secrets only when publishing a signed release:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_PASSWORD`
- `ANDROID_KEY_ALIAS`

Never commit signing material or credentials. Release signing identity changes must be planned carefully because Android updates require a compatible signing key.
