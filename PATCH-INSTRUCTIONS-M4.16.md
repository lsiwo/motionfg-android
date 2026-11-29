# Applying M4.16 patch

This patch applies **only to the complete MotionFG RC9 M4.15 source tree**.

1. Make a backup of the M4.15 source tree.
2. Extract `MotionFG-M4.16-Saturated-Structure-Weight-Patch.zip` into the M4.15 project root, preserving relative paths and allowing overwrite.
3. Run the verification and build commands from the root of the resulting M4.16 project:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The supplied complete-project ZIP is recommended when the M4.15 tree may be incomplete or locally modified. Do not apply this patch to M4.14 or an earlier milestone.
