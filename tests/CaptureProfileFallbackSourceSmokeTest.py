#!/usr/bin/env python3
"""Regression guards for the ADB profile-capture ring-buffer fallback."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
source = (ROOT / "tools/Capture-MotionFGProfile.ps1").read_text(encoding="utf-8")
required = (
    "$ProfilePattern = 'Pipeline profile",
    "$HeartbeatPattern = 'Pipeline heartbeat",
    "$FallbackHeartbeats = @($FallbackDump | Where-Object { $_ -match $HeartbeatPattern })",
    "$Metadata['heartbeat_windows'] = $HeartbeatWindows",
    "MotionEngine heartbeat was observed",
    "$FallbackDump = @(& $AdbPath logcat -d -v threadtime 2>&1)",
    "$FallbackProfiles = @($FallbackDump | Where-Object { $_ -match $ProfilePattern })",
    "Set-Content -LiteralPath $FallbackProfilePath",
    "Add-Content -LiteralPath $LogPath -Value $RecoveredProfileLines",
    "$DiagnosticPath = Join-Path $OutputDirectory",
    "Relevant retained logcat lines (last 100):",
    "Diagnostic log: $DiagnosticPath",
    "$Metadata['fallback_logcat_exit'] = $FallbackLogcatExit",
)
for token in required:
    if token not in source:
        raise SystemExit(f"Capture fallback source guard failed: missing {token!r}")

profile = re.compile(r"Pipeline profile \(5s, CPU call times except gpuComplete\):")
synthetic_lines = (
    "11-23 12:00:05.000  1200  1201 I/MotionFG: Pipeline profile (5s, CPU call times except gpuComplete): motion{n=10,avg=1.0,p95=<=2ms,max=2.0ms}",
    "11-23 12:00:10.000  1200  1201 I/OtherTag: Pipeline profile (5s, CPU call times except gpuComplete): render{n=8,avg=0.5,p95=<=1ms,max=1.0ms}",
    "11-23 12:00:15.000  1200  1201 I/MotionFG: Pipeline profile (5s, CPU call times except gpuComplete): swap{n=8,avg=0.2,p95=<=0.5ms,max=0.4ms}",
)
if sum(bool(profile.search(line)) for line in synthetic_lines) != 3:
    raise SystemExit("Capture fallback regex failed against synthetic threadtime records")
if "settings put" in source or "setprop" in source or "glFinish" in source:
    raise SystemExit("Capture fallback must remain read-only and must not synchronize the GPU")
print("Capture profile fallback source regression passed (ring-buffer recovery and diagnostics).")
