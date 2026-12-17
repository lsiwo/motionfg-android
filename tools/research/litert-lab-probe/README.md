# MotionFG / LiteRT CPU laboratory probe
Standalone debug-only instrumentation application. It has a separate package,
no activities, no requested capture or network permissions and no renderer.
It does not replace or install over MotionFG.

JDK 21, Gradle 9.8.0, Android SDK Platform 36 and build-tools 36.0.0:
`gradle --no-daemon :assembleDebug`.
On an authorized local Android emulator, run these two commands separately:
```sh
adb install build/outputs/apk/debug/MotionFG-LiteRT-Lab-Probe-debug.apk
adb shell am instrument -w dev.lsiwo.motionfg.research.probe/dev.lsiwo.motionfg.research.ProbeInstrumentation
```
Only accept output containing MFM1_CPU_PARITY_PASS, all three numeric result
lines and exit code -1 from instrumentation. Separate time columns are for
the fixed candidate model only, not for FPS or full reconstruction. Do not
claim an Android delegate executed solely because CPU was requested.

## Observed locally

The Gradle debug package compiled; the APK manifest, lab signing, native ABI
entries, and exact embedded assets were checked. No application permissions
are requested by the final manifest. APK is **not included** in this source
archive. The default Android API 34 x86_64 software AVD failed before boot:
the emulator requested about 7.2 GiB free for its data partition, more than
either writable filesystem provided. Hardware acceleration was unavailable.
No Android CPU execution, GPU delegate or end-to-end rendering is claimed.
`run-on-emulator.sh emulator-5554` is the minimal runner for an already
provisioned, authorized software emulator.
