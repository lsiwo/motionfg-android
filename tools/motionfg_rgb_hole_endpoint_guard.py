#!/usr/bin/env python3
"""Offline RGB recovery: veto a trajectory contradicted by endpoint evidence.

Only the isolated hole-recovery branch is modified. Unknown evidence is not
interpreted as contradiction, and endpoint-local reliability is not depth.
"""
import argparse
from pathlib import Path
from motionfg_rgb_hole_shader import candidate as recovery_candidate


def candidate(source: str) -> str:
    source = recovery_candidate(source)
    anchor = '        float error=0.0; vec3 ca=vec3(0.0),cb=vec3(0.0);'
    if source.count(anchor) != 1:
        raise ValueError('Unexpected recovery shader structure')
    guard = '''        // Test at the actual original-frame endpoints, not at the output pixel.
        vec4 localA=sampleFlow(forwardFlow,a,forwardEncoding,forwardRange);
        vec4 localB=sampleFlow(backwardFlow,b,backwardEncoding,backwardRange);
        float evidenceA=localA.b*sampleGrid(consistencyA,a).r;
        float evidenceB=localB.b*sampleGrid(consistencyB,b).r;
        if((evidenceA>=0.08&&length(localA.rg-v)>1.25)||
           (evidenceB>=0.08&&length(localB.rg+v)>1.25))continue;
'''
    return source.replace(anchor, guard + anchor)


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    args=parser.parse_args()
    if args.source.resolve()==args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')),encoding='utf-8')
