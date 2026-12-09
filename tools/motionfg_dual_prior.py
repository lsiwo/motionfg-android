#!/usr/bin/env python3
"""Research-only disjoint parent and zero-centered search windows."""
from pathlib import Path
import argparse
from motionfg_coarse_prior_guard import candidate as confidence_guard


def candidate(source: str) -> str:
    source = confidence_guard(source)
    anchor = '    if (!found) {'
    if source.count(anchor) != 1:
        raise ValueError('Unexpected canonical search structure')
    alternate = '''#ifdef MOTIONFG_LEARNED_RESEARCH
    // Search a second bounded window about zero when the parent is nonzero.
    // Never count overlapping candidates twice in the uniqueness estimate.
    if(any(notEqual(predicted,ivec2(0)))){
        int radius=min(safeSearchRadius,displacementLimit);
        for(int y=-radius;y<=radius;++y){
            for(int x=-radius;x<=radius;++x){
                ivec2 candidate=ivec2(x,y);
                ivec2 local=candidate-predicted;
                if(all(greaterThanEqual(local,candidateLo))&&all(lessThanEqual(local,candidateHi)))continue;
                float cost=matchingCost(center,candidate,previousSize,currentSize,safePatchRadius,secondCost);
                if(cost<bestCost||(matchingMode!=0&&found&&cost==bestCost&&
                    dot(vec2(candidate),vec2(candidate))<dot(vec2(bestOffset),vec2(bestOffset)))){
                    secondCost=bestCost;bestCost=cost;bestOffset=candidate;found=true;
                }else if(cost<secondCost){secondCost=cost;}
            }
        }
        // Subpixel refinement must respect the window that admitted the winner.
        ivec2 local=bestOffset-predicted;
        if(any(lessThan(local,candidateLo))||any(greaterThan(local,candidateHi)))predicted=ivec2(0);
    }
#endif

'''
    return source.replace(anchor, alternate + anchor)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
