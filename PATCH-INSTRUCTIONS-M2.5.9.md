# Applying M2.5.9

This patch is based on Motion FG RC9 M2.5.8. Extract the patch over the existing project directory and allow replacement of files.

It only changes parity scripts, their regression test registration, and documentation. It does not modify `local.properties`, signing files, or the APK.

From PowerShell in the project root run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

`verifyBuildParity` builds the Gradle debug APK, builds the legacy reference APK, and compares class coverage, DEX descriptors, assets, permissions, and manifest metadata. The class-set comparison remains strict.
