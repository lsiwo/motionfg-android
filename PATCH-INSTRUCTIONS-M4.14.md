# Patch instructions — M4.14

Apply this patch only to the complete MotionFG RC9 M4.13 source tree. Extract the ZIP into the project root (the directory containing `gradlew.bat`) and allow the listed files to merge/overwrite. Do not apply it to an earlier milestone.

Then run on Windows PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

M4.14 removes two categories of unused FAST five-tap arithmetic: the raw corner dot whose inputs are both zero placeholders, and the centered reference-corner subtractions that the FAST scalar structural path never reads. FULL-neighborhood expressions and all sampling remain unchanged. The deterministic binary32 regression checks 128,000 raw scores, 128,000 final flank scores and 32,000 fitted subpixel offsets across FAST/FULL inputs.
