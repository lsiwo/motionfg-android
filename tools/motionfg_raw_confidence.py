#!/usr/bin/env python3
"""Research only: separate learned ranking from measured RGB evidence.

Confidence is based on the selected integer match's raw photometric margin
against every distinct searched competitor. A learned winner contradicted
by raw RGB evidence receives zero confidence. Existing mask gates unchanged.
"""
import argparse
from pathlib import Path
from motionfg_dual_prior import candidate as dual_candidate


def candidate(source: str) -> str:
    source = dual_candidate(source)
    edits = (
        ('float patchLearned(ivec2 center, ivec2 offset, ivec2 size) {',
         'float rawEvidence;\nfloat patchLearned(ivec2 center, ivec2 offset, ivec2 size) {\n    rawEvidence=1.0e6;'),
        ('float base=dot(raw,vec3(1.0/3.0));',
         'float base=dot(raw,vec3(1.0/3.0));rawEvidence=base;'),
        ('    bool found = false;', '''    bool found = false;
#ifdef MOTIONFG_LEARNED_RESEARCH
    float rawBest=1.0e6,rawSecond=1.0e6;
    ivec2 rawWinner=ivec2(0);
#endif'''),
        ('    float confidence = clamp(textureConfidence * uniqueness', '''#ifdef MOTIONFG_LEARNED_RESEARCH
    if(matchingMode==2){
        // A learned score contains a nonzero ranking penalty even for an
        // exact match. Do not interpret that penalty as photometric error.
        uniqueness=all(equal(bestOffset,rawWinner))&&rawSecond<1.0e5
                ? clamp((rawSecond-rawBest)/max(rawSecond,0.02),0.0,1.0):0.0;
        photometricConfidence=1.0-smoothstep(0.04,0.22,rawBest);
    }
#endif
    float confidence = clamp(textureConfidence * uniqueness'''),
    )
    for old,new in edits:
        if source.count(old)!=1:
            raise ValueError('Unexpected canonical flow structure')
        source=source.replace(old,new)
    # Both windows call matchingCost once per distinct candidate. Capture
    # the raw RGB cost from the same patch fetches, not an approximate rerun.
    for call in (
        'float cost = matchingCost(center, candidate, previousSize,\n                    currentSize, safePatchRadius, secondCost);',
        'float cost=matchingCost(center,candidate,previousSize,currentSize,safePatchRadius,secondCost);',
    ):
        if source.count(call)!=1:
            raise ValueError('Unexpected search window structure')
        source=source.replace(call,call+'''
#ifdef MOTIONFG_LEARNED_RESEARCH
                if(matchingMode==2){
                    if(rawEvidence<rawBest){rawSecond=rawBest;rawBest=rawEvidence;rawWinner=candidate;}
                    else if(rawEvidence<rawSecond){rawSecond=rawEvidence;}
                }
#endif''')
    return source


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    args=parser.parse_args()
    if args.source.resolve()==args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')),encoding='utf-8')
