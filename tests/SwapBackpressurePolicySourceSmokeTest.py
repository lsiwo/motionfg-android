#!/usr/bin/env python3
"""Source guards for adaptive EGL swap backpressure handling."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/SwapBackpressurePolicy.java").read_text(encoding="utf-8")
TEST = (ROOT / "tests/SwapBackpressurePolicySmokeTest.java").read_text(encoding="utf-8")

for token in (
    "private final SwapBackpressurePolicy swapBackpressure = new SwapBackpressurePolicy()",
    "swapBackpressure.reset()",
    "swapBackpressure.requiresStaging()",
    "swapBackpressure.observe(",
    "private void observeSwapBackpressure(long swapDurationNs)",
    "observeSwapBackpressure(swapDurationNs)",
    "switching to display-paced staging",
    "returning to direct EGL presentation",
):
    if token not in ENGINE:
        raise SystemExit(f"Swap backpressure integration guard failed: missing {token!r}")

if "swapBackpressure.requiresStaging()" not in ENGINE.split("private void updatePresentationMode", 1)[1].split("private void initializePerformanceHintSession", 1)[0]:
    raise SystemExit("Presentation mode selection does not honor swap backpressure state")

for token in (
    "ENTER_PERIODS = 1.50f",
    "EXIT_PERIODS = 0.65f",
    "ENTER_SAMPLES = 3",
    "EXIT_SAMPLES = 90",
    "RECOVERY_DWELL_MS = 3_000L",
    "averageSwapMs += EMA_WEIGHT * (sampleMs - averageSwapMs)",
):
    if token not in POLICY:
        raise SystemExit(f"Swap backpressure policy guard failed: missing {token!r}")

for token in (
    "single hitch is ignored",
    "sustained swap stalls enable staging",
    "recovery requires the full sample window",
    "stable recovery returns to direct mode",
):
    if token not in TEST:
        raise SystemExit(f"Swap backpressure test coverage missing: {token!r}")

print("Swap backpressure source guard passed: hysteretic staging, direct-mode recovery, and regression coverage.")
