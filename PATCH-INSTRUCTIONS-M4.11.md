# Patch instructions — M4.11

Apply this patch only to the complete MotionFG RC9 M4.10 source tree. Extract the ZIP into the project root (the directory containing `gradlew.bat`) and allow the listed files to merge/overwrite. Do not apply it to an earlier milestone.

Then run on Windows PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

M4.11 reuses one mean-subtracted reference patch descriptor across the four subpixel flank evaluations. All distinct flank coordinates, texture samples, comparison-side means/contrasts, scoring expressions, subpixel math and motion winner semantics remain intact. The regression test checks 8,000 binary32 fits (32,000 flank scores) for bit-identical flank scores and offsets.
