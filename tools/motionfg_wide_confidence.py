#!/usr/bin/env python3
"""Research-only: wider RGB evidence for confidence, not learned ranking.

Preserve the candidate displacement search and neural winner. A 5x5 common
valid footprint supplies independent raw SAD margin and source variance.
No change to consistency gates; unsupported evidence remains rejected.
"""
import argparse
from pathlib import Path
from motionfg_raw_confidence import candidate as raw_candidate


def candidate(source: str) -> str:
    source = raw_candidate(source)
    anchor = 'float rawEvidence;'
    if source.count(anchor) != 1:
        raise ValueError('Unexpected raw evidence structure')
    helper = '''float wideRawEvidence(ivec2 center,ivec2 offset,ivec2 size){
    ivec2 lo=max(ivec2(-2),-center),hi=min(ivec2(2),size-ivec2(1)-center);
    ivec2 target=center+offset;
    if(any(lessThan(target+lo,ivec2(0)))||any(greaterThanEqual(target+hi,size)))return 1.0e6;
    float sum=0.0,count=0.0;
    for(int y=-2;y<=2;++y)for(int x=-2;x<=2;++x){
        if(x<lo.x||x>hi.x||y<lo.y||y>hi.y)continue;
        ivec2 d=ivec2(x,y);
        sum+=dot(abs(texelFetch(previousLuma,center+d,0).rgb-
                     texelFetch(currentLuma,target+d,0).rgb),vec3(1.0/3.0));count+=1.0;
    }
    return count>=9.0?sum/count:1.0e6;
}
float wideRgbVariance(ivec2 center,ivec2 size){
    ivec2 lo=max(ivec2(-2),-center),hi=min(ivec2(2),size-ivec2(1)-center);
    vec3 sum=vec3(0.0),squared=vec3(0.0);float count=0.0;
    for(int y=-2;y<=2;++y)for(int x=-2;x<=2;++x){
        if(x<lo.x||x>hi.x||y<lo.y||y>hi.y)continue;
        vec3 v=texelFetch(previousLuma,center+ivec2(x,y),0).rgb;
        sum+=v;squared+=v*v;count+=1.0;
    }
    if(count<9.0)return 0.0;
    vec3 avg=sum/count,var=max(vec3(0.0),squared/count-avg*avg);
    return max(var.r,max(var.g,var.b));
}

'''
    source=source.replace(anchor,helper+anchor)
    for old,new in (
        ('rawEvidence=base;', 'rawEvidence=wideRawEvidence(center,offset,size);'),
        ('matchingMode == 2 ? patchRgbVariance(center, previousSize)',
         'matchingMode == 2 ? wideRgbVariance(center, previousSize)'),
    ):
        if source.count(old)!=1:
            raise ValueError('Unexpected evidence contract')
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
