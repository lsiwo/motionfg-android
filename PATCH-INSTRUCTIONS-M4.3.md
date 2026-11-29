# Applying M4.3 — optical-flow exact-match early exit

1. Back up or commit the current M4.2 project.
2. Extract `MotionFG-M4.3-Flow-Exact-Match-Early-Exit-Patch.zip` over the M4.2 project root, preserving directory structure and replacing the included files.
3. Run the source/numerical regression test:

```powershell
python tests\M4_3FlowExactMatchEarlyExitSmokeTest.py
```

4. Run the project validation and Android build on the configured Windows Android SDK host:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

5. On the target device, compare M4.2 and M4.3 with the same game, resolution, multiplier, quality mode, and thermal state. Include both mostly static scenes and moving textured objects. Check flow stability, ghosting, edge separation, and GPU time.

The host test verifies the mathematical early-exit condition and source placement; it does not compile GLSL or establish an FPS gain. Android/vendor-driver shader compilation and Adreno 730 measurements remain required.
