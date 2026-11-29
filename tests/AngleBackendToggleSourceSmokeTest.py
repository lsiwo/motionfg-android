#!/usr/bin/env python3
"""Source guards for the reversible Android ANGLE/Vulkan screening helper."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / "tools/Set-MotionFG-ANGLE.ps1").read_text(encoding="utf-8")
CAPTURE = (ROOT / "tools/Capture-MotionFGProfile.ps1").read_text(encoding="utf-8")
DOC = (ROOT / "docs/history/milestones/M5.2-VULKAN-DECISION-GATE-RU.md").read_text(encoding="utf-8")

for token in (
    "ValidateSet('Enable', 'Restore')",
    "ro.build.version.sdk",
    "if ($Sdk -lt 35)",
    "angle-settings-backup.json",
    "previousPackages",
    "previousValues",
    "get-serialno",
    "Restore-OriginalSettings",
    "angle_gl_driver_selection_pkgs",
    "angle_gl_driver_selection_values",
    "Automatic rollback failed",
    "refusing to overwrite",
    "refusing to guess the previous device settings",
):
    if token not in SCRIPT:
        raise SystemExit(f"ANGLE helper safety guard failed: missing {token!r}")

for token in ("GraphicsBackend", "device-default", "angle", "graphics.renderer", "graphics.renderer_observed", "ANGLE"):
    if token not in CAPTURE:
        raise SystemExit(f"Profile metadata guard failed: missing {token!r}")

for token in ("не выполнять", "ANGLE", "SurfaceTexture", "gpuComplete", "M4.23", "baseline"):
    if token.lower() not in DOC.lower():
        raise SystemExit(f"Vulkan decision document is incomplete: missing {token!r}")

if "settings put" in CAPTURE or "settings delete" in CAPTURE:
    raise SystemExit("Profile capture utility must remain read-only; ANGLE device settings belong in the separate reversible helper")

print("ANGLE/Vulkan evaluation source guard passed (reversible settings, API gate, renderer identity and read-only capture).")
