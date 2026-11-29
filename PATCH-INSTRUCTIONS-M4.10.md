# Patch instructions — M4.10

Apply this patch only to the complete MotionFG RC9 M4.9 source tree. Extract the ZIP into the project root (the directory containing `gradlew.bat`) and allow the listed files to merge/overwrite. Do not apply it to an earlier milestone.

Then run on Windows PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

M4.10 shares the reference patch mean and contrast across the four subpixel flank-score calculations. It does not remove or merge any flank texture sample; those coordinates are distinct and remain evaluated independently. The exact M4.9 center-score cache and all winner/curvature behavior remain intact.
