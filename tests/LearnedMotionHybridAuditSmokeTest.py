#!/usr/bin/env python3
"""Run confidence-gated MFM1 hybrid admission-policy fixtures."""
from __future__ import annotations
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
subprocess.run(
    [sys.executable, str(ROOT / "tools/motionfg_learned_motion_hybrid_audit.py"), "--self-test"],
    cwd=ROOT, check=True, timeout=30,
)
