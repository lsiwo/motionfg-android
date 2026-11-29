# Applying M2.5.6

Extract `MotionFG-M2.5.6-SDK-Platform-Resolver-Patch.zip` over the M2.5.5 source folder, preserving paths and replacing files. No changes to Android Studio SDK installation or `local.properties` are needed.

Run from the project root:

```powershell
.\gradlew.bat :app:verifySource
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The legacy parity scripts now select `android.jar` by `AndroidVersion.ApiLevel` in `source.properties`, so both `platforms/android-37` and `platforms/android-37.0` are supported.
