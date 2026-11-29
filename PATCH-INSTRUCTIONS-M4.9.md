# Patch instructions — M4.9

Apply this patch only to the complete MotionFG RC9 M4.8 source tree. Extract the ZIP into the project root (the directory containing `gradlew.bat`) and allow the listed files to merge/overwrite. Do not apply it to an earlier milestone.

Then run on Windows PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The patch updates the flow shader to carry the exact data-only score of the current strict-`<` winner into subpixel refinement, removes the redundant center neighborhood read, adds a deterministic regression, registers it in both verification runners, and updates the related source guards and milestone documentation.
