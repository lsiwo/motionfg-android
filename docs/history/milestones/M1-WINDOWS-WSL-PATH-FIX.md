# M1 Windows / WSL path-translation fix

## Observed failure

The uploaded PowerShell log shows `:app:assembleDebug` succeeding. `:app:verifySource` and `:app:verifyBuildParity` failed while starting `bash`, before either verification script ran. WSL reported that the script path arrived as `C:MotionFG-1.0.0-rc9-Source...` rather than a valid WSL path. This is a host-shell/path-translation failure caused by passing a Win32 backslash path through the WSL Bash launcher.

## Fix

- `app/build.gradle.kts` detects Windows and invokes `powershell.exe -File` for both verification tasks.
- `tools/verify.ps1` implements the Java/Python source regression sequence directly on Windows and does not use Bash.
- `tools/build_legacy.ps1` performs the legacy parity build using Windows Android SDK executables/batch files and native JDK tools.
- `tools/verify_build_parity.ps1` compares the legacy Windows APK with the Gradle APK using the existing `compare_build_parity.py`.
- Linux/macOS continue using `verify.sh`, `tools/verify_build_parity.sh`, and `build.sh`.
- CI now includes a `windows-latest` job, so the Windows-specific task path is exercised automatically.

## Scope and validation

No Android app Java, GLSL, capture, EGL, UI, or video-export source was changed. `bash verify.sh`, shell syntax checks, Python compilation, and the CI YAML parse pass in the authoring environment. The Windows PowerShell scripts and actual Windows parity run are not claimed as passed until the new Windows CI job runs successfully.
