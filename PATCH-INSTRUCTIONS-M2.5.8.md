# Applying M2.5.8

1. Close Android Studio or pause Gradle Sync.
2. Extract this patch into the existing `MotionFG-1.0.0-rc9-Source` directory, preserving the `MotionFG-1.0.0-rc9-Source/` archive root, and allow replacement of files.
3. Do not delete or rename `local.properties`; this patch does not modify it.
4. Run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The change removes the enum-switch source construct that caused javac to emit `CaptureSessionState$1.class` in the legacy output. The parity comparator remains strict and no classes are filtered.
