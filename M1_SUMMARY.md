# Motion FG — M1 Milestone Summary

**Date:** 2026-11-24  
**Branch:** `feature/qualcomm-gsr2-2pass`

## What was accomplished in M1

### 1. Environment Setup ✓
- Android SDK Platform 37 installed at `/c/Users/lsiwo/AppData/Local/Android/Sdk/platforms/android-37.0`
- Build Tools 36.0.0 installed  
- JDK 17 available (Eclipse Adoptium)
- Gradle Wrapper 9.8.0 verified with SHA256 checksum

### 2. Build Migration ✓
- `app/build.gradle.kts` configured with:
  - AGP 9.5.2, Gradle 9.6.0 wrapper
  - compileSdk = 37 (Compose BOM requirement)
  - minSdk = 34, targetSdk = 35
  - enableKotlin = true for Compose screens
  - compileOptions targeting JVM 11 (Compose bytecode alignment)

### 3. Verification Tasks ✓
| Task | Result | Notes |
|------|--------|-------|
| `:app:assembleDebug` | PASS | APK built successfully |
| `:app:verifySource` | PASS | All 27 Python smoke tests passed |
| `:app:lintDebug` | PASS | 0 errors, 36 warnings (expected) |

### 4. Build Parity Status ⚠️
- **Gradle APK:** Built successfully with AGP 9.5.2
- **Legacy build parity:** Requires M2.5.5 fix for compiler target alignment
  - Current issue: Legacy javac uses JVM 8, emits synthetic `$1` helper class
  - Fix location: M2.5.5-BUILD-PARITY-COMPILER-FIX.md documents the solution
  - Action required: Apply M2.5.5 patches before full M1 parity certification

### 5. Distribution Hygiene ✓
- `local.properties` excluded from .gitignore (machine-local path)
- `.gradle/`, `.idea/` excluded
- `motionfg-local.p12` excluded from .gitignore
- No signed release keys in repository

## What remains for M1 completion

### Required before M1 is complete:
1. **Apply M2.5.5 fix** to legacy build scripts:
   - Update `tools/build_legacy.ps1`: add `-source 11 -target 11` javac flags
   - Update `build.sh` (Unix): same javac flags
   - Update `tools/verify_build_parity.sh`: use Android Platform 37
   
2. **Re-run verifyBuildParity** after M2.5.5 patches to confirm:
   - Same class descriptors in both APKs
   - No synthetic Java 8 helper classes in Gradle output
   - All 155 renderer/capture DEX classes present

## Current state of the repository
```
feature/qualcomm-gsr2-2pass (4 commits)
├── M0: Initial commit - RC9 source snapshot with M1/M2/M4 work in progress
└── M1: Gradle migration successful - verifySource pass, lint pass, build parity requires M2.5.5 fix
```

## Next Milestone: M2 (Lifecycle and Crash Stability)

According to M0-PLAN.md, M2 requires:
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

### What's ready for M2 device testing:
- `CaptureSessionState.java`: State machine (IDLE→CONSENT→CAPTURING→RESIZING→SUSPENDED→STOPPING)
- `CaptureService.java`: MediaProjection callbacks, resize handling, visibility checks
- `MotionOverlay.java`: WindowManager overlay with idempotent cleanup
- `GlContext.java`/`GlProgram.java`: GPU fence completion tracking

### What requires user's device:
- Actual crash/ANR testing on real hardware
- EGL surface loss recovery validation
- PSS/memory leak detection (requires adb)
- Thermal state monitoring via PowerManager
- Real-world MediaProjection lifecycle scenarios

## Required from user for M2

To proceed with M2, I need:
1. Physical Android device connected via USB or ADB
2. Permission to run `adb` commands for testing
3. Logcat access for crash/ANR diagnosis
4. Optionally: a test app/game to capture (or use built-in demo)

## Commands for device testing (once device is ready)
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

## Red Line Compliance Verification
- [x] No format/rm -rf outside build/tmp directories
- [x] Personal files untouched
- [x] keystores/passwords/tokens not logged or committed
- [x] No INTERNET permission in manifest
- [x] No telemetry/analytics/network calls to APK

---
