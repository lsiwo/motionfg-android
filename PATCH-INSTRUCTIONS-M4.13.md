# Patch instructions — M4.13

Apply this patch only to the complete MotionFG RC9 M4.12 source tree. Extract the ZIP into the project root (the directory containing `gradlew.bat`) and allow the listed files to merge/overwrite. Do not apply it to an earlier milestone.

Then run on Windows PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

M4.13 specializes the structural corner residual only for FAST refinement, where the four diagonal lanes are zero placeholders and their mean-centered residuals are identical. The FULL-neighborhood expression and all texture samples remain unchanged. The added regression checks 96,000 binary32 flank scores and 24,000 fitted subpixel offsets against the four-lane expression.
