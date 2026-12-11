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


# Regression fixtures from the compiled Java profiler's actual log format.
sys.path.insert(0, str(ROOT / "tools"))
from analyze_render_profile import parse_log, ProfileError, compare

prefix = "Pipeline profile (5s, CPU call times except gpuComplete): "
actual = (prefix + "presentInterval{n=100,avg=15.2,p95=<=8ms,max=513.0ms,hist=0:0:0:0:0:95:0:0:4:0:0:0:1} pressure{missed=2,replaced=1,fencesMax=0}\n"
          + prefix + "presentInterval{n=1,avg=16.0,p95=>16ms,max=16.0ms,hist=0:0:0:0:0:0:0:1:0:0:0:0:0}\n")
legacy = prefix + "presentInterval{n=1,avg=10.0,p95=<=16,max=10.0ms}\n"
with tempfile.TemporaryDirectory() as d:
    p = Path(d) / "profile.log"
    def parse(s):
        p.write_text(s, encoding="utf-8")
        return parse_log(p)
    a = parse(actual)
    assert a["stages"]["presentInterval"]["merged_percentile_buckets_ms"] == {"p50":"<=8","p95":"<=32","p99":"<=64"}
    b = parse(legacy)
    assert b["stages"]["presentInterval"]["merged_percentile_buckets_ms"] is None
    assert parse(legacy.replace("p95=<=16,", "p95=<=16ms,"))["stages"] == b["stages"]
    c = parse(actual + legacy)
    assert c["stages"]["presentInterval"]["merged_percentile_buckets_ms"] is None
    assert compare(b,a)["stages"]["presentInterval"]["merged_percentile_buckets_ms"]["baseline"] is None
    assert parse(actual+prefix+"pressure{missed=1,replaced=0,fencesMax=2}\n")["pressure"] == {"missed":3,"replaced":1,"fences_max":2}
    for bad in (
        actual.replace("hist=0:0:0:0:0:95","hist=0:0:0:0:0:94",1),
        actual.replace("p95=<=8ms","p95=<=4ms",1),
        actual.replace("hist=0:0:0:0:0:95","hist=0:0:0:0:95",1),
        actual.replace("hist=0:0:0:0:0:95","hist=0:0:0:0:-95",1),
        actual.replace("pressure{","presentInterval{n=1,avg=1.0,p95=<=1ms,max=1.0ms} pressure{",1),
        actual.replace("pressure{","invalid{n=1,bad} pressure{",1),
        legacy.replace("n=1","n=0"), prefix+"pressure{missed=1,replaced=0,fencesMax=2}\n"):
        try:
            parse(bad)
        except ProfileError:
            pass
        else:
            raise AssertionError("Invalid profiler evidence accepted")
print("Render profile extended histogram: 14 regression checks passed.")

with tempfile.TemporaryDirectory() as d:
    p = Path(d) / "gpu.log"
    gpu = "frameGpu{signalled=1:2:3:4,uncertain=0:0:1:0}"
    paths = "framePaths{sub=1:2:3:4,swap=0:1:2:3,stageReplaced=1,stageDiscarded=2,swapFailed=1}"
    p.write_text(prefix + paths + "\n" + prefix + gpu + "\n", encoding="utf-8")
    report = parse_log(p)
    assert report["frame_paths"]["submission"]["experimental_pass"] == 2
    assert report["frame_gpu"]["signalled"]["fallback"] == 4
    assert report["frame_gpu"]["uncertain"]["legacy_warp_pass"] == 1
    p.write_text(legacy, encoding="utf-8")
    assert parse_log(p)["frame_gpu"] is None
    for bad in (gpu + " " + gpu, gpu.replace("1:2:3:4", "1:2:3"), gpu.replace("0:0:1:0", "-1:0:1:0")):
        p.write_text(prefix + bad + "\n", encoding="utf-8")
        try:
            parse_log(p)
        except ProfileError:
            pass
        else:
            raise AssertionError("Invalid GPU frame accounting accepted")
print("GPU frame accounting parser fixtures passed.")

with tempfile.TemporaryDirectory() as d:
    p = Path(d) / "engine14.log"
    diag = ("engine14Diag{warmSubmit=1,warmDeferred=2,syntheticDraw=2,reuse=1,"
            "latePresent=1,COST_MODEL_WARMING_UP=2,MANDATORY_WORK_EXCEEDS_BUDGET=1}")
    p.write_text(legacy + prefix + paths + " " + diag + "\n"
                 + "Pipeline heartbeat (5s): texture{" + diag + "} engine{engine14=1}\n",
                 encoding="utf-8")
    measured = parse_log(p)
    assert measured["windows"] == 3
    assert measured["engine14"] == {
        "reported_windows": 2,
        "counts": {"warmSubmit": 2, "warmDeferred": 4, "syntheticDraw": 4,
                   "reuse": 2, "latePresent": 2},
        "fallback": {"COST_MODEL_WARMING_UP": 4, "MANDATORY_WORK_EXCEEDS_BUDGET": 2},
    }
    p.write_text(legacy, encoding="utf-8")
    assert compare(parse_log(p), measured)["engine14"]["baseline"] is None
    for bad in (diag + " " + diag, diag.replace("reuse=1", "reuse=3"),
                diag.replace("reuse=1", "reuse=1,reuse=1"),
                diag.replace("latePresent=1,", ""),
                diag.replace("COST_MODEL_WARMING_UP", "UNKNOWN"),
                diag.replace("warmSubmit=1", "warmSubmit=-1"), diag[:-1]):
        p.write_text(prefix + paths + " " + bad + "\n", encoding="utf-8")
        try:
            parse_log(p)
        except ProfileError:
            pass
        else:
            raise AssertionError("Invalid Engine 1.4 diagnostics accepted")
print("Engine 1.4 telemetry fixtures passed (old logs, heartbeat, aggregation, malformed input).")
