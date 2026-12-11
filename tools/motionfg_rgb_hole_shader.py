#!/usr/bin/env python3
"""Isolated RGB SDR gather-hole recovery shader; never a deployment asset."""
from pathlib import Path
import argparse


def candidate(source: str) -> str:
    anchor = 'void main() {'
    fallback = '        // Deterministic temporal-nearest source fallback.'
    if source.count(anchor) != 1 or source.count(fallback) != 1:
        raise ValueError('Unexpected reconstruction shader structure')
    helper = '''// Research-only: corroborated original-frame trajectories, no recursive fill.
bool recoverRgbHole(vec2 pixel,float t,out vec3 color){
    ivec2 bounds=textureSize(forwardFlow,0);
    if(any(notEqual(bounds,textureSize(backwardFlow,0)))||
       any(notEqual(bounds,textureSize(consistencyA,0)))||
       any(notEqual(bounds,textureSize(consistencyB,0))))return false;
    float tile=float(clamp(tileSize,8,64));
    ivec2 center=ivec2(ceil(clamp((pixel-vec2(0.5*tile))/tile,vec2(0.0),vec2(bounds-1))-0.5));
    vec2 vectors[18]; float qualities[18]; int tiles[18]; int n=0;
    for(int y=-1;y<=1;++y)for(int x=-1;x<=1;++x){
        ivec2 p=center+ivec2(x,y);
        if(any(lessThan(p,ivec2(0)))||any(greaterThanEqual(p,bounds)))continue;
        vec4 f=decodeFlowSample(texelFetch(forwardFlow,p,0),forwardEncoding,forwardRange);
        vec4 r=decodeFlowSample(texelFetch(backwardFlow,p,0),backwardEncoding,backwardRange);
        float qf=f.b*texelFetch(consistencyA,p,0).r;
        float qr=r.b*texelFetch(consistencyB,p,0).r;
        int id=(y+1)*3+x+1;
        if(qf>=0.08){vectors[n]=f.rg;qualities[n]=qf;tiles[n]=id;++n;}
        if(qr>=0.08){vectors[n]=-r.rg;qualities[n]=qr;tiles[n]=id;++n;}
    }
    float best=1.0e6,bestQ=0.0,bestLength=1.0e6; int bestSupport=0; vec2 bestVector=vec2(0.0);
    for(int i=0;i<n;++i){
        vec2 v=vectors[i]; int seen=0,support=0;
        for(int j=0;j<n;++j){
            int bit=1<<tiles[j];
            if((seen&bit)==0&&length(v-vectors[j])<=0.75){seen|=bit;++support;}
        }
        if(support<2)continue;
        vec2 a=pixel-t*v,b=pixel+(1.0-t)*v;
        if(any(lessThan(a,vec2(1.0)))||any(lessThan(b,vec2(1.0)))||
           any(greaterThan(a,imageSize-vec2(2.0)))||any(greaterThan(b,imageSize-vec2(2.0))))continue;
        float error=0.0; vec3 ca=vec3(0.0),cb=vec3(0.0);
        for(int y=-1;y<=1;++y)for(int x=-1;x<=1;++x){
            vec2 d=vec2(x,y);
            vec3 left=workingColor(sampleFrame(frameA,a+d));
            vec3 right=workingColor(sampleFrame(frameB,b+d));
            vec3 diff=abs(left-right);
            error+=max(diff.r,max(diff.g,diff.b));
            if(x==0&&y==0){ca=left;cb=right;}
        }
        error/=9.0; vec3 delta=abs(ca-cb);
        if(error>0.08||max(delta.r,max(delta.g,delta.b))>0.08)continue;
        float q=qualities[i],len=length(v);
        bool better=error<best||(error==best&&(support>bestSupport||
            (support==bestSupport&&(q>bestQ||(q==bestQ&&(len<bestLength||
            (len==bestLength&&(v.x<bestVector.x||(v.x==bestVector.x&&v.y<bestVector.y)))))))));
        if(better){best=error;bestSupport=support;bestQ=q;bestLength=len;bestVector=v;
            color=fromLinearSrgb(mix(ca,cb,t));}
    }
    return bestSupport>=2;
}

'''
    source = source.replace(anchor, helper + anchor)
    return source.replace(fallback, '''        vec3 repaired;
        if(hdr==0&&recoverRgbHole(pixel,safePhase,repaired)){
            reconstructedFrame=vec4(repaired,1.0);return;
        }
''' + fallback)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        raise ValueError('Do not overwrite the canonical shader')
    args.out.write_text(candidate(args.source.read_text(encoding='utf-8')), encoding='utf-8')
