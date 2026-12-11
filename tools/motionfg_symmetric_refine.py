#!/usr/bin/env python3
"""Offline symmetric 2-D fractional motion refinement for learned GLES flow.

Keep integer neural ranking and confidence. Compare the two source patches
at their shared midpoint, avoiding the asymmetry of interpolating only one
frame. Generate a separate shader; never overwrite the canonical asset.
"""
from __future__ import annotations

import argparse
from pathlib import Path


def candidate(source: str) -> str:
    anchor = 'float rgbFraction(float minusCost,float centerCost,float plusCost){'
    start = '    if(confidence>=0.15 && matchingMode==2){'
    end = '\n\n#endif\n    vec2 outputMotion'
    if any(source.count(key) != 1 for key in (anchor, start, end)):
        raise ValueError('Unexpected canonical learned shader structure')
    helpers = '''// Match the two original images on a symmetric fractional grid.
vec3 rgbBilinear(sampler2D image,vec2 p,ivec2 size){
    ivec2 a=ivec2(floor(p)),b=min(a+ivec2(1),size-ivec2(1));
    vec2 f=fract(p);
    return mix(mix(texelFetch(image,a,0).rgb,texelFetch(image,ivec2(b.x,a.y),0).rgb,f.x),
               mix(texelFetch(image,ivec2(a.x,b.y),0).rgb,texelFetch(image,b,0).rgb,f.x),f.y);
}
float symmetricPatch(ivec2 center,ivec2 offset,vec2 correction,ivec2 size){
    vec2 a=vec2(center)-0.5*correction;
    vec2 b=vec2(center+offset)+0.5*correction;
    vec2 hi=vec2(size-ivec2(2));
    if(any(lessThan(a,vec2(1.0)))||any(greaterThan(a,hi))||
       any(lessThan(b,vec2(1.0)))||any(greaterThan(b,hi)))return 1.0e6;
    float error=0.0;
    for(int y=-1;y<=1;++y)for(int x=-1;x<=1;++x){
        vec2 d=vec2(x,y);
        vec3 residual=rgbBilinear(previousLuma,a+d,size)-rgbBilinear(currentLuma,b+d,size);
        error+=dot(residual,residual);
    }
    return error/27.0;
}

'''
    source = source.replace(anchor, helpers + anchor)
    begin = source.index(start)
    finish = source.index(end, begin)
    body = '''    if(confidence>=0.15 && matchingMode==2){
        float best=patchRgbSquared(center,bestOffset,previousSize);
        if(best>1.0e-8&&best<1.0e5){
            vec2 correction=vec2(0.0);
            for(int iy=-2;iy<=2;++iy)for(int ix=-2;ix<=2;++ix){
                vec2 delta=0.25*vec2(ix,iy);
                vec2 candidate=vec2(bestOffset)+delta;
                if(any(lessThan(candidate,vec2(predicted+candidateLo)))||
                   any(greaterThan(candidate,vec2(predicted+candidateHi))))continue;
                float cost=symmetricPatch(center,bestOffset,delta,previousSize);
                if(cost<best-1.0e-7||(abs(cost-best)<=1.0e-7&&dot(delta,delta)<dot(correction,correction))){
                    best=cost;correction=delta;
                }
            }
            refinedOffset+=correction;
        }
    }'''
    return source[:begin] + body + source[finish:]


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite the canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
