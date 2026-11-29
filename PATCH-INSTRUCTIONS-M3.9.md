# Applying M3.9

1. Make a backup or commit the current M3.8 project.
2. Extract `MotionFG-M3.9-Transactional-GL-State-Cache-Patch.zip` into the project root and allow the included files to replace their M3.8 counterparts.
3. Run from PowerShell in the project root:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

4. Install the APK and test repeated game capture, video playback/export, display rotation, surface detach/reattach, and recovery after EGL context loss.
5. Inspect the periodic renderer diagnostics. `framebufferState` counters show skipped redundant framebuffer binds, color attachment updates and viewport changes; `textureState` continues to report skipped texture-unit/binding calls.

The patch contains source and tests, not a prebuilt APK. Android compilation and actual Adreno 730 behavior must be verified on the Windows Android SDK host and target phone.
