#!/usr/bin/env python3
"""Research-only source-coordinate parent selection on odd pyramid grids."""
import argparse
from pathlib import Path
from motionfg_wide_confidence import candidate as wide_candidate


def candidate(source: str) -> str:
    source = wide_candidate(source)
    anchor = '        vec4 coarseSample = texelFetch(coarseFlow, coarseTile, 0);'
    if source.count(anchor) != 1:
        raise ValueError('Unexpected coarse sampling contract')
    return source.replace(anchor, '''#ifdef MOTIONFG_LEARNED_RESEARCH
        // Pyramid reduction maps destination pixel p to source pixel 2*p.
        // Assign the actual child center to its parent tile; normalized
        // grid indices can select the next tile too early on odd grids.
        coarseTile = clamp(center / (2 * safeTileSize), ivec2(0), coarseSize - ivec2(1));
#endif
''' + anchor)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
