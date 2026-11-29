# Apply M2.7 Video Export Lifecycle Patch

1. Close Android Studio's running Gradle sync/build for this project.
2. Extract the patch archive over the existing `MotionFG-1.0.0-rc9-Source` directory, preserving directory structure and allowing file replacement.
3. Do not delete `local.properties`, signing material, or other local configuration.
4. Run from the project root in PowerShell:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:assembleDebug
.\gradlew.bat :app:lintDebug
```

5. Install the debug APK and perform the device tests in `M2.7-VIDEO-EXPORT-LIFECYCLE.md`.

The patch does not contain a prebuilt APK. Android compilation and real codec behavior must be verified on the Windows Android SDK host and target device.
