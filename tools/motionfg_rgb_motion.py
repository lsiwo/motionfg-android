#!/usr/bin/env python3
"""RGB8/RGB10 Rust motion: independent Python oracle and downstream comparison."""
from __future__ import annotations
import argparse
import json
import math
from pathlib import Path
import random
from statistics import mean
import struct
import subprocess

import motionfg_neural_fg as fg
import motionfg_rgb_coverage as coverage
from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,LUMA,decode,metrics,save


def oracle(a,b,w,h,maximum):
    scale=255/maximum
    out=[]
    for y in range(h):
        for x in range(w):
            support=[(i,j,a[(y+j)*w+x+i])
                     for j in range(max(-1,-y),min(1,h-1-y)+1)
                     for i in range(max(-1,-x),min(1,w-1-x)+1)]
            avg=[mean(p[c] for _,_,p in support) for c in range(3)]
            variance=mean(mean((p[c]-avg[c])**2 for _,_,p in support)
                          for c in range(3))*scale**2
            candidates=[]
            for dy in range(-4,5):
                for dx in range(-4,5):
                    if any(not (0<=x+i+dx<w and 0<=y+j+dy<h) for i,j,_ in support):
                        continue
                    cost=sum(abs(p[c]-b[(y+j+dy)*w+x+i+dx][c])
                             for i,j,p in support for c in range(3))
                    candidates.append((cost,dx*dx+dy*dy,dx,dy))
            candidates.sort()
            cost,_,dx,dy=candidates[0]
            norm=scale/(3*len(support))
            margin=(candidates[1][0]-cost)*norm if len(candidates)>1 else 0.
            conf=fg.clamp(variance/256)*fg.clamp(margin/12)*fg.clamp(1-cost*norm/48)
            out.append((dx,dy,conf))
    return out


def prepare(a,b,w,h,tr,binary):
    if (tr not in TRANSFERS or type(w) is not int or type(h) is not int
            or w<1 or h<1 or w*h>fg.MAX_PIXELS or not coverage.valid(a,w,h,tr)
            or not coverage.valid(b,w,h,tr)):
        raise ValueError("Invalid RGB motion pair")
    maximum=MAX_CODE[tr]
    raw=struct.pack(">IIH",w,h,maximum)+b"".join(struct.pack(">HHH",*p) for p in a+b)
    proc=subprocess.run([str(Path(binary).resolve()),"--rgb"],input=raw,
                        capture_output=True,check=True,timeout=30)
    n=w*h
    if len(proc.stdout)!=48*n: raise ValueError("Invalid native output length")
    f,r,fc,rc=[],[],[],[]
    for k,(dx,dy,c,rel) in enumerate(struct.iter_unpack(">iidd",proc.stdout)):
        y,x=divmod(k%n,w)
        if not (-4<=dx<=4 and -4<=dy<=4 and 0<=x+dx<w and 0<=y+dy<h
                and math.isfinite(c) and 0<=c<=1 and math.isfinite(rel) and 0<=rel<=1):
            raise ValueError("Invalid native RGB evidence")
        (f if k<n else r).append((dx,dy,c))
        (fc if k<n else rc).append(rel)
    return a,b,w,h,tr,f,r,fc,rc


def isoluma(w,h,tr,seed):
    # Choose random R/B, solve G for a fixed signal luma. Rounded codes
    # differ by <= half a native code in luma, then collapse to the same
    # 8-bit guide. The known translation is evaluation-only.
    rng=random.Random(seed)
    maximum=MAX_CODE[tr]
    weights=LUMA[tr]
    a=[]
    target=128/255
    for _ in range(w*h):
        red=rng.randint(0,maximum)
        blue=rng.randint(0,maximum)
        green=round((target*maximum-weights[0]*red-weights[2]*blue)/weights[1])
        a.append((red,green,blue))
    a=tuple(a)
    assert coverage.valid(a,w,h,tr)
    assert len(set(coverage.guide(a,tr)))==1
    def shift(t):
        # Integer translation at all three tested phases.
        return tuple(a[y*w+max(0,x-round(4*t))] for y in range(h) for x in range(w))
    return a,shift(1.),shift


def parity(binary):
    count=0
    maximum=0.
    rng=random.Random(92103)
    for tr in TRANSFERS:
        for w,h in ((1,1),(1,8),(9,7),(16,12)):
            a=tuple(tuple(rng.randint(0,MAX_CODE[tr]) for _ in range(3)) for _ in range(w*h))
            b=tuple(a[i//w*w+max(0,i%w-2)] for i in range(w*h))
            pair=prepare(a,b,w,h,tr,binary)
            f=oracle(a,b,w,h,MAX_CODE[tr])
            r=oracle(b,a,w,h,MAX_CODE[tr])
            for expected,actual in ((f,pair[5]),(r,pair[6])):
                for m,n in zip(expected,actual):
                    assert m[:2]==n[:2]
                    maximum=max(maximum,abs(m[2]-n[2]))
                    count+=1
            for expected,actual in ((fg.consistency(f,r,w,h),pair[7]),
                                    (fg.consistency(r,f,w,h),pair[8])):
                maximum=max(maximum,max(abs(m-n) for m,n in zip(expected,actual)))
    assert maximum<=2e-12
    for raw in (b"",struct.pack(">IIH",65,65,255),struct.pack(">IIH",1,1,256),
                struct.pack(">IIH",1,1,255)+struct.pack(">6H",256,0,0,0,0,0),
                struct.pack(">IIH",1,1,255)+bytes(13)):
        p=subprocess.run([str(Path(binary).resolve()),"--rgb"],input=raw,capture_output=True,timeout=30)
        assert p.returncode!=0 and not p.stdout
    print("RGB_MOTION_PARITY",json.dumps({"vectors":count,"max_evidence_error":maximum}),flush=True)


def evaluate(binary,out):
    w,h=40,28
    results=[]
    for tr in TRANSFERS:
        for seed in range(coverage.SEED+3000,coverage.SEED+3006):
            name=coverage.SCENES[seed%len(coverage.SCENES)]
            _,luma=coverage.dataset(seed,w,h,tr,binary)
            a,b=luma[:2]
            truth=lambda t: coverage.scene(name,w,h,seed,t,tr)
            results.extend(compare(a,b,w,h,tr,name,seed,truth,luma,binary,out))
        for seed in (77201,77202):
            a,b,shift=isoluma(w,h,tr,seed)
            luma=coverage.prepare(a,b,w,h,tr,binary)
            truth=lambda t:tuple(tuple(decode(c/MAX_CODE[tr],tr) for c in p) for p in shift(t))
            rows=compare(a,b,w,h,tr,"isoluminant_translation",seed,truth,luma,binary,out,known=True)
            results.extend(rows)
    summaries=[]
    for tr in TRANSFERS:
        for group in ("analytic","isoluminant"):
            for mode in ("luma","rgb"):
                rows=[r for r in results if r["transfer"]==tr and r["mode"]==mode
                      and (r["scene"]=="isoluminant_translation")== (group=="isoluminant")]
                summary={"transfer":tr,"group":group,"mode":mode,"count":len(rows)}
                for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae",
                          "temporal_linear_delta_mae","luma_mae_nits","interior_epe"):
                    v=[r[k] for r in rows if k in r]
                    if v: summary[k]=mean(v)
                summaries.append(summary)
                print("RGB_MOTION",json.dumps(summary,sort_keys=True),flush=True)
    assert len(results)==96
    (out/"report.json").write_text(json.dumps({"schema":1,"results":results,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")


def compare(a,b,w,h,tr,name,seed,truth,luma,binary,out,known=False):
    pairs={"luma":luma,"rgb":prepare(a,b,w,h,tr,binary)}
    epe={}
    if known:
        for mode,pair in pairs.items():
            f,r=pair[5:7]
            # Interior only: full translated patches exist in both endpoints.
            ids=[y*w+x for y in range(5,h-5) for x in range(5,w-5)]
            epe[mode]=mean([math.hypot(f[i][0]-4,f[i][1]) for i in ids]+
                           [math.hypot(r[i][0]+4,r[i][1]) for i in ids])
        assert epe["rgb"]<epe["luma"]
    results=[]
    previous={}
    prev_truth=None
    for t in coverage.PHASES:
        ref=truth(t)
        prefix=out/tr/name/str(seed)/str(t)
        for mode,pair in pairs.items():
            # Same analytic RGB reconstruction, no retraining confound.
            output=coverage.render(pair,None,t,"baseline")
            row={"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                 **metrics(ref,output,tr,prev_truth,previous.get(mode))}
            if known: row["interior_epe"]=epe[mode]
            results.append(row)
            previous[mode]=output
            save(prefix/(mode+".ppm"),output,w,h,tr)
        from motionfg_rgb_temporal_aa import rgb_encode
        save(prefix/"reference.ppm",tuple(rgb_encode(v,tr) for v in ref),w,h,tr)
        prev_truth=ref
    return results


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    parity(args.binary)
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        evaluate(args.binary,args.out)
