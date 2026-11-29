# Applying M3.4

Base required: MotionFG RC9 M3.3.

1. Back up or copy the M3.3 project.
2. Extract `MotionFG-M3.4-Render-Fence-Scheduling-Patch.zip` into the project root and allow replacement of existing files.
3. Run `bash verify.sh` or `tools/verify.ps1` on Windows.
4. Run the Gradle compile, lint, APK and parity commands from `BUILD_MIGRATION.md`.
5. On device, compare M3.3 and M3.4 logs from the same repeatable scene. The source change removes a duplicate fence poll and a stale readiness decision; it is not a claim of a measured FPS increase.

The full project archive can be used instead of applying the patch.
