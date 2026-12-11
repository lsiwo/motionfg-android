#!/usr/bin/env python3
"""Independent learned patch correspondence for the existing FG pair contract.

The network scores candidate displacements, not final pixels. Bounded integer
search, synthetic training, grayscale SDR reference only; no NVIDIA weights.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random
import struct
import subprocess

from motionfg_neural_fg import (
    RADIUS, clamp, validate_pair, match, consistency, render, validate_model,
)

SCHEMA = "motionfg-learned-correspondence-v1"
FEATURES, HIDDEN = 6, 12
SEED = 89173


def patch_at(image, w, x, y):
    return [image[(y+j)*w+x+i] / 255. for j in (-1, 0, 1) for i in (-1, 0, 1)]


def features(a, b):
    ma, mb = sum(a)/9, sum(b)/9
    da, db = [x-ma for x in a], [x-mb for x in b]
    sa = math.sqrt(sum(x*x for x in da)/9)
    sb = math.sqrt(sum(x*x for x in db)/9)
    # Regularized normalization keeps low-texture patches finite.
    na, nb = [x/max(sa,.04) for x in da], [x/max(sb,.04) for x in db]
    residual = [abs(x-y) for x,y in zip(na,nb)]
    return (sum(residual)/36, max(residual)/8,
            sum(abs(x-y) for x,y in zip(a,b))/9,
            abs(ma-mb), abs(sa-sb), min(sa,sb))


def init():
    rng = random.Random(SEED)
    return {"schema": SCHEMA, "weights": [[rng.uniform(-.3,.3) for _ in range(FEATURES)]
            for _ in range(HIDDEN)], "bias": [0.]*HIDDEN,
            "head": [0.]*HIDDEN, "offset": 0.}


def validate(m):
    def vec(v, n):
        return isinstance(v,list) and len(v)==n and all(
            type(x) in (float,int) and math.isfinite(x) and abs(x)<=100 for x in v)
    if (not isinstance(m,dict) or m.get("schema")!=SCHEMA
            or not isinstance(m.get("weights"),list) or len(m["weights"])!=HIDDEN
            or not all(vec(r,FEATURES) for r in m["weights"])
            or not vec(m.get("bias"),HIDDEN) or not vec(m.get("head"),HIDDEN)
            or not vec([m.get("offset")],1)):
        raise ValueError("Invalid correspondence checkpoint")


def forward(m, x):
    hidden = [math.tanh(sum(a*b for a,b in zip(row,x))+bias)
              for row,bias in zip(m["weights"],m["bias"])]
    logit = sum(a*b for a,b in zip(hidden,m["head"]))+m["offset"]
    return hidden, logit


def probability(logit):
    return 1/(1+math.exp(-clamp(logit,-30,30)))


def train_rows(seed, scenes):
    rng = random.Random(seed)
    w,h=20,16
    rows=[]
    for _ in range(scenes):
        # Original procedural textures; held-out seeds generate independent scenes.
        grid=[rng.random() for _ in range(w*h)]
        a=[round(255*clamp(.65*grid[y*w+x]+.35*grid[y*w+max(0,x-1)]))
           for y in range(h) for x in range(w)]
        dx,dy=rng.randint(-3,3),rng.randint(-3,3)
        gain,offset=rng.uniform(.65,1.25),rng.uniform(-.15,.15)
        b=[]
        for y in range(h):
            for x in range(w):
                sx,sy=x-dx,y-dy
                v=a[sy*w+sx]/255 if 0<=sx<w and 0<=sy<h else rng.random()
                b.append(round(255*clamp(gain*v+offset+rng.uniform(-.025,.025))))
        for _ in range(24):
            x,y=rng.randint(4,w-5),rng.randint(4,h-5)
            p=patch_at(a,w,x,y)
            rows.append((features(p,patch_at(b,w,x+dx,y+dy)),1.))
            # Hard negative: a nearby but different target coordinate.
            ux,uy=x+dx,y+dy
            options=[(ux+i,uy+j) for i,j in ((-1,0),(1,0),(0,-1),(0,1))
                     if 1<=ux+i<w-1 and 1<=uy+j<h-1]
            nx,ny=rng.choice(options)
            rows.append((features(p,patch_at(b,w,nx,ny)),0.))
    return rows


def train():
    rows=train_rows(SEED,64)
    rng=random.Random(SEED+1)
    m=init()
    for epoch in range(8):
        rng.shuffle(rows)
        rate=.045/(1+.2*epoch)
        for x,target in rows:
            h,z=forward(m,x)
            g=probability(z)-target
            back=[g*a*(1-v*v) for a,v in zip(m["head"],h)]
            for j,d in enumerate(back):
                for k,v in enumerate(x):
                    m["weights"][j][k]-=rate*d*v
                m["bias"][j]-=rate*d
            for j,v in enumerate(h):
                m["head"][j]-=rate*g*v
            m["offset"]-=rate*g
    validate(m)
    held=train_rows(SEED+1000,12)
    loss=sum(-t*math.log(max(1e-12,probability(forward(m,x)[1])))
             -(1-t)*math.log(max(1e-12,1-probability(forward(m,x)[1])))
             for x,t in held)/len(held)
    return m,{"training_rows":len(rows),"held_out_rows":len(held),
              "held_out_cross_entropy":loss}


def learned_match(a,b,w,h,m):
    """Learned candidate ranking with deterministic ties and bounded search."""
    validate_pair(a,b,w,h)
    validate(m)
    # Existing matching is the explicit border fallback: training requires 3x3.
    field=match(a,b,w,h)
    for y in range(1,h-1):
        for x in range(1,w-1):
            src=patch_at(a,w,x,y)
            avg=sum(src)/9
            contrast=math.sqrt(sum((v-avg)**2 for v in src)/9)
            if contrast<.025:
                field[y*w+x]=(0,0,0.)
                continue
            candidates=[]
            for dy in range(-RADIUS,RADIUS+1):
                for dx in range(-RADIUS,RADIUS+1):
                    tx,ty=x+dx,y+dy
                    if not (1<=tx<w-1 and 1<=ty<h-1):
                        continue
                    _,score=forward(m,features(src,patch_at(b,w,tx,ty)))
                    candidates.append((-score,dx*dx+dy*dy,dx,dy))
            candidates.sort()
            score,_,dx,dy=candidates[0]
            margin=candidates[1][0]-score if len(candidates)>1 else 0.
            # Ranking margin is heuristic reliability, never calibrated probability.
            confidence=clamp(contrast/.12)*clamp(margin/2)*probability(-score)
            field[y*w+x]=(dx,dy,confidence)
    return field


def prepare_learned(a,b,w,h,m):
    """Actual pair producer accepted by the existing FG synthesis function."""
    validate_pair(a,b,w,h)
    validate(m)
    f,r=learned_match(a,b,w,h,m),learned_match(b,a,w,h,m)
    return (a,b,w,h,f,r,consistency(f,r,w,h),consistency(r,f,w,h))


def binary_model(m):
    validate(m)
    coeff=[v for row in m["weights"] for v in row]+m["bias"]+m["head"]+[m["offset"]]
    return b"MFM1"+struct.pack(">97d",*coeff)


def java_parity(classes, motion_path, fusion_path):
    model=json.loads(motion_path.read_text(encoding="utf-8"))
    fusion=json.loads(fusion_path.read_text(encoding="utf-8"))
    from motionfg_neural_export import encode_model
    weights=binary_model(model)
    fg=encode_model(fusion)
    w,h=16,12
    rng=random.Random(SEED+2000)
    a=bytes(rng.randrange(256) for _ in range(w*h))
    b=bytes(a[y*w+max(0,x-2)] for y in range(h) for x in range(w))
    pair=prepare_learned(a,b,w,h,model)
    frames=[render(pair,fusion,t,"neural") for t in (.25,.5,.75)]
    payload=hashlib.sha256(weights).digest()+weights+hashlib.sha256(fg).digest()+fg
    payload+=struct.pack(">ii",w,h)+a+b+b"".join(frames)
    subprocess.run(["java","-cp",str(classes),"dev.lsiwo.motionfg.EngineNeuralFusionReferenceTest","learned"],
                   input=payload,check=True,timeout=60)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--classes",type=Path)
    parser.add_argument("--fusion-model",type=Path,required=True)
    args=parser.parse_args()
    args.out.mkdir(parents=True,exist_ok=True)
    if args.classes is not None:
        java_parity(args.classes,args.out/"motion.json",args.fusion_model)
        return
    model,report=train()
    raw=(json.dumps(model,sort_keys=True,allow_nan=False)+"\n").encode()
    (args.out/"motion.json").write_bytes(raw)
    binary=binary_model(model)
    (args.out/"motion.mfm").write_bytes(binary)
    model=json.loads(raw)
    fusion=json.loads(args.fusion_model.read_text(encoding="utf-8"))
    validate_model(fusion)
    # One functional execution, using the trained models and no oracle at inference.
    w,h=16,12
    rng=random.Random(SEED+2000)
    a=bytes(rng.randrange(256) for _ in range(w*h))
    b=bytes(a[y*w+max(0,x-2)] for y in range(h) for x in range(w))
    pair=prepare_learned(a,b,w,h,model)
    if render(pair,fusion,0.,"neural")!=a or render(pair,fusion,1.,"neural")!=b:
        raise RuntimeError("Original endpoint contract violated")
    phases={}
    for t in (.25,.5,.75):
        output=render(pair,fusion,t,"neural")
        if len(output)!=w*h:
            raise RuntimeError("Invalid phase geometry")
        (args.out/("phase-"+str(t)+".pgm")).write_bytes(
            f"P5\n{w} {h}\n255\n".encode()+output)
        phases[str(t)]=hashlib.sha256(output).hexdigest()
    report.update({"schema":SCHEMA,"checkpoint_sha256":hashlib.sha256(raw).hexdigest(),
                   "binary_sha256":hashlib.sha256(binary).hexdigest(),
                   "phase_sha256":phases,"scope":"synthetic grayscale research only"})
    (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("LEARNED_MOTION",json.dumps(report,sort_keys=True))


if __name__=="__main__":
    main()
