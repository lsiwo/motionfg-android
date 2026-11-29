# Applying M3.0

1. Back up or commit the current M2.9 project.
2. Extract `MotionFG-M3.0-GPU-Completion-Adaptive-Patch.zip` into the M2.9 project root and allow the included files to replace their counterparts.
3. Run the host source checks:

```powershell
bash .\verify.sh
```

Or natively on Windows:

```powershell
.\tools\verify.ps1
```

4. Run the Android build and parity checks:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

5. Install and exercise the APK on the POCO F4 GT. Compare the `Adaptive GPU load control` log against actual stutter and output FPS. Verify that tiers move down only under sustained load, do not oscillate, and return slowly after sustained headroom. Repeat at 60/90/120 Hz, different capture sizes, fixed ×2/×4/×6 and adaptive output.

The new metric is submit-to-fence completion latency, not isolated shader time. The source suite cannot validate fence-completion latency behavior of a vendor driver or thermal response; report Android build and device results separately.
