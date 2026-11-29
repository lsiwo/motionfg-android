# Applying M2.5.7

Extract `MotionFG-M2.5.7-Android-Jdk-System-Image-Patch.zip` over the M2.5.6 source folder, preserving relative paths and replacing files. Keep the installed Android SDK as-is; do not rename `platforms/android-37.0`.

The selected API 37 platform must contain both `android.jar` and `core-for-system-modules.jar`. Build Tools 36.0.0 and JDK 17+ (including `javac`, `jmod`, `jlink`) are required. Python 3 must be on PATH for the Windows parity build.

Run from the project root:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The legacy build constructs a local Android JDK system image from `core-for-system-modules.jar` and uses `javac -source 11 -target 11 --system <image> -classpath <android.jar>`. It no longer passes the JDK-9+-incompatible `-bootclasspath` option.
