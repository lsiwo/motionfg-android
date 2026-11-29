# M4.24 patch instructions

Apply this patch over the exact M4.23 source release preflight tree.

1. Back up the working source directory or commit the current state.
2. Extract `MotionFG-M4.24-Capture-Fallback-Diagnostics-Patch.zip` into the project root, preserving relative paths and allowing the listed files to be overwritten.
3. Run:

   ```powershell
   python .\tools\verify_source.py
   python .\tests\DeviceProfileCaptureKitSourceSmokeTest.py
   python .\tests\CaptureProfileFallbackSourceSmokeTest.py
   python .\tests\M4_23RuntimeFreezeSmokeTest.py
   ```

4. On a Windows machine with Android SDK platform-tools, use the capture script as documented in `M4.21-DEVICE-PROFILE-CAPTURE-KIT.md`.

The patch contains host-side capture/diagnostic tooling only. It does not contain a new APK or alter the renderer.
