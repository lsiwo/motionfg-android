# Applying M4.27 patch

Base: `MotionFG-RC9-M4.26-Interpolation-Soft-Fallback.zip`.

1. Back up the M4.26 source tree.
2. Extract `MotionFG-M4.27-Offscreen-Warp-Target-Failure-Patch.zip` over the M4.26 tree, preserving relative paths.
3. The patch removes the superseded `tests/M4_26RuntimeFreezeSmokeTest.py`; the legacy M4.23 entry point is retained and forwards to M4.27.
4. The full M4.27 archive is preferred for a clean reproducible source tree.
5. No tests/build/device checks are included in this increment. Validate on the development workstation before producing an APK.
