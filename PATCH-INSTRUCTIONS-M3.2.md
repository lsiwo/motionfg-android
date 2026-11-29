# Applying M3.2 patch

Base: MotionFG RC9 M3.1 (the immediately previous milestone).

1. Back up the M3.1 project directory.
2. Extract the patch ZIP into the project root, preserving folder paths and allowing replacement of listed files.
3. Do not apply this patch to M2.9, M3.0, or an older public beta branch.
4. From PowerShell in the project root, run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

5. Install `app\build\outputs\apk\debug\app-debug.apk` and test refresh transitions (60→90→120 Hz where supported), adaptive and fixed modes, and sustained GPU pressure.

The patch does not alter Android SDK versions or Gradle wrapper settings. Android build and device validation are still required after applying it.
