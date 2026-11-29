# Applying M4.28 patch

Base: `MotionFG-RC9-M4.27-Offscreen-Warp-Target-Failure.zip`.

1. Back up the M4.27 source tree.
2. Extract `MotionFG-M4.28-GL-State-Recovery-and-Scaler-Fallback-Patch.zip` over the M4.27 tree, preserving relative paths.
3. The patch removes the superseded `tests/M4_27RuntimeFreezeSmokeTest.py`; the legacy M4.23 entry point is retained and forwards to M4.28.
4. The full M4.28 archive is preferred for a clean reproducible source tree.
5. No tests/build/device checks were run in this increment. Validate on the development workstation before producing an APK.
