#!/usr/bin/env python3
"""Isolated research-only confidence gate for coarse-to-fine priors."""
from pathlib import Path
import argparse


def candidate(source: str) -> str:
    old = '''        predicted = matchingMode == 2 && coarseSample.b <= 0.0
                ? ivec2(0) : ivec2(round(coarseVector * 2.0));'''
    new = '''        // Weak parent estimates must not displace a child's search window.
        predicted = coarseSample.b < 0.15
                ? ivec2(0) : ivec2(round(coarseVector * 2.0));'''
    if source.count(old) != 1:
        raise ValueError('Unexpected canonical prior code')
    return source.replace(old, new)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
