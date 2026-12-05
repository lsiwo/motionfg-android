#!/usr/bin/env python3
"""Regression tests for the offline MotionFG profile comparison CLI."""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / "tools/analyze_render_profile.py"
FIXTURES = ROOT / "tests/fixtures/render-profile"

with tempfile.TemporaryDirectory() as tmp:
    output = Path(tmp) / "result.json"
    command = [sys.executable, str(TOOL), "--baseline", str(FIXTURES / "baseline.log"),
               "--candidate", str(FIXTURES / "candidate.log"), "--json"]
    result = subprocess.run(command, check=True, capture_output=True, text=True, encoding="utf-8")
    data = json.loads(result.stdout)
    assert data["baseline"]["windows"] == 3
    assert data["candidate"]["windows"] == 3
    assert data["stages"]["motion"]["avg_ms"]["delta"] < 0
    assert data["stages"]["gpuComplete"]["avg_ms"]["delta"] < 0
    assert data["stages"]["motion"]["worst_window_p95_bucket"]["delta_bucket_steps"] < 0
    assert data["pressure"]["missed"]["delta"] < 0
    assert "not a global p95" in subprocess.run(
        [sys.executable, str(TOOL), "--baseline", str(FIXTURES / "baseline.log"),
         "--candidate", str(FIXTURES / "candidate.log")],
        check=True, capture_output=True, text=True, encoding="utf-8").stdout
    invalid = subprocess.run([sys.executable, str(TOOL), "--baseline", str(FIXTURES / "baseline.log"),
                              "--candidate", str(Path(tmp) / "missing.log")],
                             capture_output=True, text=True, encoding="utf-8")
    assert invalid.returncode == 2 and "File not found" in invalid.stderr
print("Render profile comparison tool smoke test passed (synthetic parser fixtures only).")
