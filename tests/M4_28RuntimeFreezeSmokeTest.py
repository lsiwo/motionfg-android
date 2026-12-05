#!/usr/bin/env python3
"""Ensure the M4.28 frozen tree and explicitly approved later patch remain pinned."""
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / "tools/verify_m4_runtime_freeze.py"
result = subprocess.run([sys.executable, str(TOOL)], capture_output=True, text=True, encoding="utf-8")
if result.returncode != 0:
    raise SystemExit(result.stderr or result.stdout or "Runtime freeze guard failed")
assert "M4.28 baseline + approved frame-generation runtime passed" in result.stdout
print("M4.28 runtime freeze smoke test passed with explicit frame-generation pins and retired-upscaler removals.")
