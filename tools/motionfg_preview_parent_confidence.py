#!/usr/bin/env python3
"""Offline comparison of isolated preview geometry with the existing weak-parent guard."""
import argparse
from pathlib import Path
from motionfg_parent_geometry import candidate as align_parent
from motionfg_coarse_prior_guard import candidate as reject_weak_parent


def candidate(source: str) -> str:
    return reject_weak_parent(align_parent(source))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
