#!/usr/bin/env python3
"""Source guard for optional Android PerformanceHintManager integration."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
SERVICE = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
DEMO = (ROOT / "app/kotlin/dev/lsiwo/motionfg/DemoActivity.kt").read_text(encoding="utf-8")

for token in (
    "PerformanceHintManager performanceHintManager",
    "createHintSession(new int[] { tid }, target)",
    "worker.getThreadId()",
    "session.updateTargetWorkDuration(target)",
    "session.reportActualWorkDuration(actualDurationNs)",
    "System.nanoTime() - adpfStartedNs",
    'disablePerformanceHintSession("target update failed"',
    'disablePerformanceHintSession("work-duration report failed"',
    "closePerformanceHintSession();",
):
    if token not in ENGINE:
        raise SystemExit(f"PerformanceHintManager source guard failed: missing {token!r}")
if "getSystemService(PerformanceHintManager.class)" not in SERVICE:
    raise SystemExit("CaptureService must pass the optional platform ADPF manager")
if "getSystemService(PerformanceHintManager::class.java)" not in DEMO:
    raise SystemExit("DemoActivity must pass the optional platform ADPF manager")
if "PerformanceHintManager" not in ENGINE.split("private void refreshHint()", 1)[0]:
    raise SystemExit("MotionEngine must keep the hint manager optional at construction")
print("PerformanceHintManager source guard passed: optional session, GPU-thread ownership, per-tick durations, target updates and teardown.")
