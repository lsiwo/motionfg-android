#!/usr/bin/env python3
"""Guards the integration between scheduled output ticks and GPU deadline gating."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/FrameDeadlinePolicy.java").read_text(encoding="utf-8")

draw_start = SOURCE.index("private void drawTick(")
draw_end = SOURCE.index("private void reportPipelineHeartbeat()", draw_start)
draw_tick = SOURCE[draw_start:draw_end]

present_start = SOURCE.index("private boolean present(")
present_end = SOURCE.index("private void recordPresentedInterval()", present_start)
present = SOURCE[present_start:present_end]

for token in (
    "FrameDeadlinePolicy.nextPresentationDeadline(",
    "now, effectiveTargetFps()",
    "present(previous, pacer.target, pacer.time, staged, presentationDeadlineNs)",
    "present(FramePacer.NONE, pacer.front, 1f, staged, presentationDeadlineNs)",
):
    if token not in draw_tick:
        raise SystemExit(f"Scheduled frame deadline integration is missing: {token}")

if draw_tick.index("FrameDeadlinePolicy.nextPresentationDeadline(") > draw_tick.index("gpu.estimate("):
    raise SystemExit("Presentation deadline must be anchored before motion estimation work")

for token in ("long presentationDeadlineNs", "presentationDeadlineNs, maxSourceAgeNs"):
    if token not in present:
        raise SystemExit(f"Absolute deadline is not forwarded into the generation path: {token}")

if "presentStartedNs + frameBudgetNs" in present or "long presentStartedNs" in present:
    raise SystemExit("GPU deadline must not be restarted immediately before submission")

if "SECOND / Math.max(15, effectiveTargetFps())" in present:
    raise SystemExit("Frame budget must be calculated from the scheduled tick outside present()")

if "frameStartNanos + periodNanos" not in POLICY or "Long.MAX_VALUE - periodNanos" not in POLICY:
    raise SystemExit("FrameDeadlinePolicy must use the tick anchor and saturating addition")

print("Presentation deadline source checks passed: work before GPU submission remains inside the scheduled frame budget.")
