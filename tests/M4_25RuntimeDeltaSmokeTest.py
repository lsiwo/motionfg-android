#!/usr/bin/env python3
"""Compatibility entry point for the superseded M4.19 runtime-delta guard.

The M4.19 manifest predates the M4.28 runtime freeze and is no longer a valid
baseline for current M5.x trees. Delegate to the current immutable baseline +
explicit post-M4.28 patch manifest rather than comparing against stale hashes.
"""
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
result = subprocess.run(
    [sys.executable, str(ROOT / "tools/verify_m4_runtime_freeze.py")],
    capture_output=True, text=True, encoding="utf-8",
)
if result.returncode != 0:
    raise SystemExit(result.stderr or result.stdout or "Current runtime pin check failed")
if "M4.28 baseline + approved frame-generation runtime passed" not in result.stdout:
    raise SystemExit("The current runtime pin tool did not report its expected success marker")
print("Legacy M4.25 runtime-delta entry point passed using the current M4.28 freeze and explicit patch manifest.")
