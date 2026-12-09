#!/usr/bin/env python3
"""Offline-only ambiguity rejection for corroborated RGB trajectories.

Retain the existing best candidate but refuse it if a distinct supported
trajectory produces a materially different color at a comparable cost.
This is an explicit ambiguity heuristic, not a visibility/depth oracle.
"""
import argparse
from pathlib import Path
from motionfg_rgb_hole_shader import candidate as recovery_candidate


def candidate(source: str) -> str:
    source = recovery_candidate(source)
    edits = (
        ('    for(int i=0;i<n;++i){\n        vec2 v=vectors[i];',
         '    float acceptedError[18]; vec3 acceptedColor[18];\n'
         '    for(int i=0;i<n;++i){acceptedError[i]=1.0e6;acceptedColor[i]=vec3(0.0);}\n'
         '    for(int i=0;i<n;++i){\n        vec2 v=vectors[i];'),
        ('        float q=qualities[i],len=length(v);',
         '        acceptedError[i]=error;acceptedColor[i]=mix(ca,cb,t);\n'
         '        float q=qualities[i],len=length(v);'),
        ('    return bestSupport>=2;',
         '''    if(bestSupport<2)return false;
    vec3 chosen=workingColor(color);
    for(int i=0;i<n;++i){
        // Same trajectory cluster is not independent contradictory evidence.
        if(length(vectors[i]-bestVector)<=0.75)continue;
        // Require a second admissible candidate with nearly equal residual.
        if(acceptedError[i]>0.08||acceptedError[i]>best+0.015)continue;
        vec3 disagreement=abs(acceptedColor[i]-chosen);
        if(max(disagreement.r,max(disagreement.g,disagreement.b))>0.08)return false;
    }
    return true;'''),
    )
    for old,new in edits:
        if source.count(old)!=1:
            raise ValueError("Unexpected recovery shader structure")
        source=source.replace(old,new)
    return source


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source",type=Path,required=True)
    parser.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    if args.source.resolve()==args.out.resolve():
        raise ValueError("Do not overwrite canonical shader")
    args.out.write_text(candidate(args.source.read_text(encoding="utf-8")),encoding="utf-8")
