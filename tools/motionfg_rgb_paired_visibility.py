#!/usr/bin/env python3
"""Conservative paired-trajectory reconstruction candidate (no oracle masks)."""
from __future__ import annotations
import argparse
from collections import defaultdict
import json
import math
from pathlib import Path
from statistics import mean

import motionfg_rgb_coverage as cov
import motionfg_rgb_hybrid as hybrid
import motionfg_rgb_local as local
import motionfg_rgb_pyramid as pyramid
import motionfg_rgb_trajectory as trajectory
from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,metrics,rgb_decode,rgb_encode,save

def paired_splat(pair,control,t):
    """Only newly admitted reciprocal wide links; never extrapolate a hole."""
    a,b,w,h,tr,f,r,fc,rc=pair
    if pair[:5]!=control[:5] or not math.isfinite(t) or not 0<t<1:
        raise ValueError("Invalid pair/phase")
    n=w*h
    if pair==control:return {}
    bins=defaultdict(list)
    for i,(dx,dy,c) in enumerate(f):
        if (dx,dy)==control[5][i][:2] or max(abs(dx),abs(dy))<6:continue
        y,x=divmod(i,w)
        u,v=x+dx,y+dy
        if not (0<=u<w and 0<=v<h):continue
        j=v*w+u
        if r[j][:2]!=(-dx,-dy) or r[j][:2]==control[6][j][:2]:continue
        if min(fc[i],rc[j])<.05:continue
        if max(abs(x-y) for x,y in zip(a[i],b[j]))*255>8*MAX_CODE[tr]:continue
        color=cov.blend(rgb_decode(a[i],tr),rgb_decode(b[j],tr),t)
        px,py=x+t*dx,y+t*dy
        ix,iy=math.floor(px),math.floor(py)
        fx,fy=px-ix,py-iy
        for xx,yy,g in ((ix,iy,(1-fx)*(1-fy)),(ix+1,iy,fx*(1-fy)),
                        (ix,iy+1,(1-fx)*fy),(ix+1,iy+1,fx*fy)):
            if g>0 and 0<=xx<w and 0<=yy<h:
                bins[yy*w+xx].append((dx,dy,g,color))
    out={}
    for i,items in bins.items():
        coverage=sum(q[2] for q in items)
        if coverage<.75 or coverage>1.25:continue
        # Reject competing motion layers rather than choosing an unknown depth.
        if max(q[0] for q in items)-min(q[0] for q in items)>1:continue
        if max(q[1] for q in items)-min(q[1] for q in items)>1:continue
        out[i]=tuple(sum(q[2]*q[3][c] for q in items)/coverage for c in range(3))
    return out

def reconstruct(pair,control,t,*,gap_ns=16_000_000,reset=False):
    base=cov.render(pair,None,t,"baseline",gap_ns=gap_ns,reset=reset)
    if t in (0,1) or reset or not 0<gap_ns<=cov.fg.MAX_GAP_NS or pair[0]==pair[1]:
        return base,0
    support=paired_splat(pair,control,t)
    out=list(base)
    for i,color in support.items():
        out[i]=rgb_encode(color,pair[4])
    return tuple(out),len(support)

def self_test():
    for tr in TRANSFERS:
        w,h=12,5;n=w*h
        red=rgb_encode((.5,.04,.01),tr)
        blue=rgb_encode((.01,.04,.5),tr)
        a=[blue]*n;b=[blue]*n
        f=[(0,0,0.)]*n;r=f.copy();fc=[0.]*n;rc=fc.copy()
        for y in range(1,4):
            for x in range(1,4):
                i=y*w+x;j=i+6
                a[i]=red;b[j]=red
                f[i]=(6,0,1.);r[j]=(-6,0,1.);fc[i]=rc[j]=1.
        a,b=tuple(a),tuple(b)
        pair=(a,b,w,h,tr,f,r,fc,rc)
        control=(a,b,w,h,tr,[(0,0,0.)]*n,[(0,0,0.)]*n,[0.]*n,[0.]*n)
        expected={y*w+x for y in range(1,4) for x in range(4,7)}
        support=paired_splat(pair,control,.5)
        assert set(support)==expected
        out,count=reconstruct(pair,control,.5)
        assert count==9 and all(out[i]==red for i in expected)
        base=cov.render(pair,None,.5,"baseline")
        assert all(out[i]==base[i] for i in range(n) if i not in expected)
        assert reconstruct(pair,pair,.5)==(base,0)
        assert reconstruct(pair,control,0.)==(a,0)
        assert reconstruct(pair,control,.5,reset=True)==(b,0)
        assert reconstruct(pair,control,.5,gap_ns=0)==(b,0)
        swapped=(b,a,w,h,tr,r,f,rc,fc)
        control_swapped=(b,a,*control[2:])
        assert paired_splat(pair,control,.25).keys()==paired_splat(swapped,control_swapped,.75).keys()
        weak=(a,b,w,h,tr,f,r,[0.]*n,rc)
        assert not paired_splat(weak,control,.5)
    print("Paired RGB visibility self-test passed",flush=True)

def evaluate(a,b,w,h,tr,name,seed,truth,binary,out):
    base=hybrid.prepare(a,b,w,h,tr,binary)
    pair=trajectory.prepare(a,b,w,h,tr,binary)
    swapped=(b,a,w,h,tr,pair[6],pair[5],pair[8],pair[7])
    reverse_base=(b,a,w,h,tr,base[6],base[5],base[8],base[7])
    rows=[];previous={};prior=None
    for t in cov.PHASES:
        ref=truth(t)
        baseline=cov.render(pair,None,t,"baseline")
        candidate,count=reconstruct(pair,base,t)
        support=paired_splat(pair,base,t)
        reverse=paired_splat(swapped,reverse_base,1-t)
        assert support.keys()==reverse.keys()
        assert all(abs(v-u)<1e-12 for i in support for v,u in zip(support[i],reverse[i]))
        assert all(x==y or i in support for i,(x,y) in enumerate(zip(candidate,baseline)))
        if pair==base:assert candidate==baseline and count==0
        prefix=out/tr/name/str(seed)/str(t)
        for mode,output in (("trajectory",baseline),("paired",candidate)):
            row={"transfer":tr,"group":name,"seed":seed,"phase":t,"mode":mode,
                 "supported_pixels":count,"changed_pixels":sum(x!=y for x,y in zip(output,baseline)),
                 **metrics(ref,output,tr,prior,previous.get(mode))}
            if name in ("mixed_known","mixed_fresh"):
                decoded=[rgb_decode(p,tr) for p in output]
                for label,ids in local.mixed_regions(w,h,t).items():
                    row[label+"_mae"]=mean(abs(decoded[i][c]-ref[i][c]) for i in ids for c in range(3))
            rows.append(row);previous[mode]=output
            save(prefix/(mode+".ppm"),output,w,h,tr)
        save(prefix/"reference.ppm",tuple(rgb_encode(p,tr) for p in ref),w,h,tr)
        prior=ref
    return rows

def run(binary,out):
    out.mkdir(parents=True,exist_ok=True)
    rows=[]
    for tr in TRANSFERS:
        w,h=48,40
        for seed in range(cov.SEED+7000,cov.SEED+7006):
            name=cov.SCENES[seed%len(cov.SCENES)]
            a=tuple(rgb_encode(p,tr) for p in cov.scene(name,w,h,seed,0.,tr))
            b=tuple(rgb_encode(p,tr) for p in cov.scene(name,w,h,seed,1.,tr))
            rows.extend(evaluate(a,b,w,h,tr,"analytic",seed,
                lambda t:cov.scene(name,w,h,seed,t,tr),binary,out))
        for seed,shift in ((2901,(-8,-4)),(2902,(12,8)),(2903,(-16,0))):
            a,b,truth=pyramid.translated(w,h,tr,seed,*shift)
            rows.extend(evaluate(a,b,w,h,tr,"large",seed,truth,binary,out))
        for group,seeds in (("mixed_known",(3901,3902,4901,4902,5901,5902)),
                            ("mixed_fresh",(6901,6902,6903,6904,6905,6906))):
            for seed in seeds:
                a,b,truth=hybrid.mixed(w,h,tr,seed)
                rows.extend(evaluate(a,b,w,h,tr,group,seed,truth,binary,out))
    summaries=[]
    for tr in TRANSFERS:
        for group in ("analytic","large","mixed_known","mixed_fresh"):
            for mode in ("trajectory","paired"):
                part=[r for r in rows if r["transfer"]==tr and r["group"]==group and r["mode"]==mode]
                summary={"transfer":tr,"group":group,"mode":mode,"count":len(part),
                         "supported_pixels":sum(r["supported_pixels"] for r in part),
                         "changed_pixels":sum(r["changed_pixels"] for r in part)}
                for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae",
                          "temporal_linear_delta_mae","luma_mae_nits","foreground_mae",
                          "vacated_or_future_mae","background_mae"):
                    v=[r[k] for r in part if k in r]
                    if v:summary[k]=mean(v)
                summaries.append(summary)
                print("RGB_PAIRED_VISIBILITY",json.dumps(summary,sort_keys=True),flush=True)
    assert len(rows)==252
    (out/"report.json").write_text(json.dumps({"schema":1,"results":rows,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--binary",type=Path)
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:self_test()
    if args.binary and args.out:run(args.binary,args.out)
    elif args.binary or args.out or not args.self_test:parser.error("Use --self-test or --binary and --out")
