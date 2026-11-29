# M4.21 patch application

Base required: pristine MotionFG RC9 M4.20 source tree.

1. Back up the M4.20 working tree.
2. Extract this patch ZIP into the project root, preserving relative paths and allowing the listed files to overwrite.
3. Run `python tools/verify_source.py`, then `python tests/DeviceProfileCaptureKitSourceSmokeTest.py` and `python tests/RenderProfileComparisonToolSmokeTest.py`.
4. For device captures, follow `M4.21-DEVICE-PROFILE-CAPTURE-KIT.md`.

The patch changes host-side tooling/tests/docs only. It does not change Android runtime or shader files.
