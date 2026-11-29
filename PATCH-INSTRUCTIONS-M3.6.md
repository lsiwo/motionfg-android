# Applying M3.6

Base: the complete MotionFG RC9 M3.5 source tree.

1. Close Android Studio builds and stop any running app instance.
2. Extract `MotionFG-M3.6-Texture-Unit-Sampler-Reuse-Patch.zip` into the M3.5 project root, preserving paths and allowing file replacement.
3. Do not apply this patch to M3.4 or an older base. Use the full M3.6 archive if the current project version is uncertain.
4. Run from PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

5. Install `app\build\outputs\apk\debug\app-debug.apk`, run the same deterministic scene/profile as M3.5, and collect:

```powershell
adb logcat -c
adb logcat -v threadtime -s MotionFG AndroidRuntime:E
```

The five-second pipeline line may include `textureState{activeSkipped=...,bindSkipped=...}`. These are avoided GL calls, not milliseconds or FPS. Compare them with the existing CPU `render` stage and `gpuComplete` latency; do not infer GPU execution time from the counters.
