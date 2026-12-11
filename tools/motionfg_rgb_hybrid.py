#!/usr/bin/env python3
"""Independent hybrid selection oracle and same-input RGB reconstruction."""
from __future__ import annotations
import argparse
from collections import Counter
import json
import math
from pathlib import Path
import random
from statistics import mean
import struct
import subprocess
import motionfg_rgb_coverage as cov
import motionfg_rgb_motion as integer
import motionfg_rgb_pyramid as pyramid
from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,metrics,rgb_encode,rgb_decode,save

def prepare(a,b,w,h,tr,binary):
    raw=struct.pack(">IIH",w,h,MAX_CODE[tr])+b"".join(struct.pack(">HHH",*p) for p in a+b)
    p=subprocess.run([str(Path(binary).resolve()),"--rgb-hybrid"],input=raw,
                     capture_output=True,check=True,timeout=30)
    n=w*h
    if len(p.stdout)!=48*n: raise ValueError("Invalid hybrid field length")
    f,r,fc,rc=[],[],[],[]
    for k,(dx,dy,c,rel) in enumerate(struct.iter_unpack(">iidd",p.stdout)):
        y,x=divmod(k%n,w)
        if not (-16<=dx<=16 and -16<=dy<=16 and 0<=x+dx<w and 0<=y+dy<h
                and math.isfinite(c) and 0<=c<=1 and math.isfinite(rel) and 0<=rel<=1):
            raise ValueError("Invalid hybrid field")
        (f if k<n else r).append((dx,dy,c))
        (fc if k<n else rc).append(rel)
    return a,b,w,h,tr,f,r,fc,rc

def vote(wide,swap=False):
    a,b,w,h,tr,f,r,fc,rc=wide
    if w<8 or h<8: return None
    if swap: f,r,fc,rc=r,f,rc,fc
    samples=[]
    for field,rel,sign in ((f,fc,1),(r,rc,-1)):
        samples.append([(i,sign*dx,sign*dy) for i,((dx,dy,c),q) in
                        enumerate(zip(field,rel)) if c>=.15 and q>=.05])
    hist=Counter((x,y) for part in samples for _,x,y in part)
    def score(x,y):
        return sum(hist[(xx,yy)] for xx in range(x-1,x+2) for yy in range(y-1,y+2))
    dx,dy=min(((x,y) for x in range(-16,17) for y in range(-16,17)),
              key=lambda p:(-score(*p),p[0]**2+p[1]**2,*p))
    if max(abs(dx),abs(dy))<6: return None
    for part in samples:
        agree=[i for i,x,y in part if abs(x-dx)<=1 and abs(y-dy)<=1]
        quadrants={(i%w>=w//2,i//w>=h//2) for i in agree}
        if len(agree)<8 or 10*len(agree)<w*h or 2*len(agree)<=len(part) or len(quadrants)<3:
            return None
    return dx,dy

def chosen(wide):
    a,b=vote(wide),vote(wide,True)
    return a is not None and b==(-a[0],-a[1])

def mixed(w,h,tr,seed):
    # Fast local foreground over independently moving background.
    # Labels and positions are only used by this evaluation generator.
    rng=random.Random(seed)
    bw=(w+3)//4
    bh=(h+3)//4
    blocks=[tuple(rng.randint(0,MAX_CODE[tr]) for _ in range(3)) for _ in range(bw*bh)]
    fgblocks=[tuple(rng.randint(0,MAX_CODE[tr]) for _ in range(3)) for _ in range(9)]
    def frame(t):
        dx=round(t*12)
        back=round(t*2)
        out=[]
        for y in range(h):
            for x in range(w):
                u=x-6-dx;v=y-12
                if 0<=u<12 and 0<=v<12:
                    out.append(fgblocks[v//4*3+u//4])
                else:
                    out.append(blocks[y//4*bw+max(0,x-back)//4])
        return tuple(out)
    return frame(0.),frame(1.),lambda t:tuple(rgb_decode(p,tr) for p in frame(t))

def compare(a,b,w,h,tr,name,seed,truth,binary,out,shift=None):
    base=integer.prepare(a,b,w,h,tr,binary)
    wide=pyramid.prepare(a,b,w,h,tr,binary)
    hybrid=prepare(a,b,w,h,tr,binary)
    admitted=chosen(wide) and a!=b
    expected=wide if admitted else base
    # Exact output bytes including original evidence: no mixed fields.
    assert hybrid==expected
    swapped=prepare(b,a,w,h,tr,binary)
    assert hybrid[5]==swapped[6] and hybrid[6]==swapped[5]
    assert hybrid[7]==swapped[8] and hybrid[8]==swapped[7]
    pairs=(("integer",base),("pyramid",wide),("hybrid",hybrid))
    epe={}
    if shift:
        dx,dy=shift
        ids=[y*w+x for y in range(abs(dy)+2,h-abs(dy)-2)
             for x in range(abs(dx)+2,w-abs(dx)-2)]
        for mode,pair in pairs:
            epe[mode]=mean([math.hypot(pair[5][i][0]-dx,pair[5][i][1]-dy) for i in ids]+
                           [math.hypot(pair[6][i][0]+dx,pair[6][i][1]+dy) for i in ids])
    rows=[]
    previous={}
    prior=None
    for t in cov.PHASES:
        ref=truth(t)
        prefix=out/tr/name/str(seed)/str(t)
        for mode,pair in pairs:
            output=cov.render(pair,None,t,"baseline")
            row={"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                 "wide_admitted":admitted,**metrics(ref,output,tr,prior,previous.get(mode))}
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
        # First reproduce prior development split, then a different seed
        # split and a mixed-motion family. No tuning on evaluation outputs.
        for group,start in (("development",cov.SEED+5000),("heldout",cov.SEED+6000)):
            for seed in range(start,start+6):
                scene=cov.SCENES[seed%len(cov.SCENES)]
                a=tuple(rgb_encode(p,tr) for p in cov.scene(scene,w,h,seed,0.,tr))
                b=tuple(rgb_encode(p,tr) for p in cov.scene(scene,w,h,seed,1.,tr))
                part=compare(a,b,w,h,tr,group+"-"+scene,seed,
                    lambda t:cov.scene(scene,w,h,seed,t,tr),binary,out)
                for row in part: row["group"]=group
                rows.extend(part)
        for group,cases in (("development_large",((1901,(8,0)),(1902,(-12,4)),(1903,(16,-8)))),
                            ("heldout_large",((2901,(-8,-4)),(2902,(12,8)),(2903,(-16,0))))):
            for seed,shift in cases:
                a,b,truth=pyramid.translated(w,h,tr,seed,*shift)
                part=compare(a,b,w,h,tr,group,seed,truth,binary,out,shift)
                for row in part: row["group"]=group
                rows.extend(part)
        for seed in (3901,3902):
            a,b,truth=mixed(w,h,tr,seed)
            part=compare(a,b,w,h,tr,"mixed",seed,truth,binary,out)
            for row in part: row["group"]="mixed"
            rows.extend(part)
    summaries=[]
    for tr in TRANSFERS:
        for group in ("development","heldout","development_large","heldout_large","mixed"):
            for mode in ("integer","pyramid","hybrid"):
                part=[r for r in rows if r["transfer"]==tr and r["group"]==group and r["mode"]==mode]
                summary={"transfer":tr,"group":group,"mode":mode,"count":len(part),
                         "wide_admitted_pairs":sum(r["wide_admitted"] for r in part)//3}
                for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae",
                          "temporal_linear_delta_mae","luma_mae_nits","interior_epe"):
                    v=[r[k] for r in part if k in r]
                    if v: summary[k]=mean(v)
                summaries.append(summary)
                print("RGB_HYBRID",json.dumps(summary,sort_keys=True),flush=True)
    assert len(rows)==360
    (out/"report.json").write_text(json.dumps({"schema":1,"results":rows,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    args=parser.parse_args()
    run(args.binary,args.out)
