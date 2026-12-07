#!/usr/bin/env python3
"""Same-input RGB pyramid evaluation; known shifts are metrics only."""
from __future__ import annotations
import argparse
import json
import math
from pathlib import Path
import random
from statistics import mean
import struct
import subprocess

import motionfg_rgb_coverage as cov
import motionfg_rgb_motion as integer
from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,metrics,rgb_encode,rgb_decode,save
import motionfg_neural_fg as fg

def prepare(a,b,w,h,tr,binary):
    if (tr not in TRANSFERS or type(w) is not int or type(h) is not int
            or w<1 or h<1 or w*h>fg.MAX_PIXELS or not cov.valid(a,w,h,tr)
            or not cov.valid(b,w,h,tr)):
        raise ValueError("Invalid pyramid inputs")
    raw=struct.pack(">IIH",w,h,MAX_CODE[tr])+b"".join(struct.pack(">HHH",*p) for p in a+b)
    p=subprocess.run([str(Path(binary).resolve()),"--rgb-pyramid"],input=raw,
                     capture_output=True,check=True,timeout=30)
    n=w*h
    if len(p.stdout)!=48*n: raise ValueError("Invalid native output length")
    f,r,fc,rc=[],[],[],[]
    for k,(dx,dy,c,rel) in enumerate(struct.iter_unpack(">iidd",p.stdout)):
        y,x=divmod(k%n,w)
        if not (-16<=dx<=16 and -16<=dy<=16 and 0<=x+dx<w and 0<=y+dy<h
                and math.isfinite(c) and 0<=c<=1 and math.isfinite(rel) and 0<=rel<=1):
            raise ValueError("Invalid pyramid field")
        (f if k<n else r).append((dx,dy,c))
        (fc if k<n else rc).append(rel)
    return a,b,w,h,tr,f,r,fc,rc

def cost(a,b,w,h,i,dx,dy):
    y,x=divmod(i,w)
    total=0
    for yy in range(max(0,y-1),min(h,y+2)):
        for xx in range(max(0,x-1),min(w,x+2)):
            if not (0<=xx+dx<w and 0<=yy+dy<h): return None
            total+=sum(abs(p-q) for p,q in zip(a[yy*w+xx],b[(yy+dy)*w+xx+dx]))
    return total

def verify(a,b,w,h,base,pyramid):
    for k,left,right in ((5,a,b),(6,b,a)):
        for i,(m,n) in enumerate(zip(base[k],pyramid[k])):
            before=cost(left,right,w,h,i,*m[:2])
            after=cost(left,right,w,h,i,*n[:2])
            assert before is not None and after is not None and after<=before
    for k,other,rel in ((5,6,7),(6,5,8)):
        expected=fg.consistency(pyramid[k],pyramid[other],w,h)
        assert max(abs(a-b) for a,b in zip(expected,pyramid[rel]))<=2e-12

def translated(w,h,tr,seed,dx,dy):
    rng=random.Random(seed)
    bw=(w+3)//4
    bh=(h+3)//4
    blocks=[tuple(rng.randint(0,MAX_CODE[tr]) for _ in range(3)) for _ in range(bw*bh)]
    a=tuple(blocks[y//4*bw+x//4] for y in range(h) for x in range(w))
    def frame(t):
        return tuple(a[min(h-1,max(0,y-round(t*dy)))*w+min(w-1,max(0,x-round(t*dx)))]
                     for y in range(h) for x in range(w))
    return a,frame(1.),lambda t:tuple(rgb_decode(p,tr) for p in frame(t))

def compare(a,b,w,h,tr,name,seed,truth,binary,out,shift=None):
    base=integer.prepare(a,b,w,h,tr,binary)
    new=prepare(a,b,w,h,tr,binary)
    verify(a,b,w,h,base,new)
    epe={}
    if shift:
        dx,dy=shift
        for mode,pair in (("integer",base),("pyramid",new)):
            ids=[y*w+x for y in range(abs(dy)+2,h-abs(dy)-2)
                 for x in range(abs(dx)+2,w-abs(dx)-2)]
            epe[mode]=mean([math.hypot(pair[5][i][0]-dx,pair[5][i][1]-dy) for i in ids]+
                           [math.hypot(pair[6][i][0]+dx,pair[6][i][1]+dy) for i in ids])
    rows=[]
    previous={}
    prior=None
    for t in cov.PHASES:
        ref=truth(t)
        prefix=out/tr/name/str(seed)/str(t)
        for mode,pair in (("integer",base),("pyramid",new)):
            output=cov.render(pair,None,t,"baseline")
            row={"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                 **metrics(ref,output,tr,prior,previous.get(mode))}
            if shift: row["interior_epe"]=epe[mode]
            rows.append(row)
            previous[mode]=output
            save(prefix/(mode+".ppm"),output,w,h,tr)
        save(prefix/"reference.ppm",tuple(rgb_encode(p,tr) for p in ref),w,h,tr)
        prior=ref
    return rows

def run(binary,out):
    out.mkdir(parents=True,exist_ok=True)
    rows=[]
    for tr in TRANSFERS:
        w,h=48,40
        for seed in range(cov.SEED+5000,cov.SEED+5006):
            name=cov.SCENES[seed%len(cov.SCENES)]
            a=tuple(rgb_encode(p,tr) for p in cov.scene(name,w,h,seed,0.,tr))
            b=tuple(rgb_encode(p,tr) for p in cov.scene(name,w,h,seed,1.,tr))
            rows.extend(compare(a,b,w,h,tr,name,seed,
                lambda t:cov.scene(name,w,h,seed,t,tr),binary,out))
        for seed,shift in ((1901,(8,0)),(1902,(-12,4)),(1903,(16,-8))):
            a,b,truth=translated(w,h,tr,seed,*shift)
            rows.extend(compare(a,b,w,h,tr,"large_translation",seed,truth,binary,out,shift))
    summaries=[]
    for tr in TRANSFERS:
        for group in ("analytic","large_translation"):
            for mode in ("integer","pyramid"):
                part=[r for r in rows if r["transfer"]==tr and r["mode"]==mode
                      and (r["scene"]=="large_translation")== (group=="large_translation")]
                summary={"transfer":tr,"group":group,"mode":mode,"count":len(part)}
                for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae",
                          "temporal_linear_delta_mae","luma_mae_nits","interior_epe"):
                    v=[r[k] for r in part if k in r]
                    if v: summary[k]=mean(v)
                summaries.append(summary)
                print("RGB_PYRAMID",json.dumps(summary,sort_keys=True),flush=True)
    assert len(rows)==108
    (out/"report.json").write_text(json.dumps({"schema":1,"results":rows,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    args=parser.parse_args()
    run(args.binary,args.out)
