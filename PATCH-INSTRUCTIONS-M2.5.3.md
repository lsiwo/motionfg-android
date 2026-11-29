# M2.5.3 patch instructions

1. Extract this patch into the existing `C:\MotionFG-1.0.0-rc9-Source` project root and overwrite matching files.
2. Keep your local `local.properties` or `local.properties.disabled` file; the patch does not contain either one.
3. Close Android Studio while running command-line validation to avoid IDE sync racing with local SDK configuration.
4. Run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:lintDebug
```

5. If that passes, run:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity
```

The Lint exclusion is deliberately narrow: it ignores the `PropertyEscape` issue only for root `local.properties`. Do not disable the issue globally.
