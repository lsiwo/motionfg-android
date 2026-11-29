# Applying M4.2

1. Back up or commit the current M4.1 project.
2. Extract this patch over the project root, preserving paths and allowing file replacement.
3. From PowerShell in the project root, run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

4. Compare M4.2 with M4.1 at identical source, resolution, factor, quality and thermal state. Include static scenes, zero-motion scenes, textured motion, high-contrast edges, scene cuts, temporal presentation enabled/disabled, SDR and HDR.
5. Inspect visual output for any difference at motion boundaries. The changes are intended to be sample-equivalent; do not accept a shader compile or source test as a substitute for device image comparison.

The patch does not contain a prebuilt APK. Android/driver shader compilation and performance measurements must be performed on the target build host/device.
