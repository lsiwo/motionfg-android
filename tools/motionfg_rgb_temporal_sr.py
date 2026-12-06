#!/usr/bin/env python3
"""Quality-first RGB temporal SR with registered, quantized linear box observations.

Known shifts, not estimated game motion. No HR target, true visibility mask,
or scene label enters reconstruction. No Android runtime or NVIDIA weights.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

from motionfg_spatial_sr import SCALES, interpolate, project_box
from motionfg_temporal_sr import footprints, MAX_HISTORY, MAX_AGE_NS
from motionfg_rgb_temporal_aa import (TRANSFERS, MAX_CODE, decode, rgb_decode,
    rgb_encode, radiance, save, packed, metrics)

SCENES=("color_edges","fine_lines","camera_pan","highlights")
CONDITIONS=("registered","corrupted","reset")
MODES=("spatial","temporal","guarded")
ITERATIONS=48
MAX_PIXELS=65536
ANCHOR_WEIGHT=2.
PRIOR_WEIGHT=.025
DELTA={"sRGB":.08,"PQ":.012}


@dataclass(frozen=True)
class Observation:
    pixels: tuple
    timestamp_ns: int
    epoch: int
    dx: int=0
    dy: int=0


def valid_codes(pixels,w,h,tr):
    return (isinstance(pixels,tuple) and len(pixels)==w*h
            and all(isinstance(p,tuple) and len(p)==3 and
                    all(type(v) is int and 0<=v<=MAX_CODE[tr] for v in p)
                    for p in pixels))


def validate(current,history,w,h,scale,tr,mode):
    if (tr not in TRANSFERS or mode not in MODES or type(w) is not int
            or type(h) is not int or w<1 or h<1 or type(scale) is not int
            or scale not in SCALES or w*h*scale*scale>MAX_PIXELS
            or len(history)>MAX_HISTORY or not isinstance(current,Observation)
            or not valid_codes(current.pixels,w,h,tr)
            or type(current.timestamp_ns) is not int or current.timestamp_ns<0
            or current.dx!=0 or current.dy!=0):
        raise ValueError("Invalid RGB SR contract")


def spatial(low,w,h,scale,tr):
    channels=[]
    for c in range(3):
        data=[rgb_decode(p,tr)[c] for p in low]
        initial=interpolate(data,w,h,scale,"lanczos3")
        channels.append(project_box(initial,data,w,h,scale))
    return [tuple(ch[i] for ch in channels) for i in range(w*h*scale*scale)]


def code_interval(code,tr):
    maximum=MAX_CODE[tr]
    return (decode(max(0.,(code-.5)/maximum),tr),
            decode(min(1.,(code+.5)/maximum),tr))


def feasible(current_intervals,historical_code,indices,w,scale,tr):
    """Necessary linear-light interval test with both input quantizers.

    No assumption that the decoded code center is the exact observed mean.
    Each current block supplies a feasible mean interval; a shifted box
    overlaps k of its n unknown pixels, all bounded in [0,1].
    Reject the entire RGB observation if any channel is impossible.
    """
    ow,n=w*scale,scale*scale
    counts={}
    for i in indices:
        y,x=divmod(i,ow)
        block=(y//scale)*w+x//scale
        counts[block]=counts.get(block,0)+1
    for c in range(3):
        lower,upper=0.,0.
        for block,k in counts.items():
            lo,hi=current_intervals[block][c]
            lower+=max(0.,n*lo-(n-k))
            upper+=min(float(k),n*hi)
        lo,hi=code_interval(historical_code[c],tr)
        if hi<lower/n-1e-10 or lo>upper/n+1e-10:
            return False
    return True


def average(values,indices):
    n=len(indices)
    return tuple(sum(values[i][c] for i in indices)/n for c in range(3))


def objective(values,initial,rows,delta,n):
    total=0.
    for indices,target,weight in rows:
        a=average(values,indices)
        norm=math.sqrt(sum((x-y)**2 for x,y in zip(a,target)))
        cost=.5*norm*norm
        if weight!=ANCHOR_WEIGHT and norm>delta:
            cost=delta*(norm-.5*delta)
        total+=weight*n*cost
    return total+.5*PRIOR_WEIGHT*sum((x-y)**2 for p,q in zip(values,initial) for x,y in zip(p,q))


def solve(current,history,w,h,scale,tr,mode="guarded"):
    validate(current,history,w,h,scale,tr,mode)
    initial=spatial(current.pixels,w,h,scale,tr)
    fallback=tuple(rgb_encode(p,tr) for p in initial)
    diag={"history_count":len(history),"accepted_history":0,"local_tested":0,
          "local_rejected":0,"local_accepted":0,"reasons":{},
          "iterations":0,"initial_objective":None,"final_objective":None}
    if mode=="spatial":
        return fallback,diag
    anchor=[rgb_decode(p,tr) for p in current.pixels]
    intervals=[tuple(code_interval(v,tr) for v in p) for p in current.pixels]
    rows=[(idx,anchor[k],ANCHOR_WEIGHT) for k,idx in footprints(w,h,scale,0,0)]
    last=-1
    seen={(0,0)}
    def reject(reason):
        diag["reasons"][reason]=diag["reasons"].get(reason,0)+1
    for f in history:
        if (not isinstance(f,Observation) or not valid_codes(f.pixels,w,h,tr)
                or type(f.timestamp_ns) is not int or type(f.dx) is not int
                or type(f.dy) is not int or max(abs(f.dx),abs(f.dy))>2*scale):
            reject("invalid");continue
        if f.timestamp_ns<=last:
            reject("nonmonotonic");continue
        last=f.timestamp_ns
        if f.epoch!=current.epoch:
            reject("epoch");continue
        if not 0<current.timestamp_ns-f.timestamp_ns<=MAX_AGE_NS:
            reject("age");continue
        if (f.dx,f.dy) in seen:
            reject("duplicate");continue
        fp=footprints(w,h,scale,f.dx,f.dy)
        if len(fp)<max(4,w*h//2):
            reject("overlap");continue
        accepted=[]
        for k,idx in fp:
            if mode=="guarded":
                diag["local_tested"]+=1
                if not feasible(intervals,f.pixels[k],idx,w,scale,tr):
                    diag["local_rejected"]+=1
                    continue
                diag["local_accepted"]+=1
            accepted.append((idx,rgb_decode(f.pixels[k],tr),1.))
        if not accepted:
            reject("local_infeasible");continue
        seen.add((f.dx,f.dy))
        diag["accepted_history"]+=1
        rows.extend(accepted)
    if not diag["accepted_history"]:
        return fallback,diag
    area=scale*scale
    delta=DELTA[tr]
    coverage=[PRIOR_WEIGHT]*len(initial)
    for indices,_,weight in rows:
        for i in indices:
            coverage[i]+=weight
    values=initial.copy()
    diag["initial_objective"]=objective(values,initial,rows,delta,area)
    for _ in range(ITERATIONS):
        correction=[[PRIOR_WEIGHT*(a-b) for a,b in zip(p,q)] for p,q in zip(initial,values)]
        for indices,target,weight in rows:
            error=[a-b for a,b in zip(target,average(values,indices))]
            norm=math.sqrt(sum(x*x for x in error))
            influence=1. if weight==ANCHOR_WEIGHT or norm<=delta else delta/norm
            for i in indices:
                for c in range(3):
                    correction[i][c]+=weight*influence*error[c]
        values=[tuple(max(0.,min(1.,v+.9*d/cov)) for v,d in zip(p,q))
                for p,q,cov in zip(values,correction,coverage)]
    diag["iterations"]=ITERATIONS
    diag["final_objective"]=objective(values,initial,rows,delta,area)
    return tuple(rgb_encode(p,tr) for p in values),diag


def acquire(high,w,h,scale,dx,dy,tr):
    # Invalid footprints are never included in the solver.
    output=[(0,0,0)]*(w*h)
    for k,indices in footprints(w,h,scale,dx,dy):
        output[k]=rgb_encode(average(high,indices),tr)
    return tuple(output)


def render(name,w,h,tr):
    return [tuple(mean(radiance(name,x+(a+.5)/4,y+(b+.5)/4,0,tr)[c]
                       for b in range(4) for a in range(4))
                  for c in range(3)) for y in range(h) for x in range(w)]


def history_for(high,w,h,scale,tr,condition,current):
    offsets=[(x,y) for y in range(scale) for x in range(scale) if x or y]
    result=[]
    for i,(dx,dy) in enumerate(offsets):
        data=acquire(high,w,h,scale,dx,dy,tr)
        if condition=="corrupted":
            data=list(data)
            for y in range(h//4,h//2):
                for x in range(w//4,w//2):
                    data[y*w+x]=tuple(MAX_CODE[tr]-v for v in data[y*w+x])
            data=tuple(data)
        result.append(Observation(data,current.timestamp_ns-(len(offsets)-i)*8_000_000,
                                  current.epoch-int(condition=="reset"),dx,dy))
    return result


def evaluate(out=None):
    w,h=12,10
    rows=[]
    for tr in TRANSFERS:
        for scale in SCALES:
            ow,oh=w*scale,h*scale
            for name in SCENES:
                high=render(name,ow,oh,tr)
                current=Observation(acquire(high,w,h,scale,0,0,tr),300_000_000,2)
                baseline,_=solve(current,[],w,h,scale,tr,"spatial")
                for condition in CONDITIONS:
                    history=history_for(high,w,h,scale,tr,condition,current)
                    outputs={}
                    for mode in MODES:
                        result,d=solve(current,history,w,h,scale,tr,mode)
                        outputs[mode]=result
                        if condition=="reset":
                            assert result==baseline and d["accepted_history"]==0
                        if condition=="registered" and mode=="guarded":
                            assert d["local_rejected"]==0,d
                            assert result==outputs["temporal"]
                        if d["iterations"]:
                            assert d["final_objective"]<=d["initial_objective"]+1e-8,d
                        row={"transfer":tr,"scale":scale,"scene":name,"condition":condition,
                             "mode":mode,"diagnostics":d,
                             "output_sha256":hashlib.sha256(packed(result,tr)).hexdigest()}
                        row.update(metrics(high,result,tr))
                        rows.append(row)
                        if out is not None:
                            prefix=out/tr/f"{scale}x"/name/condition
                            save(prefix/(mode+".ppm"),result,ow,oh,tr)
                    if out is not None:
                        save(prefix/"reference.ppm",tuple(rgb_encode(p,tr) for p in high),ow,oh,tr)
                        save(prefix/"current.ppm",current.pixels,w,h,tr)
                        for i,f in enumerate(history):
                            save(prefix/f"history-{i:02}.ppm",f.pixels,w,h,tr)
    summaries=[]
    for tr in TRANSFERS:
        for scale in SCALES:
            for condition in CONDITIONS:
                for mode in MODES:
                    part=[r for r in rows if (r["transfer"],r["scale"],r["condition"],r["mode"])
                          ==(tr,scale,condition,mode)]
                    item={"transfer":tr,"scale":scale,"condition":condition,"mode":mode,"count":len(part)}
                    for key in ("linear_rgb_mae","linear_rgb_rmse","linear_luma_mae","signal_rgb_mae","luma_mae_nits"):
                        vals=[r[key] for r in part if key in r]
                        if vals:
                            item[key]=mean(vals)
                    for key in ("accepted_history","local_tested","local_rejected","local_accepted"):
                        item[key]=sum(r["diagnostics"][key] for r in part)
                    summaries.append(item)
    return {"schema":1,"registration":"known integer HR-grid offset",
            "source_size":[w,h],"results":rows,"summaries":summaries}


def self_test():
    for tr in TRANSFERS:
        for scale in SCALES:
            w,h=8,6
            ow,oh=w*scale,h*scale
            # Arbitrary colors and high frequencies, not tuned to scenes.
            high=[((i*37%251)/250,(i*71%239)/238,(i*19%233)/232) for i in range(ow*oh)]
            current=Observation(acquire(high,w,h,scale,0,0,tr),300_000_000,2)
            bounds=[tuple(code_interval(v,tr) for v in p) for p in current.pixels]
            for dx in range(1-scale,scale):
                for dy in range(1-scale,scale):
                    obs=acquire(high,w,h,scale,dx,dy,tr)
                    assert all(feasible(bounds,obs[k],idx,w,scale,tr)
                               for k,idx in footprints(w,h,scale,dx,dy)),(tr,scale,dx,dy)
            black=((0,0,0),)*(w*h)
            current=Observation(black,300_000_000,2)
            damaged=list(black)
            damaged[w+1]=(0,MAX_CODE[tr],0)
            hist=[Observation(tuple(damaged),290_000_000,2,1,0)]
            clean,d=solve(current,hist,w,h,scale,tr)
            assert clean==((0,0,0),)*(ow*oh) and d["local_rejected"]==1,d
            stale=[Observation(tuple(damaged),1,2,1,0)]
            assert solve(current,stale,w,h,scale,tr)[0]==clean
            reset=[Observation(tuple(damaged),290_000_000,1,1,0)]
            assert solve(current,reset,w,h,scale,tr)[0]==clean
            constant=(MAX_CODE[tr]//3,MAX_CODE[tr]//2,MAX_CODE[tr]//4)
            current=Observation((constant,)*(w*h),300_000_000,2)
            out,d=solve(current,[],w,h,scale,tr)
            assert out==(constant,)*(ow*oh)
            high=render("fine_lines",ow,oh,tr)
            current=Observation(acquire(high,w,h,scale,0,0,tr),300_000_000,2)
            history=history_for(high,w,h,scale,tr,"registered",current)
            _,d=solve(current,history,w,h,scale,tr)
            assert d["accepted_history"]>0 and d["local_rejected"]==0,d
            assert d["final_objective"]<=d["initial_objective"]+1e-8,d
    print("MotionFG RGB temporal SR self-test passed: quantizer-aware feasibility, shared RGB rejection, constant preservation, reset, age and objective descent.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        report=evaluate(args.out)
        assert len(report["results"])==216
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        for r in report["summaries"]:
            print("RGB_TEMPORAL_SR",json.dumps(r,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
