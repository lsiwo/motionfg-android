# Motion FG — M1 Gradle migration

## Scope

M1 replaces the hand-written `aapt2`/`javac`/`d8` pipeline as the primary build with Gradle Kotlin DSL. No renderer, shader, capture, UI or export implementation files are changed in this milestone.

The RC9 source layout is deliberately retained for parity:

- Java: `app/java`
- Android resources: `app/res`
- shader/assets: `app/assets`
- manifest: `app/AndroidManifest.xml`

The later `app/src/main/...` source-tree normalization is not mixed into this behavior-preserving build migration.

## Pinned toolchain

- Android Gradle Plugin: 9.5.2
- Gradle Wrapper distribution: 9.6.0 (minimum version required by AGP 9.5)
- JDK: 17
- Android compile SDK: 37 (M2.5 Compose requirement)
- Android build tools: 36.0.0
- `minSdk`: 34
- `targetSdk`: 35
- Java source/target compatibility: 11 (M2.5.2 Compose bytecode alignment)
- Android application ID: `dev.lsiwo.motionfg`
- version: `1.0.0-rc.9` / versionCode 26

AGP 9 enables built-in Kotlin support. M1 deliberately disabled it while the app was Java-only; M2.5 re-enables it for the three Compose Activities and their shared UI file. The Java render/capture core remains in `app/java`, while the new Kotlin screens live in `app/kotlin`.

## Build commands

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
sdkmanager "platforms;android-37" "build-tools;36.0.0"
./gradlew :app:assembleDebug
./gradlew :app:verifySource :app:test :app:lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

On Windows PowerShell, use the batch wrapper and native PowerShell verification tasks:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:verifySource :app:test :app:lintDebug
.\gradlew.bat :app:verifyBuildParity
```

The Windows verification tasks do not invoke WSL Bash. They use `tools/verify.ps1` and `tools/verify_build_parity.ps1`, which pass Windows paths natively and invoke the Windows SDK executables (`aapt2.exe`, `d8.bat`, `zipalign.exe`, and `apksigner.bat`). Linux and macOS continue to use the Bash scripts.

The source distribution includes the official Gradle 9.6.0 wrapper JAR and both launchers verify its pinned SHA-256 on every invocation. If a checkout is missing the JAR, the launcher bootstraps it from the official Gradle source tag and verifies it before execution. The Gradle distribution is separately pinned and checked by `distributionSha256Sum`. CI re-downloads the same pinned wrapper JAR and verifies its checksum before running the standard Gradle wrapper validation. Do not commit `gradle/gradle-daemon-jvm.properties`: it is a generated, per-machine JDK selector and can override the documented JDK 17 environment.

## Regression and build parity

`com.android.application` (AGP) owns the Android `test` lifecycle task. The RC9 source-level Java/Python/GLSL regression suite is exposed separately as `:app:verifySource`; CI runs both tasks. This avoids registering a second task named `test` and colliding with AGP's task container. Windows runs the same source tests through PowerShell; Unix hosts run `verify.sh` through Bash.

`./gradlew :app:verifyBuildParity` builds once with Gradle and once with the retained legacy toolchain, then checks. Unix hosts call `build.sh`; Windows calls the native PowerShell port `tools/build_legacy.ps1` using the same Android SDK Build Tools commands and inputs:

- application ID, version code/name, minSdk and targetSdk;
- permission-set equality and absence of `android.permission.INTERNET`;
- exact APK asset names and SHA-256 values (Windows legacy assets are normalized to slash-separated ZIP paths before signing);
- source-class coverage from the shared Java renderer/capture source set;
- presence of those Java renderer/capture DEX descriptors in both APKs;
- the three retained Java screen classes in the legacy APK;
- the three Compose Activity classes, Compose UI facade and Kotlin runtime in the Gradle APK.

The complete application DEX class sets intentionally differ after M2.5 because the legacy APK uses the retained Java screen implementations in `legacy/java`, while the Gradle APK uses the Kotlin/Compose screens in `app/kotlin`. The comparator does not pretend these UI implementations are bytecode-equivalent; it protects the shared render/capture core and package inputs instead.

DEX shard count/layout is intentionally not compared: AGP may add global-synthetic DEX files that are absent from the legacy toolchain. The parity check compares application class descriptors rather than treating shard layout as a behavior contract. Builds are not required to be byte-identical: AGP and the old script may use different resource/D8 internals. This check verifies declared inputs and observable packaging, not identical ZIP ordering or DEX bytes.

The legacy `build.sh` remains as a parity reference after M2.5 and uses the same API/build-tools baseline as Gradle. It compiles the shared Java core plus the retained Java UI from `legacy/java`; it does not compile Kotlin/Compose. It is not the recommended build entry point.

## CI

`.github/workflows/android.yml` runs on every push and pull request. It installs JDK 17, Android platform 37 and build-tools 36.0.0, then runs the regression suite, lint and legacy parity build. The debug APK is uploaded as a workflow artifact. The workflow currently uses the published major lines `checkout@v7`, `setup-java@v6`, `setup-python@v7`, `setup-android@v4`, `setup-gradle@v6`, and `upload-artifact@v7`.

Signed release APKs on version tags remain part of M6; no signing secrets or private keystores are required by this M1 workflow.

## Environment limitation during authoring

The authoring container has no Android SDK and no outbound network access. The existing `verify.sh` suite can be run locally here; the actual Gradle/AGP APK build and legacy-vs-Gradle APK comparison must be confirmed by the included CI workflow or on a machine with the pinned Android SDK packages installed.

## Source distribution licensing gate

The RC9 archive originally carried an opaque proprietary desktop DLSSG runtime. It has been removed from this redistributable tree because no redistribution permission was provided. The independent ×6 generation cap remains; the runtime DLL and NRX data are not required for the Android build. `verify.sh` now rejects `.dll` and `.nrx` payloads in source files.

The parity comparator reads `AndroidManifest.xml` directly from each APK and
parses the binary XML package, version, `uses-sdk`, and permission entries.
It deliberately does not depend on optional `aapt2 dump badging` text lines:
some Build Tools output variants may omit the `sdkVersion`/`targetSdkVersion`
badging lines even when both values are present in the packaged binary manifest.

## M2.5 Compose migration

M2.5 adds Kotlin 2.4.10 and the Compose Compiler Gradle plugin `org.jetbrains.kotlin.plugin.compose`, with Compose BOM `2026.09.00`, Material 3, Activity Compose and Lifecycle ViewModel 2.11.1. M2.5.1 sets `compileSdk = 37` because Compose 1.12.1 requires API 37; `targetSdk = 35` and `minSdk = 34` remain unchanged. AGP 9 built-in Kotlin is enabled; the Kotlin source root is explicitly registered through `AndroidSourceSet.kotlin` as `app/kotlin`, separate from the existing Java source root `app/java`. AGP 9 built-in Kotlin follows `android.compileOptions.targetCompatibility`; M2.5.2 aligns Java and Kotlin bytecode to JVM 11 because Compose 1.12.x inline artifacts target JVM 11. The independent legacy parity compiler (Windows javac, Unix javac, or ECJ) must also emit JVM 11 bytecode; compiling that path at JVM 8 creates compiler-generated nestmate access helper classes (for example `ColorSignal$1`) that do not exist in the Gradle JVM 11 output. The renderer remains Java source and uses no Java 11-only APIs; no separate `org.jetbrains.kotlin.android` plugin is applied.

`MainActivity`, `VideoActivity` and `DemoActivity` are now Compose-hosted `ComponentActivity` implementations. The Java render/capture core and `MotionOverlay` remain unchanged in language and ownership. The old Java screen implementations are retained in `legacy/java` only for the old `build.sh` parity build. `VideoExportViewModel` retains export progress across configuration changes, persists the selected SAF URI and settings, and reports an interrupted export after process recreation rather than pretending a killed export continued. Demo still hosts the existing `SurfaceView` through `AndroidView`; it does not replace the Java renderer with a Compose Canvas.

M2.5 source-level tests validate the source split, SAF lifecycle, ViewModel retention, SurfaceView callback handoff, retained Java UI path and shared-core parity rules. They do not replace a real AGP Kotlin compile, Android Lint, APK parity run or device verification.

### Android SDK Platform directory resolution

Legacy parity builds resolve `android.jar` from the installed platform's
`source.properties` (`AndroidVersion.ApiLevel`) rather than assuming a folder
name such as `platforms/android-37`. This supports SDK Manager layouts such as
`platforms/android-37.0` while still selecting API 37 and preserving strict
Gradle/legacy parity. `ANDROID_JAR` remains available as an explicit override.
