# Build troubleshooting

Motion FG is built primarily with Gradle Kotlin DSL. Use JDK 17 or newer, Android SDK Platform 37, and Android Build Tools 36.0.0. Set `ANDROID_HOME` or `ANDROID_SDK_ROOT` to the SDK root. The root `lint.xml` excludes only the generated, machine-local `local.properties` from `PropertyEscape`; all other properties files remain checked.

## Windows PowerShell

```powershell
java -version
javac -version
.\gradlew.bat --version
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:verifySource :app:test :app:lintDebug
.\gradlew.bat :app:verifyBuildParity
```

On Windows, `:app:verifySource` uses `tools/verify.ps1`; parity uses `tools/verify_build_parity.ps1` and `tools/build_legacy.ps1`. These tasks use native Windows SDK tools and do not depend on WSL Bash. If a required tool is missing, check that JDK `bin` and the Android SDK paths are available in the current PowerShell session.

## Linux and macOS

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
sdkmanager "platforms;android-37" "build-tools;36.0.0"
./gradlew :app:assembleDebug
./gradlew :app:verifySource :app:test :app:lintDebug
./gradlew :app:verifyBuildParity
```

Unix hosts use `verify.sh` and `tools/verify_build_parity.sh`; the latter invokes the retained `build.sh` reference pipeline.

## Diagnostics

- Gradle build output: `app/build/outputs/apk/debug/app-debug.apk`
- Legacy build output: `out/MotionFG-legacy.apk`
- Legacy intermediate files: `out/build/`

Keep the first compiler/tool error and the relevant Gradle stack trace. Do not delete the output directories before collecting diagnostics.


### Android SDK platform folder is version-suffixed

Do not rename an SDK platform folder manually. Legacy parity now resolves the
platform using `AndroidVersion.ApiLevel` from its `source.properties`, so a
valid API 37 install under `platforms/android-37.0` is accepted just like
`platforms/android-37`.

### Checkout path contains non-ASCII characters

Symptoms on Windows: `Could not find or load main class org.gradle.wrapper.GradleWrapperMain`,
`javac: error: Invalid filename: ...??????...`, or AGP refusing to configure with
"Your project path contains non-ASCII characters".

Cause: the Windows JDK launcher decodes command-line arguments with the ANSI code
page (`sun.jnu.encoding`). When the system locale cannot represent the checkout
path (for example a Cyrillic user folder under an English locale), every absolute
path argument arrives as `?`.

The repository already handles this:

- `gradlew.bat` passes a project-relative wrapper classpath when it is invoked
  from the project directory.
- `tools/verify.ps1` passes project-relative source paths to `javac` and runs
  Python in UTF-8 mode (`PYTHONUTF8`, `PYTHONIOENCODING`).
- `gradle.properties` sets `android.overridePathCheck=true`. The app has no
  NDK/native build step, so the AGP path guard is not needed here.

If a fork still fails, move the checkout to an ASCII-only path such as
`C:\dev\motionfg-android`, or enable the Windows "Beta: Use Unicode UTF-8 for
worldwide language support" region setting.
