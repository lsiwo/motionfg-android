#!/usr/bin/env python3
"""Reject known MotionFG Advanced command and class markers in a packaged alpha."""
import re
import sys
import zipfile


MARKERS = (
    b"Ldev/lsiwo/motionfg/RootAccess",
    b"/data/adb/modules/motionfg_advanced",
    b"motionfg_advanced",
    b"magisk -V",
)


def violations(path):
    with zipfile.ZipFile(path) as apk:
        dex = [name for name in apk.namelist() if re.fullmatch(r"classes(?:[2-9][0-9]*|1[0-9]+)?\.dex", name)]
        if "classes.dex" not in dex or len(dex) != len(set(dex)):
            raise ValueError("missing primary or duplicate DEX entries")
        for name in dex:
            raw = apk.read(name)
            if not raw.startswith(b"dex\n"):
                raise ValueError(f"{name}: not DEX")
            for marker in MARKERS:
                if marker in raw:
                    yield name, marker.decode("ascii")


if __name__ == "__main__":
    try:
        problems = list(violations(sys.argv[1]))
    except (IndexError, OSError, ValueError, zipfile.BadZipFile) as exc:
        sys.exit(f"Rootless alpha check failed: {exc}")
    if problems:
        sys.exit("Rootless alpha check failed: " + "; ".join(f"{n}: {m}" for n, m in problems))
    print("Rootless alpha check passed: no known MotionFG Advanced DEX markers")
