#!/usr/bin/env python3
"""Build a deterministic Magisk-app-installable module zip with an inert payload."""
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_STORED
import argparse
import hashlib

root = Path(__file__).resolve().parents[1]
source = root / "magisk/motionfg_advanced"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--out", type=Path, required=True)
args = parser.parse_args()
args.out.parent.mkdir(parents=True, exist_ok=True)
with ZipFile(args.out, "w", compression=ZIP_STORED) as archive:
    for name in ("module.prop", "protocol"):
        data = (source / name).read_bytes()
        info = ZipInfo(name, (2026, 12, 6, 0, 0, 0))
        info.create_system = 3
        info.external_attr = 0o100644 << 16
        archive.writestr(info, data)
with ZipFile(args.out) as archive:
    assert archive.namelist() == ["module.prop", "protocol"]
    assert archive.read("protocol") == b"motionfg-root-api=1\n"
    assert archive.testzip() is None
print(hashlib.sha256(args.out.read_bytes()).hexdigest(), args.out)
