#!/usr/bin/env python3
"""Compare whole grayscale frames against Python coverage repair, not just logits."""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import random
import struct
import subprocess

import motionfg_neural_fg as fg
import motionfg_fg_repair as repair
import motionfg_neural_export as exporter


def fixtures():
    w,h=8,6
    n=w*h
    rng=random.Random(38491)
    a=bytes(rng.randrange(40,120) for _ in range(n))
    b=bytes(rng.randrange(40,120) for _ in range(n))
    # Controlled mixtures of coverage holes/collisions, trusted and
    # low-support areas, including a no-support and a duplicate case.
    for case in range(3):
        if case==0:
            f=[(1,0,1.) if i%w<4 else (-1,0,1.) for i in range(n)]
            r=[(-1,0,1.) if i%w<4 else (1,0,1.) for i in range(n)]
            fc=[1. if i%3==0 else .01 for i in range(n)]
            rc=[1. if i%4==0 else .02 for i in range(n)]
        elif case==1:
            f=r=[(0,0,0.)]*n
            fc=rc=[0.]*n
        else:
            f=[(rng.randint(-4,4),rng.randint(-4,4),1.) for _ in range(n)]
            r=[(rng.randint(-4,4),rng.randint(-4,4),1.) for _ in range(n)]
            fc=[rng.random() for _ in range(n)]
            rc=[rng.random() for _ in range(n)]
        yield (a,b,w,h,f,r,fc,rc)
    # Include actual estimated dense fields from independent source pairs.
    # This is parity, not a held-out quality evaluation.
    for seed,scene in ((52001,"translation_subpixel"),(52002,"occlusion_foreground")):
        w,h=32,24
        motion={"dx":2.25,"dy":-1.5}
        a=fg.render_scene(scene,w,h,seed,motion,0.)
        b=fg.render_scene(scene,w,h,seed,motion,1.)
        yield fg.prepare(a,b,w,h)


def parity(model,classes,java):
    repair.validate(model)
    raw=exporter.encode_model(model)
    parts=[hashlib.sha256(raw).digest(),raw,struct.pack(">i",15)]
    for pair in fixtures():
        a,b,w,h,f,r,fc,rc=pair
        for t in (.25,.5,.75):
            parts.extend((struct.pack(">iid",w,h,t),a,b))
            for field,confidence in ((f,fc),(r,rc)):
                parts.extend(struct.pack(">iid",dx,dy,c) for (dx,dy,_),c in zip(field,confidence))
            inputs=repair.phase_inputs(pair,t)
            for mode in repair.MODES:
                parts.append(repair.render(pair,model,t,mode,prepared=inputs))
    subprocess.run([java,"-cp",str(classes),"dev.lsiwo.motionfg.EngineCoverageRepairReferenceTest"],
                   input=b"".join(parts),check=True,timeout=30)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classes",type=Path,required=True)
    parser.add_argument("--java",default="java")
    parser.add_argument("--model",type=Path)
    args=parser.parse_args()
    if args.model is not None:
        with args.model.open("rb") as stream:
            raw=stream.read(exporter.MAX_JSON+1)
        if len(raw)>exporter.MAX_JSON:
            raise ValueError("Excessive checkpoint size")
        model=json.loads(raw)
    else:
        model=repair.initialize()
        rng=random.Random(52003)
        model["head"]=[rng.uniform(-1,1) for _ in range(fg.HIDDEN)]
        model["offset"]=.125
    parity(model,args.classes,args.java)

if __name__=="__main__":
    main()
