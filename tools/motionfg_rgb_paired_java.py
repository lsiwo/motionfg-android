#!/usr/bin/env python3
"""Compare Java paired visibility with Python on identical Rust CLI fields."""
import argparse
from pathlib import Path
import struct
import subprocess

import motionfg_rgb_coverage as cov
import motionfg_rgb_trajectory as trajectory
import motionfg_rgb_hybrid as hybrid
import motionfg_rgb_pyramid as pyramid
import motionfg_rgb_paired_visibility as paired
from motionfg_rgb_temporal_aa import TRANSFERS, MAX_CODE, rgb_encode
from motionfg_rgb_reconstruction_java import pixels


def field_bytes(pair):
    return b"".join(struct.pack(">iidd", *m, r)
                    for ms, rs in ((pair[5], pair[7]), (pair[6], pair[8]))
                    for m, r in zip(ms, rs))


def run(binary, classes):
    frames = []
    w, h = 48, 40
    for tr in TRANSFERS:
        pairs = []
        for seed in range(cov.SEED+8200, cov.SEED+8203):
            scene = cov.SCENES[seed % len(cov.SCENES)]
            pairs.append(tuple(tuple(rgb_encode(p, tr) for p in cov.scene(scene, w, h, seed, t, tr))
                               for t in (0., 1.)))
        for seed, shift in ((2901, (-8,-4)), (2902, (12,8)), (2903, (-16,0))):
            a, b, _ = pyramid.translated(w, h, tr, seed, *shift)
            pairs.append((a, b))
        for seed in (3901,3902,4901,6901,6902,6903):
            a, b, _ = hybrid.mixed(w, h, tr, seed)
            pairs.append((a, b))
        for a, b in pairs:
            field = trajectory.prepare(a, b, w, h, tr, binary)
            control = hybrid.prepare(a, b, w, h, tr, binary)
            raw = field_bytes(field) + field_bytes(control)
            for t in cov.PHASES:
                support = paired.paired_splat(field, control, t)
                expected, count = paired.reconstruct(field, control, t)
                assert count == len(support)
                mask = bytes(i in support for i in range(w*h))
                frames.append(struct.pack(">IIId", w, h, MAX_CODE[tr], t)
                              + pixels(a) + pixels(b) + raw + mask + pixels(expected))
    assert len(frames) == 72
    subprocess.run(["java", "-cp", str(classes),
                    "dev.lsiwo.motionfg.EngineRgbPairedVisibilityTest", "--parity"],
                   input=struct.pack(">I", len(frames)) + b"".join(frames),
                   check=True, timeout=90)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--binary", required=True, type=Path)
    p.add_argument("--classes", required=True, type=Path)
    a = p.parse_args()
    run(a.binary, a.classes)
