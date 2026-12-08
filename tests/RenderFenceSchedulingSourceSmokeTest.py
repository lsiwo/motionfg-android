#!/usr/bin/env python3
"""Guards shared, non-blocking render-fence polling and completion-driven scheduler resumption."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")

available_start = VIDEO.index("boolean renderAvailable()")
available_end = VIDEO.index("/** Poll both in-flight slots", available_start)
available = VIDEO[available_start:available_end]
if "renderFences[renderFenceIndex] == 0L" not in available:
    raise SystemExit("Render availability must inspect the already-polled write-slot fence state")
if "pollRenderFence(" in available or "glClientWaitSync(" in available:
    raise SystemExit("renderAvailable() must not perform a second GL fence wait")

tick_start = ENGINE.index("private void drawTick(long now)")
tick_end = ENGINE.index("private void reportPipelineHeartbeat", tick_start)
tick = ENGINE[tick_start:tick_end]
if "pollGpuCompletionNow(false);" not in tick:
    raise SystemExit("drawTick must use the shared GPU poll without scheduling a duplicate draw")
if "gpu.pollCompletedRenderFrames(pipelineProfiler);" in tick:
    raise SystemExit("drawTick must not duplicate the shared fence poll")
if "gpu.renderAvailable()" not in tick:
    raise SystemExit("drawTick must check slot readiness after polling")
blocked_start = tick.index("if (!renderReady)")
blocked_end = tick.index("return;", blocked_start)
if "requestDraw()" in tick[blocked_start:blocked_end]:
    raise SystemExit("A blocked draw tick must not create a second short-interval retry loop")
if "renderRetryAt" in ENGINE:
    raise SystemExit("The duplicate 1–2 ms render retry state must be removed")

rate_start = ENGINE.index("private void reportRates()")
rate_end = ENGINE.index("private void drawTick(long now)", rate_start)
rates = ENGINE[rate_start:rate_end]
if "pollGpuCompletionNow(true);" not in rates:
    raise SystemExit("FPS reporting must use the shared GPU poll and resume a newly available slot")
if "gpu.pollCompletedRenderFrames(pipelineProfiler);" in rates:
    raise SystemExit("FPS reporting must not poll the same fences independently")

if "private final Runnable fencePoll = () -> pollGpuCompletion(true);" not in ENGINE:
    raise SystemExit("The bounded fence timer must resume scheduling after completion")
shared_start = ENGINE.index("private void pollGpuCompletionNow(boolean resumeWhenReady)")
shared_end = ENGINE.index("private boolean present(", shared_start)
shared = ENGINE[shared_start:shared_end]
if shared.index("handler.removeCallbacks(fencePoll)") > shared.index("pollGpuCompletion(resumeWhenReady)"):
    raise SystemExit("An already scheduled fence poll must be cancelled before the shared poll")
if shared.count("gpu.pollCompletedRenderFrames(pipelineProfiler);") != 1:
    raise SystemExit("Only the shared GPU completion method may poll render fences")
poll_start = shared.index("private void pollGpuCompletion(boolean resumeWhenReady)")
poll = shared[poll_start:]
for token in (
    "boolean renderWasBlocked = !gpu.renderAvailable();",
    "boolean renderAvailable = gpu.renderAvailable();",
    "resumeWhenReady && renderWasBlocked && renderAvailable",
    "(pacer.hasWork() || repaint)",
    "requestDraw();",
):
    if token not in poll:
        raise SystemExit(f"Completion-driven scheduler resumption is missing {token!r}")

print("Render-fence scheduling guard passed: one shared non-blocking poll path resumes blocked rendering without a duplicate 1–2 ms retry loop.")

latest = ENGINE.split("private void presentLatest()", 1)[1].split("private void recordPresentedInterval()", 1)[0]
blocked = latest.split("if (!gpu.renderAvailable()) {", 1)[1].split("return;", 1)[0]
assert "scheduleGpuFencePoll();" in blocked and "choreographer.postFrameCallback(displayFrame);" in blocked
assert "stageDirty = false" not in blocked and "gpu.copyStage()" not in blocked
assert "if (!renderAvailable()) throw new IllegalStateException" in VIDEO
