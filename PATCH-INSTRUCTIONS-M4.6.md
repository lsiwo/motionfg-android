# M4.6 patch instructions

Apply this patch to a complete M4.5 source tree. Extract the ZIP into the project root (the directory containing `gradlew.bat`) and allow the listed files to merge/overwrite. The patch does not contain a full project.

After applying, run on Windows PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The first command verifies source/test integrity and compiles the app. The second runs the complete Android validation pipeline. Do not treat source smoke tests or Mesa shader compilation as a substitute for the Windows Android build or testing on an Adreno device.
