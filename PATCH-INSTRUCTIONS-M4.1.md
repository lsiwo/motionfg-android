# Applying M4.1

1. Back up or commit the current M4.0 source tree.
2. Extract `MotionFG-M4.1-Texture-Allocation-Lifecycle-Patch.zip` over the M4.0 project root, preserving paths and allowing replacement.
3. Run from PowerShell in the project root:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

4. Inspect the five-second `textureMemory{...}` diagnostics during a resolution change, FSR/temporal/SGSR2 initialization, allocation fallback, and steady-state rendering.
5. On device, compare the estimate at source and output resolutions and monitor for nonzero `unknownDeletes`. The estimate is not physical VRAM telemetry and does not replace GPU/vendor profiling.

The patch contains source and tests only; it does not contain a prebuilt APK.
