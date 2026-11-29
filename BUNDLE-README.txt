MotionFG 1.1.1 — M5.15 Frame Generation Update

This is the cleaned, complete project source tree for the M5.15 generator update.
It includes Android application sources, GL shaders, resources, Gradle configuration,
regression tests, verification tools, documentation and synthetic parser fixtures.

The bundle intentionally excludes .git, .gradle caches, build outputs, local.properties,
APK/AAB binaries, and local signing keys/certificates. No newly built APK is included.

Validation status and limitations are documented in MOTIONFG-PATCH-REPORT-RU.md.
In particular, this bundle does not claim a full aggregate verify.sh pass, physical-device
GPU benchmarks, or an Android APK build in the current environment.

From the project root (with Android SDK and required Gradle distribution available):
  ./gradlew :app:assembleDebug
  ./gradlew :app:assembleRelease
  ./verify.sh
