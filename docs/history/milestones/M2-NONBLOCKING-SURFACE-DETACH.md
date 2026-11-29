# M2.2 — Non-blocking Surface detach

## Scope

This increment removes the synchronous wait from `MotionEngine.detachOutput()`.
It does not change interpolation, optical flow, shaders, capture input, or EGL
context creation/recovery policy.

## Changes

- Removed `CountDownLatch` and `TimeUnit` from `MotionEngine`.
- `detachOutput()` now sets the volatile `surfaceActive` flag to `false`
  synchronously, then posts EGL/window detachment to the existing GPU Handler.
- The posted operation checks `closed`, executes `detach()` only on the GPU
  worker, and preserves the existing error path (`fail`).
- A rejected Handler post is logged rather than waiting on the UI thread.
- `close()` still performs `GlVideo.close()` on the GPU worker. Its cleanup now
  uses `finally` to clear the GPU/window/capture callback references and call
  `quitSafely()` even when GL cleanup throws a runtime exception.
- Added `MotionEngineSurfaceDetachSourceSmokeTest.py` and wired it into the
  POSIX and Windows verification runners.

## Ordering and thread ownership

The SurfaceHolder callback no longer waits for an EGL operation. Setting
`surfaceActive = false` immediately prevents `drawTick()` and `presentLatest()`
from submitting additional output. The actual `GlContext.detach()` remains
serialized in the MotionEngine HandlerThread. A subsequent `setOutput()` is
queued on the same Handler, so the detach and attach requests retain FIFO order.

When `close()` races with a queued detach, `closed` causes the detach runnable to
return; the later close runnable owns final GL/EGL resource destruction.

## Verification

`bash verify.sh` passes, including the new source regression test. That test
checks that `detachOutput()` contains no latch/wait, immediately disables the
output, and posts EGL detachment to the GPU Handler. It also checks that GPU
close remains worker-queued and worker shutdown is in a `finally` block.

No device-side claim is made here. Android Studio/Gradle compilation and device
lifecycle testing must still be run on the Windows development machine.

## Device test checklist

1. Launch Demo, wait for output, rotate the device, and return to the activity.
2. Repeat Demo start/stop 20 times while monitoring main-thread responsiveness.
3. Start capture, hide/show the overlay, then stop capture during active rendering.
4. Recreate the Surface immediately after `surfaceDestroyed` (rapid app switch or
   rotation) and verify the new output attaches after the queued detach.
5. Check `adb logcat -s MotionFG AndroidRuntime:E` for EGL errors or crashes.

This increment does not implement EGL_CONTEXT_LOST recovery. If device logs show
context loss, that is the next dedicated M2.3 investigation rather than something
silently handled by this change.
