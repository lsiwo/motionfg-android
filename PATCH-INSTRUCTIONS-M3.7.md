# Applying M3.7

Base: MotionFG RC9 M3.6 — shared texture unit and sampler reuse.

Apply the patch ZIP over a clean M3.6 source tree, preserving the directory structure and allowing the listed files to be replaced/added. Prefer the full M3.7 archive if the current tree contains local modifications.

Then run from PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

Host source suite:

```bash
bash verify.sh
```

The host suite is not a substitute for Android Gradle compilation or Adreno device testing. Compare M3.6/M3.7 in an identical workload and retain Logcat diagnostics, especially `programState{useSkipped=...}` and the M3.3 pipeline summary.
