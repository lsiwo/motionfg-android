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
if "15 scenes, 39 phases" not in result.stdout or "CPU reference" not in result.stdout or "photometric normalization candidatess" not in result.stdout:
    raise SystemExit("Benchmark harness did not report expected deterministic coverage, CPU reference output and photometric experiments")
print(result.stdout.strip())
