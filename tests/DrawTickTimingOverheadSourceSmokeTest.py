#!/usr/bin/env python3
"""Guard inactive draw ticks before clock sampling and keep active timing reads shared."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
start = ENGINE.index("private void drawTick(long now) {")
end = ENGINE.index("\n    /**", start)
body = ENGINE[start:end]
entry = body[:body.index("        if (adaptive && now > 0L)")]
assert "requested = false;" in entry
assert entry.index("requested = false;") < entry.index("System.nanoTime()")
assert "if (closed || !surfaceActive || suspended || window == null) return;" in entry
assert entry.count("System.nanoTime()") == 1, (
    "drawTick must reuse one entry timestamp for tick and ADPF timing")
assert "long tickStartedNs = System.nanoTime();" in entry
assert "long adpfStartedNs = tickStartedNs;" in entry
finally_start = body.index("        } finally {")
finally_body = body[finally_start:]
assert "long tickFinishedNs = System.nanoTime();" in finally_body
assert "tickFinishedNs - tickStartedNs" in finally_body
assert "tickFinishedNs - adpfStartedNs" in finally_body
assert "System.nanoTime() - tickStartedNs" not in finally_body
assert "System.nanoTime() - adpfStartedNs" not in finally_body
assert "if (gpu != null) gpu.finishTimingPollCycle();" in finally_body, (
    "drawTick must close the GPU timing-poll reuse window every frame")
print("drawTick timing guard passed: shared entry/exit clock samples and bounded GPU poll reuse.")
