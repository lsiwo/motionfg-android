#!/usr/bin/env python3
"""Guards the coalesced, non-duplicating render-fence completion path."""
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
if "pollGpuCompletionNow();" not in tick:
    raise SystemExit("drawTick must use the shared GPU completion poll")
if "gpu.pollCompletedRenderFrames();" in tick:
    raise SystemExit("drawTick must not duplicate the shared fence poll")
if "gpu.renderAvailable()" not in tick:
    raise SystemExit("drawTick must check slot readiness after polling")

rate_start = ENGINE.index("private void reportRates()")
rate_end = ENGINE.index("private void drawTick(long now)", rate_start)
rates = ENGINE[rate_start:rate_end]
if "pollGpuCompletionNow();" not in rates:
    raise SystemExit("FPS reporting must use the shared GPU completion poll")
if "gpu.pollCompletedRenderFrames();" in rates:
    raise SystemExit("FPS reporting must not poll the same fences independently")

shared_start = ENGINE.index("private void pollGpuCompletionNow()")
shared_end = ENGINE.index("private boolean present(", shared_start)
shared = ENGINE[shared_start:shared_end]
if shared.index("handler.removeCallbacks(fencePoll)") > shared.index("pollGpuCompletion(scheduleFollowUp);"):
    raise SystemExit("An already scheduled fence poll must be cancelled before the shared poll")
if shared.count("gpu.pollCompletedRenderFrames();") != 1:
    raise SystemExit("Only the shared GPU completion method may poll render fences")
if "gpu.pollCompletedRenderFrames();" not in shared:
    raise SystemExit("The shared GPU completion method must poll both fence slots")

print("Render-fence scheduling guard passed: frame ticks and FPS reporting share one bounded poll path.")
