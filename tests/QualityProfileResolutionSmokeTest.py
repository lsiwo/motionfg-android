#!/usr/bin/env python3
"""Checks the Native/Performance capture and analysis resolution contract."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
PROFILE = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureProfile.java").read_text(encoding="utf-8")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/GenerationModePolicy.java").read_text(encoding="utf-8")
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
SETTINGS = (ROOT / "app/java/dev/lsiwo/motionfg/RenderSettings.java").read_text(encoding="utf-8")
UI = (ROOT / "app/java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
OVERLAY = (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
VIDEO_EXPORT = (ROOT / "app/java/dev/lsiwo/motionfg/VideoExport.java").read_text(encoding="utf-8")
VIDEO_ACTIVITY = (ROOT / "app/kotlin/dev/lsiwo/motionfg/VideoActivity.kt").read_text(encoding="utf-8")
LEGACY_MAIN = (ROOT / "legacy/java/dev/lsiwo/motionfg/MainActivity.java").read_text(encoding="utf-8")
LEGACY_VIDEO = (ROOT / "legacy/java/dev/lsiwo/motionfg/VideoActivity.java").read_text(encoding="utf-8")
COMPOSE = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8")
checks = [
    ("three profiles", "BALANCED(4, 94)" in PROFILE and "NATIVE(0, 100)" in PROFILE and "PERFORMANCE(3, 85)" in PROFILE),
    ("legacy Quality/Balanced migrate to Native", "storedValue == PERFORMANCE_ID ? PERFORMANCE : NATIVE" in PROFILE),
    ("Native baseline uses 6-pixel fine grid", "? 12 : 6" in POLICY),
    ("Native baseline uses 32-pixel coarse grid", "? 38 : 32" in POLICY),
    ("Native analysis cap is device-aware", "deviceBudget.analysisShortSideCap(processingProfile)" in VIDEO),
    ("Performance analysis cap is device-aware", "performance ? 900 :" in (ROOT / "app/java/dev/lsiwo/motionfg/DeviceRenderBudget.java").read_text(encoding="utf-8")),
    ("Performance scale decreases on weak devices", "case TIER_EXTREME: return performance ? 36 : 52" in (ROOT / "app/java/dev/lsiwo/motionfg/DeviceRenderBudget.java").read_text(encoding="utf-8")),
    ("UI exposes three presets", "stringResource(R.string.quality), stringResource(R.string.spatial_balanced), stringResource(R.string.performance)" in COMPOSE),
    ("UI no longer exposes the independent motion-quality switch", "Ui.motionLabels()" not in COMPOSE),
    ("legacy motion preferences use explicit migration constants", "LEGACY_PRECISE" in SETTINGS and "LEGACY_FAST" in SETTINGS),
    ("both preferences and intents default safely to Native-compatible legacy data", SETTINGS.count("LEGACY_PRECISE)") >= 2),
    ("same-mode reselection reuses prepared GPU textures", "activateMotionGrid(minPreparedAdaptiveTier())" in VIDEO),
    ("Java overlay selector contains three public modes", "int[] ids = { CaptureProfile.NATIVE_ID, CaptureProfile.BALANCED_ID, CaptureProfile.PERFORMANCE_ID };" in UI),
    ("game overlay has no independent motion selector", "selectMotionQuality" not in OVERLAY),
    ("video export applies the selected processing mode", "gpu.setProcessingMode(settings.motion, settings.profile);" in VIDEO_EXPORT),
    ("video settings expose only the unified profile field", "val profile: Int = CaptureProfile.NATIVE_ID" in VIDEO_ACTIVITY and "val motion:" not in VIDEO_ACTIVITY),
    ("legacy game screen has no independent motion selector", "motionLabels()" not in LEGACY_MAIN and "motion_profile" not in LEGACY_MAIN),
    ("legacy video screen uses unified two-mode preferences", "Ui.profiles(this, selectedProfile" in LEGACY_VIDEO and "RenderSettings.PROFILE" in LEGACY_VIDEO and "motionLabels()" not in LEGACY_VIDEO),
    ("extreme hardware still gets a bounded Performance scale", "case TIER_EXTREME: return performance ? 36 : 52" in (ROOT / "app/java/dev/lsiwo/motionfg/DeviceRenderBudget.java").read_text(encoding="utf-8")),
    ("flow allocation retries progressively smaller capture scales", "final int[] reductions = { 100, 86, 74, 62, 50, 40, 32, 25 };" in (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")),
    ("profile changes defer grid work until capture geometry is resized", "gpu.setProcessingMode(motionQuality, profile, sourceWidth <= 0);" in (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")),
    ("source geometry is reconfigured on profile change", "(profileChanged || canvasChanged)" in (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")),
]
for label, passed in checks:
    print(("PASS" if passed else "FAIL") + ": " + label)
if not all(passed for _, passed in checks):
    raise SystemExit(1)
