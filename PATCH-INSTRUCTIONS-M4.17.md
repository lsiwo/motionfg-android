# Applying M4.17 patch

This patch applies **only to the complete MotionFG RC9 M4.16 source tree**.

1. Back up the M4.16 source tree.
2. Extract `MotionFG-M4.17-Bounded-Candidate-Raw-Reuse-Patch.zip` into the M4.16 project root, preserving relative paths and allowing overwrite.
3. From the resulting project root, run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The supplied complete-project ZIP is recommended if the M4.16 tree may be incomplete or locally modified. Do not apply this patch to M4.15 or an earlier milestone.
