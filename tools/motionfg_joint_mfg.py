#!/usr/bin/env python3
"""Joint MFG sequence coverage correction, independently written CPU reference.

Use a single endpoint pair and estimated trajectories at requested timestamps.
No ground-truth flow, image, visibility mask or scene labels in inference.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random
from statistics import mean

import motionfg_neural_fg as fg
import motionfg_fg_repair as repair
from motionfg_benchmark import image_metrics, edge_mae, write_pgm

MODES=("baseline","independent","joint")
FACTORS=(2,3,4)
INTERVALS=(16_666_667,25_000_003)
SEED=110501
MIN_TRACK_RELIABILITY=.005
MAX_GUIDE_DELTA=.12
MAX_CONTEXT_DELTA=.12
MIX=.5


def schedule(start,end,factor):
    if (type(start) is not int or type(end) is not int or start<0
            or type(factor) is not int or factor not in FACTORS
            or not 0<end-start<=fg.MAX_GAP_NS or end-start<factor):
        raise ValueError("Invalid MFG schedule")
    # Integer timestamp arithmetic, not nominal display phases.
    ticks=tuple(start+((end-start)*k)//factor for k in range(factor+1))
    assert all(a<b for a,b in zip(ticks,ticks[1:]))
    return ticks


def independent_alphas(model,inputs):
    repair.validate(model)
    return [[fg.forward(model,x,.5)[1] if x is not None else None
             for _,_,x,_ in phase] for phase in inputs]


def track_index(w,h,i,dx,dy,t):
    y,x=divmod(i,w)
    u=math.floor(x+t*dx+.5)
    v=math.floor(y+t*dy+.5)
    return v*w+u if 0<=u<w and 0<=v<h else None


def consensus(pair,phases,inputs,alphas):
    """Vote on correction strengths along endpoint-derived tracks.

    All votes are from independent proposals. Never reuse generated pixels
    as source frames, modify trusted pixels, or invent motion for no support.
    """
    _,_,w,h,f,r,fc,rc=pair
    n=w*h
    if (not 1<=len(phases)<=3 or len(inputs)!=len(phases)
            or len(alphas)!=len(phases)
            or any(len(x)!=n for x in inputs) or any(len(x)!=n for x in alphas)
            or any(not 0<t<1 for t in phases)
            or any(a>=b for a,b in zip(phases,phases[1:]))):
        raise ValueError("Invalid joint input")
    totals=[[0.]*n for _ in phases]
    weights=[[0.]*n for _ in phases]
    links=0
    for field,reliability,reverse in ((f,fc,False),(r,rc,True)):
        for i,((dx,dy,_),rel) in enumerate(zip(field,reliability)):
            if rel<MIN_TRACK_RELIABILITY:
                continue
            candidates=[]
            for k,t in enumerate(phases):
                j=track_index(w,h,i,dx,dy,1-t if reverse else t)
                if j is None or alphas[k][j] is None:
                    continue
                old,context,x,status=inputs[k][j]
                if x is None or status!="repairable" or abs(context-old)<1e-4:
                    continue
                candidates.append((k,j,old,context,x[3]))
            # Check compatible local correction direction and source guide.
            # Do not average across a detected edge or sign reversal.
            for k,j,old,context,guide in candidates:
                for l,q,other,other_context,other_guide in candidates:
                    if l==k or (context-old)*(other_context-other)<=0:
                        continue
                    if (abs(guide-other_guide)>MAX_GUIDE_DELTA
                            or abs(context-other_context)>MAX_CONTEXT_DELTA):
                        continue
                    weight=rel/(1+4*abs(phases[k]-phases[l]))
                    totals[k][j]+=weight*alphas[l][q]
                    weights[k][j]+=weight
                    links+=1
    result=[row.copy() for row in alphas]
    changed=0
    voted=0
    for k,row in enumerate(result):
        for j,alpha in enumerate(row):
            if alpha is None or weights[k][j]<=0:
                continue
            voted+=1
            adjusted=fg.clamp((1-MIX)*alpha+MIX*totals[k][j]/weights[k][j])
            changed+=int(abs(adjusted-alpha)>1e-9)
            row[j]=adjusted
    return result,{"links":links,"voted_pixels":voted,"adjusted_alphas":changed}


def emit(inputs,alphas):
    return bytes(fg.code(old if alpha is None else old+(context-old)*alpha)
                 for (old,context,_,_),alpha in zip(inputs,alphas))


def generate(pair,model,start,end,factor,mode,*,reset=False):
    a,b,w,h,*_=pair
    if mode not in MODES or type(reset) is not bool:
        raise ValueError("Invalid MFG mode/reset")
    if (type(start) is not int or type(end) is not int or start<0
            or type(factor) is not int or factor not in FACTORS):
        raise ValueError("Invalid MFG metadata")
    # Reject invalid interval or discontinuity: no synthetic timestamps.
    if reset or end-start>fg.MAX_GAP_NS or end-start<factor:
        if end<=start:
            raise ValueError("Nonmonotonic source timestamps")
        return [(start,a),(end,b)],{"fallback":True,"reason":"reset" if reset else "gap"}
    ticks=schedule(start,end,factor)
    phases=[(t-start)/(end-start) for t in ticks[1:-1]]
    if a==b:
        return [(t,a) for t in ticks],{"fallback":False,"duplicate":True,"links":0,
                                     "voted_pixels":0,"adjusted_alphas":0}
    inputs=[repair.phase_inputs(pair,t) for t in phases]
    diagnostics={"fallback":False,"links":0,"voted_pixels":0,"adjusted_alphas":0}
    if mode=="baseline":
        alphas=[[None]*len(row) for row in inputs]
    else:
        alphas=independent_alphas(model,inputs)
        if mode=="joint":
            alphas,d=consensus(pair,phases,inputs,alphas)
            diagnostics.update(d)
    outputs=[emit(row,alpha) for row,alpha in zip(inputs,alphas)]
    for t,row,out in zip(phases,inputs,outputs):
        baseline=fg.render(pair,None,t,"splat")
        assert all(out[i]==baseline[i] for i,(_,_,x,_) in enumerate(row) if x is None)
        if mode=="baseline":
            assert out==baseline
    return list(zip(ticks,[a,*outputs,b])),diagnostics


def sequence_metrics(reference,candidate,ticks):
    if len(reference)!=len(candidate) or len(ticks)!=len(reference) or len(ticks)<2:
        raise ValueError("Mismatched sequences")
    interval=ticks[-1]-ticks[0]
    if interval<=0 or any(a>=b for a,b in zip(ticks,ticks[1:])):
        raise ValueError("Invalid sequence time")
    if any(len(x)!=len(reference[0]) for x in (*reference,*candidate)):
        raise ValueError("Mismatched frame dimensions")
    errors=[[float(p)-q for p,q in zip(c,r)] for r,c in zip(reference,candidate)]
    # Time-weighted integral of absolute first derivative error over a
    # normalized source-pair interval; includes both real-frame anchors.
    delta=sum(mean(abs(y-x) for x,y in zip(a,b))
              for a,b in zip(errors,errors[1:]))
    acceleration=[]
    for k in range(1,len(ticks)-1):
        before=(ticks[k]-ticks[k-1])/interval
        after=(ticks[k+1]-ticks[k])/interval
        acceleration.append(mean(abs(2*((z-y)/after-(y-x)/before)/(before+after))
                                 for x,y,z in zip(errors[k-1],errors[k],errors[k+1])))
    return {"temporal_variation_error":delta,
            "normalized_acceleration_mae":mean(acceleration) if acceleration else None}


def evaluate(model,out=None):
    repair.validate(model)
    w,h=48,32
    rows=[]
    for seed in range(SEED,SEED+9):
        name,frames=fg.dataset(seed,w,h)
        pair=fg.prepare(frames[0],frames[-1],w,h)
        rng=random.Random(seed)
        motion={"dx":rng.uniform(-3.8,3.8),"dy":rng.uniform(-3.2,3.2),
                "angle_radians":rng.uniform(-.16,.16)}
        for interval in INTERVALS:
            start=1_000_000_000
            end=start+interval
            for factor in FACTORS:
                ticks=schedule(start,end,factor)
                reference=[fg.render_scene(name,w,h,seed,motion,(t-start)/interval) for t in ticks]
                assert reference[0]==frames[0] and reference[-1]==frames[-1]
                for mode in MODES:
                    sequence,d=generate(pair,model,start,end,factor,mode)
                    assert [t for t,_ in sequence]==list(ticks)
                    output=[p for _,p in sequence]
                    assert output[0]==frames[0] and output[-1]==frames[-1]
                    metrics=[image_metrics(r,c) for r,c in zip(reference[1:-1],output[1:-1])]
                    row={"scene":name,"seed":seed,"interval_ns":interval,"factor":factor,
                         "mode":mode,"generated_frames":factor-1,"diagnostics":d,
                         "timestamps_ns":list(ticks),"mae":mean(m["mae"] for m in metrics),
                         "edge_mae":mean(edge_mae(r,c,w,h)
                                         for r,c in zip(reference[1:-1],output[1:-1])),
                         "sha256":[hashlib.sha256(p).hexdigest() for p in output]}
                    row.update(sequence_metrics(reference,output,ticks))
                    rows.append(row)
                    if out is not None:
                        prefix=out/name/str(seed)/str(interval)/str(factor)
                        for i,p in enumerate(output):
                            write_pgm(prefix/(mode+f"-{i}.pgm"),w,h,p)
                        if mode=="baseline":
                            for i,p in enumerate(reference):
                                write_pgm(prefix/f"reference-{i}.pgm",w,h,p)
    summaries=[]
    for factor in FACTORS:
        for mode in MODES:
            part=[r for r in rows if r["factor"]==factor and r["mode"]==mode]
            item={"factor":factor,"mode":mode,"count":len(part),
                  "generated_frames":sum(r["generated_frames"] for r in part)}
            for key in ("mae","edge_mae","temporal_variation_error","normalized_acceleration_mae"):
                item[key]=mean(r[key] for r in part)
            for key in ("links","voted_pixels","adjusted_alphas"):
                item[key]=sum(r["diagnostics"].get(key,0) for r in part)
            summaries.append(item)
    return {"schema":1,"intervals_ns":INTERVALS,"results":rows,"summaries":summaries}


def self_test():
    assert schedule(100,111,3)==(100,103,107,111)
    for factor in FACTORS:
        s=schedule(100,100+16_666_667,factor)
        assert s[0]==100 and s[-1]==100+16_666_667 and len(s)==factor+1
        assert max(b-a for a,b in zip(s,s[1:]))-min(b-a for a,b in zip(s,s[1:]))<=1
    # A deliberately constructed 1D trajectory. Source x=1 moves to x=3;
    # nearest phase samples at .25 and .75 are x=2 and x=3. Only these
    # repairable samples may exchange correction strength.
    w,h=5,1
    a=bytes([0,20,40,60,80])
    b=bytes([5,25,45,65,85])
    f=[(0,0,0.)]*w
    f[1]=(2,0,1.)
    r=[(0,0,0.)]*w
    fc=[0.,1.,0.,0.,0.]
    rc=[0.]*w
    pair=(a,b,w,h,f,r,fc,rc)
    trusted=(.2,.2,None,"trusted")
    candidate=(.1,.3,(.1,.3,.2,.2,0.,0.,0.,0.,0.,.5,.1,0.),"repairable")
    inputs=[[trusted]*w for _ in range(2)]
    inputs[0][2]=candidate
    inputs[1][3]=candidate
    alpha=[[None]*w for _ in range(2)]
    alpha[0][2]=.2
    alpha[1][3]=.8
    corrected,d=consensus(pair,[.25,.75],inputs,alpha)
    assert d=={"links":2,"voted_pixels":2,"adjusted_alphas":2}
    assert abs(corrected[0][2]-.5)<1e-12 and abs(corrected[1][3]-.5)<1e-12
    assert corrected[0][1] is None and alpha[0][2]==.2
    # No compatible track across sign reversal.
    inputs[1][3]=(.3,.1,candidate[2],"repairable")
    assert consensus(pair,[.25,.75],inputs,alpha)[0]==alpha
    # Single intermediate cannot use cross-phase smoothing.
    assert consensus(pair,[.25],inputs[:1],alpha[:1])[0]==alpha[:1]
    model=repair.initialize()
    for factor in FACTORS:
        seq,d=generate(pair,model,100,111,factor,"joint",reset=True)
        assert seq==[(100,a),(111,b)] and d["fallback"]
        seq,d=generate(pair,model,100,100+fg.MAX_GAP_NS+1,factor,"joint")
        assert len(seq)==2 and d["fallback"]
    same=fg.prepare(a,a,w,h)
    seq,d=generate(same,model,100,111,4,"joint")
    assert len(seq)==5 and all(p==a for _,p in seq)
    ref=[bytes([10]),bytes([20]),bytes([30])]
    assert sequence_metrics(ref,ref,[0,3,10])=={"temporal_variation_error":0.,"normalized_acceleration_mae":0.}
    bad=[ref[0],bytes([25]),ref[-1]]
    assert sequence_metrics(ref,bad,[0,3,10])["temporal_variation_error"]==10
    print("MotionFG joint MFG self-test passed: integer phases, trajectory votes, sign gate, immutable inputs, endpoint/reset/gap/duplicate and temporal metrics.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--model",type=Path)
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        if args.model is None:
            parser.error("--out requires the separately trained --model checkpoint")
        raw=args.model.read_bytes()
        if len(raw)>1_000_000:
            raise ValueError("Excessive model checkpoint size")
        model=json.loads(raw)
        repair.validate(model)
        args.out.mkdir(parents=True,exist_ok=True)
        report=evaluate(model,args.out)
        assert len(report["results"])==162
        assert sum(r["generated_frames"] for r in report["results"])==324
        report.update({"repair_model_sha256":hashlib.sha256(raw).hexdigest(),
                       "test_seeds":[SEED,SEED+8]})
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        for item in report["summaries"]:
            print("JOINT_MFG",json.dumps(item,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
