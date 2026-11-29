# Applying M4.5

Apply this patch to a clean M4.4 tree. It contains only the M4.5 modified and added files. Do not apply it to an older milestone.

On Windows, extract the complete M4.5 source archive into a new directory, or apply the patch archive over the matching M4.4 project root. Then run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugJavaWithJavac :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The commands above are build instructions; they are not evidence that a Windows Android build or Adreno device test was performed while preparing this patch.
