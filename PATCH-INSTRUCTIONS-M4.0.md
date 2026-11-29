# Applying M4.0

1. Back up or commit the M3.9 project.
2. Extract `MotionFG-M4.0-Render-Pass-Safety-Patch.zip` over the M3.9 project root, preserving the directory structure and allowing file replacement.
3. Run in PowerShell from the project root:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

4. Test GSR2 with motion vectors available and unavailable, both immediate and interpolated output, and verify that scene cuts still reset history as before.
5. Exercise frame-change probe paths with repeated/static frames and rapidly changing frames. Confirm that a failed probe does not leave later output color-masked. Inspect Logcat for GL errors and compare periodic profiling output against M3.9.

The patch contains source and tests, not a prebuilt APK. Android compilation, visual regression, and Adreno 730 profiling must be performed on the Windows Android SDK host and device.
