#!/usr/bin/env python3
"""Offline learned motion candidate: 3x3 neural rank plus 5x5 RGB context.

Generate an isolated GLES research shader from the canonical source. No
runtime admission, checkpoint change or modification of the input shader.
"""
from __future__ import annotations

import argparse
from pathlib import Path


def candidate(source: str) -> str:
    anchor = 'float patchRgbSquared(ivec2 center,ivec2 offset,ivec2 size){'
    call = 'if (matchingMode == 2) return patchLearned(center, offset, previousSize);'
    if source.count(anchor) != 1 or source.count(call) != 1:
        raise ValueError('Unexpected canonical learned shader structure')
    wide = '''float patchWideLearned(ivec2 center,ivec2 offset,ivec2 size){
    ivec2 lo=max(ivec2(-2),-center);
    ivec2 hi=min(ivec2(2),size-ivec2(1)-center);
    ivec2 target=center+offset;
    if(any(lessThan(target+lo,ivec2(0)))||any(greaterThanEqual(target+hi,size)))return 1.0e6;
    float localCost=patchLearned(center,offset,size);
    if(localCost>=1.0e5)return localCost;
    float wideCost=0.0,count=0.0;
    for(int y=-2;y<=2;++y)for(int x=-2;x<=2;++x){
        if(x<lo.x||x>hi.x||y<lo.y||y>hi.y)continue;
        ivec2 d=ivec2(x,y);
        vec3 a=texelFetch(previousLuma,center+d,0).rgb;
        vec3 b=texelFetch(currentLuma,target+d,0).rgb;
        wideCost+=dot(abs(a-b),vec3(1.0/3.0));count+=1.0;
    }
    return 0.65*localCost+0.35*wideCost/count;
}

'''
    return source.replace(anchor, wide + anchor).replace(
        call, 'if (matchingMode == 2) return patchWideLearned(center, offset, previousSize);')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite the canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
