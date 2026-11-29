#!/usr/bin/env python3
"""Source guards for the Windows ADB profile-capture utility."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / "tools/Capture-MotionFGProfile.ps1").read_text(encoding="utf-8")
for token in (
    "ValidateSet('baseline', 'candidate')", "ValidateRange(30, 3600)",
    "get-state", "build.fingerprint", "display.peak_refresh_rate",
    "dumpsys", "Start-Process", "logcat', '-v', 'threadtime', '-s', 'MotionFG:I",
    "Pipeline profile", "ProfilerWindows -lt 3", "-thermal.txt",
    "logcat -d -v threadtime", "FallbackProfilePath", "DiagnosticPath",
    "Pipeline heartbeat", "fallback_heartbeat_lines",
    "Join-Path $CaptureRoot $Label", "GraphicsBackend", "graphics.backend",
    "graphics.renderer", "OpenGL renderer:", "ANGLE was requested",
):
    if token not in SCRIPT:
        raise SystemExit(f"Device capture source guard failed: missing {token!r}")
if "glFinish" in SCRIPT or "setprop" in SCRIPT or "settings put" in SCRIPT:
    raise SystemExit("Capture tool must remain read-only and must not change device tuning")
print("Device profile capture source guard passed (read-only ADB capture and metadata checks).")
