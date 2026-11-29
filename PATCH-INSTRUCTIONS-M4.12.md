# Patch instructions — M4.12

Apply this patch only to the complete MotionFG RC9 M4.11 source tree. Extract the ZIP into the project root (the directory containing `gradlew.bat`) and allow the listed files to merge/overwrite. Do not apply it to an earlier milestone.

Then run on Windows PowerShell:

```powershell
.\\gradlew.bat --stop
.\\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

M4.12 gates structural-score arithmetic at the exact smoothstep boundaries. It skips comparison contrast when reference contrast already saturates the upper edge, and returns raw error when the effective detail is at/below the lower edge. Texture samples and all scoring semantics remain unchanged. The added regression compares 96,000 binary32 flank scores and 24,000 fitted offsets against the unconditional expression.
