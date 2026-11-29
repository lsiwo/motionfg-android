#!/usr/bin/env python3
"""Regression guards for M4.25 idle/profile heartbeat diagnostics."""
from pathlib import Path
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from analyze_render_profile import ProfileError, parse_log

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
CAPTURE = (ROOT / "tools/Capture-MotionFGProfile.ps1").read_text(encoding="utf-8")

required_engine = (
    "private final Runnable pipelineProfileHeartbeat = this::reportPipelineHeartbeat",
    "handler.postDelayed(pipelineProfileHeartbeat, 5_000L)",
    "private void reportPipelineHeartbeat()",
    "if (closed) return;",
    "Pipeline heartbeat (5s):",
    "Pipeline profile (5s, CPU call times except gpuComplete):",
    r'.append(" engine{surface=").append(surfaceActive ? 1 : 0)',
    r'.append(",window=").append(window != null ? 1 : 0)',
    r'.append(",gpu=").append(gpu != null ? 1 : 0)',
    r'.append(",suspended=").append(suspended ? 1 : 0)',
    r'.append(",demo=").append(demo ? 1 : 0)',
    "if (!closed) handler.postDelayed(pipelineProfileHeartbeat, 5_000L)",
)
for token in required_engine:
    if token not in ENGINE:
        raise SystemExit(f"M4.25 heartbeat guard failed: missing engine token {token!r}")

required_capture = (
    "$HeartbeatPattern = 'Pipeline heartbeat \\(5s\\):'",
    "$HeartbeatWindows = @(Select-String -LiteralPath $LogPath -Pattern $HeartbeatPattern).Count",
    "$FallbackHeartbeatLines = $FallbackHeartbeats.Count",
    "$Metadata['heartbeat_windows'] = $HeartbeatWindows",
    "$Metadata['fallback_heartbeat_lines'] = $FallbackHeartbeatLines",
    "MotionEngine heartbeat was observed",
    "No MotionEngine heartbeat or profiler sample was found",
)
for token in required_capture:
    if token not in CAPTURE:
        raise SystemExit(f"M4.25 heartbeat guard failed: missing capture token {token!r}")

report_start = ENGINE.index("private void reportPipelineHeartbeat()")
report_end = ENGINE.index("private void updateAdaptiveMotionDensity(", report_start)
report = ENGINE[report_start:report_end]
if 'line = new StringBuilder("Pipeline heartbeat (5s): ")' not in report:
    raise SystemExit("Idle heartbeat prefix must remain distinct from measurable profile windows")
if "Log.i(TAG, line.toString())" not in report:
    raise SystemExit("Heartbeat/profile line is not emitted to Android logcat")

# Heartbeats are useful liveness evidence but must not pass the performance-data parser.
heartbeat_only = "\n".join(
    f"11-23 12:00:0{i}.000  1200  1201 I/MotionFG: Pipeline heartbeat (5s): engine{{surface=1,window=1,gpu=1,suspended=0,demo=0,size=1920x1080}}"
    for i in (5, 10, 15)
)
profile_and_heartbeat = heartbeat_only + "\n11-23 12:00:20.000 1200 1201 I MotionFG: Pipeline profile (5s, CPU call times except gpuComplete): tick{n=100,avg=0.4,p95=<=1,max=1.2ms}"
with tempfile.TemporaryDirectory(prefix="motionfg-m425-heartbeat-") as temp_dir:
    path = Path(temp_dir) / "heartbeat.log"
    path.write_text(heartbeat_only, encoding="utf-8")
    try:
        parse_log(path)
    except ProfileError:
        pass
    else:
        raise SystemExit("Heartbeat-only log was incorrectly accepted as performance data")
    path.write_text(profile_and_heartbeat, encoding="utf-8")
    parsed = parse_log(path)
    if parsed["windows"] != 1 or parsed["stages"].get("tick", {}).get("samples") != 100:
        raise SystemExit("Heartbeat records polluted the profiler sample parser")

print("M4.25 profiler heartbeat source regression passed (idle evidence remains distinct from measured windows).")
