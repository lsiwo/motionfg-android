# Applying M3.3

Base required: MotionFG RC9 M3.2.

1. Make a backup or clean copy of the M3.2 project.
2. Extract `MotionFG-M3.3-Render-Pipeline-Profiling-Patch.zip` into the project root and allow files to be replaced.
3. Run `bash verify.sh` (or `tools/verify.ps1` on Windows) before building Android.
4. Run the Windows Gradle compile, lint, APK and parity commands in `BUILD_MIGRATION.md`.
5. Capture a repeatable scene and collect `adb logcat -v threadtime -s MotionFG` for at least 30 seconds. M3.3 prints one pipeline summary approximately every five seconds while frames are being drawn.

The full project archive can be used instead of applying the patch.

M3.3 is a profiling increment only. The metrics do not change quality policy and do not prove a bottleneck until collected on the target device. `swap` and `gpuComplete` are separate metrics; neither is pure shader execution time.
