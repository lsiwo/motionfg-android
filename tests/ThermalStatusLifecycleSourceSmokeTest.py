#!/usr/bin/env python3
"""Source-level guards for M3.1 Android thermal status wiring and teardown."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVICE = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")

required_service = (
    "PowerManager.OnThermalStatusChangedListener",
    "manager.addThermalStatusListener(listener)",
    "manager.getCurrentThermalStatus()",
    "manager.removeThermalStatusListener(listener)",
    "registerThermalStatusListener();",
    "unregisterThermalStatusListener();",
    "GPU-only adaptive quality remains active",
)
for token in required_service:
    if token not in SERVICE:
        raise SystemExit(f"Thermal service source guard failed: missing {token!r}")

if SERVICE.index("registerThermalStatusListener();") > SERVICE.index("configureCapture(bounds.width(), bounds.height())"):
    raise SystemExit("Thermal listener should be registered during session startup")
if SERVICE.index("unregisterThermalStatusListener();", SERVICE.index("private void beginStopping")) > SERVICE.index("++sizeRequest", SERVICE.index("private void beginStopping")):
    raise SystemExit("Thermal listener must be detached before stopping session callbacks")

required_engine = (
    "private final ThermalBudgetController thermalBudget",
    "void setThermalStatus(int status)",
    "thermalBudget.observeStatus(status, SystemClock.uptimeMillis())",
    "thermalBudget.refresh(SystemClock.uptimeMillis())",
    "thermalBudget.millisUntilNextRecovery(SystemClock.uptimeMillis())",
    "handler.postDelayed(thermalRecovery, delayMs)",
    "Math.max(gpuBudget.tier(), thermalBudget.tier())",
    'applyCombinedAdaptiveTier(true, "GPU context recovered")',
)
for token in required_engine:
    if token not in ENGINE:
        raise SystemExit(f"Thermal engine source guard failed: missing {token!r}")

if "addThermalStatusListener" in ENGINE or "PowerManager" in VIDEO:
    raise SystemExit("Android thermal APIs must stay outside the GPU/GL implementation")
if "setAdaptiveTier(combined)" not in ENGINE:
    raise SystemExit("Combined GPU and thermal tiers are not applied to the renderer")

print("Thermal status source guard passed: startup registration, GPU-thread handoff, combined tiers and listener teardown.")
