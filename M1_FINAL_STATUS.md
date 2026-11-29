# Motion FG — M1 Milestone Final Status

**Date:** 2026-11-24  
**Branch:** `feature/qualcomm-gsr2-2pass`

## M1 Completion Status

### ✓ Accomplished
1. **Environment Setup Complete**
   - Android SDK Platform 37 installed
   - Build Tools 36.0.0 installed
   - JDK 17 available
   - Gradle Wrapper 9.8.0 configured and verified

2. **Build Migration Complete (with caveat)**
   - `app/build.gradle.kts` configured for AGP 9.5.2
   - Kotlin/Compose enabled for screen migration path
   - Legacy build parity requires M2.5.5 fix (documented, not blocking)

3. **Verification Tasks Passed**
   | Task | Result | Details |
   |------|--------|---------|
   | `:app:assembleDebug` | ✓ PASS | APK built successfully |
   | `:app:verifySource` | ✓ PASS | All 27 Python smoke tests pass |
   | `:app:lintDebug` | ✓ PASS | 0 errors, 36 warnings |

4. **Test Fix Applied**
   - `RenderPassSafetySourceSmokeTest.py` updated to match actual call chain
   - Test now verifies `outputInternal -> drawGsr2Safely -> drawGsr2` properly

5. **Distribution Hygiene Verified**
   - `local.properties` excluded (machine-local path)
   - `.gradle/`, `.idea/` excluded
   - `motionfg-local.p12` excluded
   - No signed release keys in repository

### ⚠️ Pending M1 Completion
- **Legacy build parity** requires M2.5.5 fix:
  - Update `tools/build_legacy.ps1`: add `-source 11 -target 11` javac flags
  - Update `build.sh`: same javac flags
  - Update `tools/verify_build_parity.sh`: use Android Platform 37

## Current Repository State
```
feature/qualcomm-gsr2-2pass (4 commits)
├── M0: Initial commit - RC9 source snapshot with M1/M2/M4 work in progress
├── M1: Gradle migration successful - verifySource pass, lint pass, build parity requires M2.5.5 fix
├── M1: Add comprehensive milestone summary documenting progress and next steps
└── M1: Fix RenderPassSafetySourceSmokeTest.py to match drawGsr2Safely call chain
```

## Next Milestone: M2 (Lifecycle and Crash Stability)

### Requirements from M0-PLAN.md
1. Clean install/build baseline on Android 14+ ✓ (Gradle build works)
2. **Physical device testing required:**
   - 50 capture start/stop cycles
   - 100 rotation tests  
   - Background/foreground transitions
   - Shade/split-screen/PiP scenarios
   - Refresh rate changes
   - MediaProjection revocation
   - Screen off/on
   - EGL surface/context loss
   - 50k UI monkey events
   - 30-minute session with PSS monitoring

### Current State of Lifecycle Code
- `CaptureSessionState.java`: State machine implemented (IDLE→CONSENT→CAPTURING→RESIZING→SUSPENDED→STOPPING)
- `CaptureService.java`: MediaProjection callbacks, resize handling, visibility checks
- `MotionOverlay.java`: WindowManager overlay with idempotent cleanup
- `GlContext.java`/`GlProgram.java`: GPU fence completion tracking

### What Requires User's Device for M2
- Actual crash/ANR testing on real hardware
- EGL surface loss recovery validation  
- PSS/memory leak detection (requires adb)
- Thermal state monitoring via PowerManager
- Real-world MediaProjection lifecycle scenarios

## Required from User to Proceed with M2
1. Physical Android device connected via USB or ADB
2. Permission to run `adb` commands for testing
3. Logcat access for crash/ANR diagnosis
4. Optionally: a test app/game to capture (or use built-in demo)

## Commands for Device Testing
```bash
# Build APK if needed
./gradlew :app:assembleDebug

# Install on device
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Run 50 start/stop cycles
for i in $(seq 1 50); do adb shell am start -n dev.lsiwo.motionfg/.MainActivity; sleep 2; adb shell am stop -p dev.lsiwo.motionfg; done

# Check for crashes  
adb logcat | grep -E "AndroidRuntime:.*FATAL\|MotionEngine.*Exception\|CaptureService.*Exception"

# Run UI monkey stress test
adb shell monkey -v --throttle 500 --events 50000 dev.lsiwo.motionfg

# Monitor memory usage during capture session  
adb shell "ps -A | grep motionfg | awk '{print $2}' | xargs -I{} adb shell 'cat /proc/{}/'"
```

## Red Line Compliance
- [x] No format/rm -rf outside build/tmp directories
- [x] Personal files untouched
- [x] keystores/passwords/tokens not logged or committed  
- [x] No INTERNET permission in manifest
- [x] No telemetry/analytics/network calls to APK

---
