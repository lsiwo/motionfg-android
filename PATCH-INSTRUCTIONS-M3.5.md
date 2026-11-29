# Applying M3.5

Base required: MotionFG RC9 M3.4.

1. Back up or copy the M3.4 project.
2. Extract `MotionFG-M3.5-Framebuffer-Texture-State-Patch.zip` into the project root and allow replacement of existing files.
3. Run `bash verify.sh` or `tools/verify.ps1` on Windows.
4. Run the Gradle source, Kotlin, lint, assemble and parity commands below.
5. Compare M3.4 and M3.5 on the same device, game scene, display mode and processing profile. Check that output remains visually identical and compare M3.3 profiler summaries; the change is intended to reduce redundant GL state calls, not to promise a specific FPS gain.

PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The full project archive can be used instead of applying the patch.
