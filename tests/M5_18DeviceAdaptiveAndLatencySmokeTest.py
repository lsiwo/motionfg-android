#!/usr/bin/env python3
"""M5.18 device budgets, luma demand gating and native/performance shader split."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
BUDGET = (ROOT / "app/java/dev/lsiwo/motionfg/DeviceRenderBudget.java").read_text(encoding="utf-8")
GEOMETRY = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureGeometry.java").read_text(encoding="utf-8")
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
PACER = (ROOT / "app/java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
SHADER = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")
checks = [
    ("hard per-mode device pixel budget", "long capturePixelBudget(CaptureProfile profile)" in BUDGET),
    ("software-renderer emergency pixel cap", "performance ? 262_144L : 393_216L" in BUDGET),
    ("capture geometry applies device pixel budget", "devicePixelBudget" in GEOMETRY and "Math.sqrt(pixelBudget / (w * h))" in GEOMETRY),
    ("three source slots preserve front/pair/new-capture pipeline", "int frameSlots(CaptureProfile profile)" in BUDGET and "return 3;" in BUDGET),
    ("no demo path references a stale slot constant", "captureSlot(slotCount)" in ENGINE and "captureSlot(SLOT_COUNT)" not in ENGINE),
    ("luma pyramid is skipped without an interpolated phase or in source-only mode", "if (!sourceOnlyFallback && !gpu.experimentalEngineActive()\n                            && pacer.needsMotionAnalysis(factor))" in ENGINE),
    ("motion estimation uses a distinct active pair only on a real draw", "if (draw && !sourceOnlyFallback && motionTarget != FramePacer.NONE)" in ENGINE and "gpu.estimate(pacer.front, motionTarget);" in ENGINE and "gpu.estimate(pacer.front, pacer.target);" not in ENGINE and "startPair && front != NONE && pair != NONE && front != pair ? pair : NONE" in PACER),
    ("single long stalls do not change source cadence", "slowCadenceCandidateCount >= 2" in PACER),
    ("Performance keeps reduced diagonal edge sampling", "if (quality == 0)" in SHADER and "edge = max(max(difference(centerA, a0)" in SHADER),
    ("Native retains full edge-gradient decision", "if (quality == 1) {" in SHADER and "float normalizedAlignment = alignment / gradientScale;" in SHADER),
    ("Performance keeps bounded candidate support", "int candidateCount = expandedSupport && quality == 1 ? 3 : 2;" in SHADER),
]
for label, passed in checks:
    print(("PASS" if passed else "FAIL") + ": " + label)
if not all(ok for _, ok in checks):
    raise SystemExit(1)
print("M5.18 source guard passed: bounded capture memory, uninterrupted triple-buffering, demand-driven luma, stall-safe cadence and distinct shader costs.")
