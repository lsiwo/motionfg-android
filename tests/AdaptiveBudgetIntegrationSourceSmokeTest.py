#!/usr/bin/env python3
"""Guards M3.2 display-aware scheduling and multi-signal adaptive feedback."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
PACER = (ROOT / "app/java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
GPU = (ROOT / "app/java/dev/lsiwo/motionfg/GpuBudgetController.java").read_text(encoding="utf-8")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/AdaptiveBudgetPolicy.java").read_text(encoding="utf-8")

for token in (
    "private int currentDisplayRefreshFps()",
    "AdaptiveBudgetPolicy.activeTargetFps(targetFps, currentDisplayRefreshFps(), capacity)",
    "AdaptiveBudgetPolicy.hintFps(targetFps, capacity)",
    "if (refreshChanged && adaptive) pacer.setAdaptive(true, effectiveTargetFps())",
    "pacer.takeMissedOutputDeadlines()",
    "pacer.takeReplacedPendingSourceFrames()",
    "updateAdaptiveMotionDensity(completionLatencyMs, missedDeadlines, replacedSourceFrames)",
    "AdaptiveBudgetPolicy.budgetFps(adaptive, targetFps, inputRate, factor,",
):
    if token not in ENGINE:
        raise SystemExit(f"Adaptive integration guard failed: missing {token!r}")

for token in (
    "private long missedOutputDeadlines, replacedPendingSourceFrames",
    "missedOutputDeadlines = saturatingAdd(missedOutputDeadlines, desired - step - 1L)",
    "missedOutputDeadlines = saturatingAdd(missedOutputDeadlines, pendingMissedDeadlines)",
    "desired - step - 1L",
    "if (pending != NONE) replacedPendingSourceFrames = saturatingAdd(replacedPendingSourceFrames, 1L)",
    "long takeMissedOutputDeadlines()",
    "long takeReplacedPendingSourceFrames()",
):
    if token not in PACER:
        raise SystemExit(f"FramePacer pressure telemetry guard failed: missing {token!r}")

for token in (
    "long missedDeadlines",
    "long replacedSourceFrames",
    "boolean deadlinePressure = missedDeadlines > 0L || replacedSourceFrames > 0L",
    "missedDeadlines >= 2L || replacedSourceFrames >= 2L",
):
    if token not in GPU:
        raise SystemExit(f"GPU budget multi-signal guard failed: missing {token!r}")

for token in (
    "static int hintFps(int requestedFps, float maxRefreshRate)",
    "static int activeTargetFps(int requestedFps, float currentRefreshRate, float maxRefreshRate)",
    "static int budgetFps(boolean adaptive, int requestedFps, int sourceFps, int factor,",
    "return clamp(Math.min(hint, Math.min(current, maximum)), MIN_FPS, MAX_FPS)",
):
    if token not in POLICY:
        raise SystemExit(f"Display-aware budget policy guard failed: missing {token!r}")

print("Adaptive budget integration guard passed: live display cadence, supported-mode hints, missed deadlines and replaced-source feedback.")
