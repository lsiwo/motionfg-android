# MotionFG 1.1.1 — M5.2 Vulkan evaluation tooling patch

## Base

Apply to `MotionFG-1.1.1-source` after BuildFix-02 and RepoHygiene-Fix-03. No app runtime version change is made.

## Apply

Extract the ZIP into the project root and preserve the directory structure. Replace existing files when prompted. No Gradle dependencies, SDK settings, native libraries or signing keys are added.

## New/changed behavior

- `tools/Set-MotionFG-ANGLE.ps1 -Mode Enable` stores the prior Android ANGLE global settings in ignored `profile-captures/angle-settings-backup.json`, then enables the `angle` layer for `dev.lsiwo.motionfg` on API 35+. It preserves other package entries and refuses to overwrite an existing backup.
- `tools/Set-MotionFG-ANGLE.ps1 -Mode Restore` restores the exact previous settings and requires the same ADB device serial/package.
- `tools/Capture-MotionFGProfile.ps1` accepts `-GraphicsBackend device-default|angle`, records the requested backend and observed GL renderer, and rejects an ANGLE capture unless the renderer identity contains `ANGLE`.
- Matched-set validation reports backend/renderer labels and rejects mixed backend labels inside one capture set.

## Device experiment

Read `M5.2-VULKAN-DECISION-GATE-RU.md` before touching device settings. Collect four 180-second device-default scenarios, then four matched ANGLE scenarios on the same physical device. Restore settings after the candidate run even if capture fails:

```powershell
.\tools\Set-MotionFG-ANGLE.ps1 -Mode Restore
```

Do not delete `profile-captures/angle-settings-backup.json` before restoration. Raw capture files and the backup are ignored and must not be committed.

## Validation performed for this patch

- `python3 tools/verify_source.py`
- `python3 tests/AngleBackendToggleSourceSmokeTest.py`
- `python3 tests/DeviceProfileCaptureKitSourceSmokeTest.py`
- `python3 tests/RenderProfileSetValidationSmokeTest.py`
- `python3 tests/M4_25ProfilerHeartbeatSourceSmokeTest.py`
- `python3 -m py_compile tools/*.py tests/*.py`
- `bash -n verify.sh build.sh tools/verify_build_parity.sh`

The authoring environment does not contain PowerShell, Android SDK/NDK, adb, an Android device or the Gradle 9.8 distribution. The PowerShell helper and ADB experiment have not been executed here. This is an evaluation/tooling patch, not a native Vulkan renderer and not a claim of improved FPS or image quality.
