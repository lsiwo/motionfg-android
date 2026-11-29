#!/usr/bin/env python3
"""Legacy entry point forwarding to the current M4.28 runtime freeze guard."""
import runpy
from pathlib import Path
runpy.run_path(str(Path(__file__).with_name("M4_28RuntimeFreezeSmokeTest.py")), run_name="__main__")
