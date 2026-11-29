# Applying the M3.8 patch

1. Start from the M3.7 source tree.
2. Extract the patch ZIP into the project root, preserving the `app`, `tests`, and `tools` directory structure and allowing files to be overwritten.
3. Run source checks: `bash verify.sh` on a POSIX shell, or `powershell -ExecutionPolicy Bypass -File .\\tools\\verify.ps1` on Windows.
4. With the Android SDK configured, run the project's Gradle parity and Android build tasks as documented in README.

The patch is additive to M3.7 and does not contain a prebuilt APK.
