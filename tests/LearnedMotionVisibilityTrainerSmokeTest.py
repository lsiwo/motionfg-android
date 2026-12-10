#!/usr/bin/env python3
"""Run deterministic fixtures for the isolated MFM1 visibility trainer."""
from __future__ import annotations
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
subprocess.run(
    [sys.executable, str(ROOT / "tools/motionfg_learned_motion_visibility.py"), "--self-test"],
    cwd=ROOT, check=True, timeout=90,
)
