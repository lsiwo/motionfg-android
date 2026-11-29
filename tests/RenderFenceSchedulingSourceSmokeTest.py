#!/usr/bin/env python3
"""Guards the non-duplicating, completion-first render-fence scheduling path."""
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

start = ENGINE.index("private void drawTick(long now)")
end = ENGINE.index("private void reportPipelineHeartbeat", start)
tick = ENGINE[start:end]
poll = tick.index("gpu.pollCompletedRenderFrames();")
check = tick.index("gpu.renderAvailable()")
if poll > check:
    raise SystemExit("Both render fences must be polled before evaluating write-slot availability")
if tick.count("gpu.pollCompletedRenderFrames();") != 1:
    raise SystemExit("drawTick must perform one bounded both-slot poll per tick")

if "Poll both slots before checking the write slot" not in tick:
    raise SystemExit("The reason for completion-first polling must remain documented")

print("Render-fence scheduling guard passed: one non-blocking poll per slot, no duplicate readiness wait, and fresh readiness evaluation.")
