#!/usr/bin/env python3
"""Research-only source-coordinate parent selection on odd pyramid grids."""
import argparse
from pathlib import Path
from motionfg_wide_confidence import candidate as wide_candidate
from motionfg_parent_geometry import candidate as align_parent


def candidate(source: str) -> str:
    return align_parent(wide_candidate(source))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
