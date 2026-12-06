#!/usr/bin/env python3
"""CI smoke test for the deterministic Motion FG golden-frame benchmark."""
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "tools" / "motionfg_benchmark.py"
if not SCRIPT.is_file():
    raise SystemExit("Missing tools/motionfg_benchmark.py")

result = subprocess.run(
    [sys.executable, str(SCRIPT), "self-test"],
    cwd=ROOT, text=True, stdout=subprocess.PIPE,
    stderr=subprocess.STDOUT, check=False,
)
if result.returncode != 0:
    raise SystemExit("MotionFG benchmark harness self-test failed:\n" + result.stdout)
if ("MotionFG benchmark self-test passed:" not in result.stdout
        or "per-tile matching costs" not in result.stdout
        or "per-pixel translation/rotation/scale and layered flow masks" not in result.stdout
        or "occlusion-aware tile EPE" not in result.stdout
        or "five-bin empirical confidence calibration" not in result.stdout
        or "photometric normalization candidates" not in result.stdout
        or "temporal-delta/flicker metrics" not in result.stdout
        or "motion-boundary bilinear-flow leakage diagnostics" not in result.stdout):
    raise SystemExit("Benchmark harness did not report expected deterministic coverage, flow diagnostics and photometric experiments:\n" + result.stdout)
print(result.stdout.strip())
