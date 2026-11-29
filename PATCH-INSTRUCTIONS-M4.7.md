# M4.7 patch instructions

Apply this patch to a complete M4.6 project tree. Extract the archive at the project root (the directory containing `gradlew.bat`) and preserve the relative paths. This is an incremental patch, not a complete project archive.

After extraction on Windows, run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The commands above must be run from the project root. The patch does not contain Gradle caches or build outputs.
