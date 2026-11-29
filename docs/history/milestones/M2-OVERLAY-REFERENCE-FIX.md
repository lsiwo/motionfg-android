# M2 Increment 1 — AccessibilityService reference and teardown

## Scope

This increment removes the static strong reference to `MotionOverlay` and makes
overlay teardown idempotent. It does not yet migrate the UI to Compose or
replace the capture lifecycle with the complete session state machine.

## Changes

- `MotionOverlay.active` is replaced with a synchronized
  `WeakReference<MotionOverlay>` and `getActive()` accessor.
- `MainActivity` and `CaptureService` use the accessor. Asynchronous callbacks
  take one local service snapshot before invoking it, avoiding check-then-fetch
  races.
- `onUnbind()` / `onDestroy()` clear the active reference only if it still
  refers to that service instance, always detach that instance's windows, and
  stop capture only when this instance was the active service.
- `hide()` is idempotent and clears `WindowManager`, `DisplayManager`, layout,
  callback, and view references after attempting window detachment.
- A source-level regression test rejects a return to a static strong
  `AccessibilityService` field or old call sites.

## Validation

`bash verify.sh` passes on this source tree, including the new overlay lifecycle
source guard, all existing Java smoke tests, and Python shader/algorithm checks.
Python syntax and shell syntax checks also pass.

Actual Android lint/compile and device lifecycle tests (rapid accessibility
service enable/disable, repeated capture start/stop, rebind, and `dumpsys
window` leak inspection) remain required. This environment does not contain an
Android SDK or Windows PowerShell.

## Not changed

No shader, optical-flow, interpolation, pacing, color conversion, or video
export code was changed. The EGL surface detach wait and the full CaptureService
session state machine remain subsequent M2 work.
