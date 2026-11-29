# Applying M3.1

1. Back up or commit the current M3.0 project.
2. Extract `MotionFG-M3.1-Android-Thermal-Adaptive-Patch.zip` into the M3.0 project root and allow included files to replace their counterparts.
3. Run `bash verify.sh` or, in Windows PowerShell, `./tools/verify.ps1`.
4. Run the Android build and parity checks:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

5. Install the debug APK on the POCO F4 GT. During a sustained game session, record:

```powershell
adb logcat -c
adb logcat -v threadtime -s MotionFG AndroidRuntime:E
```

Check that the thermal listener registers, tier escalation occurs only when Android status reaches MODERATE/SEVERE, recovery advances at 15-second intervals after cooling, and the final effective tier remains the maximum of GPU and thermal tiers. Also stop capture repeatedly and verify there are no stale listener callbacks or GL calls from the main thread.

The Android firmware decides which thermal sensors and policies contribute to device-wide status. Do not interpret the reported status as a direct Snapdragon CPU/GPU temperature measurement.
