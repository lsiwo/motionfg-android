#!/usr/bin/env python3
"""Research-only edge guard for the isolated RGB trajectory recovery candidate.

Reject candidate source footprints spanning a strong linear RGB discontinuity.
A locally matching patch across a moving layer boundary is not proof of
visibility at the intermediate phase. Preserve the canonical fallback.
"""
from pathlib import Path
import argparse
from motionfg_rgb_hole_shader import candidate as previous_candidate


def candidate(source: str) -> str:
    source = previous_candidate(source)
    changes = (
        ('float error=0.0; vec3 ca=vec3(0.0),cb=vec3(0.0);',
         'float error=0.0; vec3 ca=vec3(0.0),cb=vec3(0.0);\n'
         '        vec3 loA=vec3(1.0),hiA=vec3(0.0),loB=vec3(1.0),hiB=vec3(0.0);'),
        ('vec3 diff=abs(left-right);',
         'loA=min(loA,left);hiA=max(hiA,left);loB=min(loB,right);hiB=max(hiB,right);\n'
         '            vec3 diff=abs(left-right);'),
        ('error/=9.0; vec3 delta=abs(ca-cb);',
         'error/=9.0; vec3 delta=abs(ca-cb);\n'
         '        vec3 spread=max(hiA-loA,hiB-loB);\n'
         '        if(max(spread.r,max(spread.g,spread.b))>0.24)continue;'),
    )
    for old,new in changes:
        if source.count(old)!=1:
            raise ValueError('Unexpected trajectory recovery shader structure')
        source=source.replace(old,new)
    return source


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    args=parser.parse_args()
    if args.source.resolve()==args.out.resolve():
        raise ValueError('Do not overwrite canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')),encoding='utf-8')
