# Applying M4.4

1. Back up or commit the current M4.3 project.
2. Extract `MotionFG-M4.4-Flow-Conservative-Lower-Bound-Patch.zip` over the project root and allow included files to replace their M4.3 counterparts.
3. From PowerShell in the project root, run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

4. Install the APK and compare M4.3 versus M4.4 with identical source, resolution, quality, and refresh settings. Include static scenes, low-contrast texture, repeated patterns, high-contrast edges, fast foreground motion, and out-of-bounds flow near the search span.
5. Record thermal state, output cadence, flow-stage CPU submission time, GPU completion latency, visual artifacts, and temperature. The host float32/source tests do not replace Adreno 730 shader compilation, image comparison, or performance measurement.
