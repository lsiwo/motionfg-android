#!/usr/bin/env python3
"""Independent FG coverage repair. Learned choice between baseline and context.

No oracle masks or motion are consumed. Insufficient coverage is a proxy
for missing data, not a proof of physical visibility.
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
from motionfg_benchmark import image_metrics, edge_mae, temporal_pair_metrics, write_pgm

SCHEMA="motionfg-fg-coverage-repair-v1"
SEED=91301
EPOCHS=8
MIN_SUPPORT=.08
MIN_COVERAGE=.5
RADIUS=3
MODES=("baseline","context","learned")


def initialize():
    model=fg.init_model()
    model["schema"]=SCHEMA
    return model


def validate(model):
    if not isinstance(model,dict) or model.get("schema")!=SCHEMA:
        raise ValueError("Invalid coverage repair model")
    fg.validate_model({**model,"schema":fg.SCHEMA})


def serialize(model):
    validate(model)
    return (json.dumps(model,sort_keys=True,separators=(",",":"),allow_nan=False)+"\n").encode()


def repair_inputs(a,b,w,h,t,sa,sb,base):
    """Derive trust and context from splat evidence, not ground truth.

    Read only original reliable neighbors, never recursively synthesized
    pixels. A hole without usable neighbors retains its baseline.
    """
    fg.validate_pair(a,b,w,h)
    n=w*h
    if len(sa)!=n or len(sb)!=n or len(base)!=n or not 0<t<1:
        raise ValueError("Invalid coverage evidence")
    quality=[max(ca*min(1.,na),cb*min(1.,nb))
             for (_,ca,na),(_,cb,nb) in zip(sa,sb)]
    trusted=[q>=MIN_SUPPORT and max(sa[i][2],sb[i][2])>=MIN_COVERAGE
             for i,q in enumerate(quality)]
    guide=[fg.LINEAR[v] for v in (a if t<.5 else b)]
    result=[]
    for i,old in enumerate(base):
        if trusted[i]:
            result.append((old,old,None,"trusted"))
            continue
        y,x=divmod(i,w)
        total=0.
        value=0.
        spread=0.
        neighbors=0
        for yy in range(max(0,y-RADIUS),min(h,y+RADIUS+1)):
            for xx in range(max(0,x-RADIUS),min(w,x+RADIUS+1)):
                j=yy*w+xx
                if not trusted[j]:
                    continue
                distance=(xx-x)**2+(yy-y)**2
                difference=abs(guide[i]-guide[j])
                if difference>.18:
                    continue
                weight=quality[j]/((1+distance)*(1+40*difference*difference))
                total+=weight
                value+=weight*base[j]
                spread+=weight*abs(base[j]-guide[i])
                neighbors+=1
        if total<=1e-12:
            result.append((old,old,None,"unsupported"))
            continue
        context=value/total
        va,ca,na=sa[i]
        vb,cb,nb=sb[i]
        features=(old,context,abs(old-context),guide[i],
                  abs(fg.LINEAR[a[i]]-fg.LINEAR[b[i]]),
                  ca,cb,min(1.,na),min(1.,nb),t,
                  min(1.,neighbors/16),spread/total)
        assert len(features)==fg.FEATURES
        result.append((old,context,features,"repairable"))
    return result


def phase_inputs(pair,t):
    a,b,w,h,f,r,fc,rc=pair
    sa=fg.splat(a,f,fc,w,h,t)
    sb=fg.splat(b,r,rc,w,h,1-t)
    # Match the original analytic splat's exact code-space output.
    source=fg.render(pair,None,t,"splat")
    return repair_inputs(a,b,w,h,t,sa,sb,[fg.LINEAR[v] for v in source])


def render(pair,model,t,mode,*,gap_ns=16_000_000,reset=False,prepared=None):
    if mode not in MODES or not math.isfinite(t) or not 0<=t<=1:
        raise ValueError("Invalid repair phase/mode")
    a,b,w,h,*_=pair
    if type(gap_ns) is not int or type(reset) is not bool:
        raise ValueError("Invalid timing metadata")
    if t==0:
        return a
    if t==1 or reset or not 0<gap_ns<=fg.MAX_GAP_NS:
        return b
    if a==b:
        return a
    if mode=="learned":
        validate(model)
    inputs=phase_inputs(pair,t) if prepared is None else prepared
    result=[]
    for old,context,x,_ in inputs:
        if mode=="baseline" or x is None:
            v=old
        else:
            alpha=.5 if mode=="context" else fg.forward(model,x,.5)[1]
            v=old+(context-old)*alpha
        result.append(fg.code(v))
    return bytes(result)


def training_rows(seeds):
    rows=[]
    for seed in seeds:
        w,h=40,24
        _,frames=fg.dataset(seed,w,h)
        pair=fg.prepare(frames[0],frames[-1],w,h)
        for t,truth in zip(fg.PHASES,frames[1:-1]):
            for i,(old,context,x,_) in enumerate(phase_inputs(pair,t)):
                if x is not None and abs(old-context)>1e-4:
                    rows.append((old,context,.5,x,fg.LINEAR[truth[i]]))
    return rows


def train():
    rows=training_rows(range(SEED,SEED+9))
    val=training_rows(range(SEED+1000,SEED+1006))
    if not rows or not val:
        raise ValueError("No repairable training/validation pixels")
    model=initialize()
    rng=random.Random(SEED+5)
    order=list(range(len(rows)))
    trace=[{"epoch":0,"train_mse":fg.loss(model,rows),"validation_mse":fg.loss(model,val)}]
    for epoch in range(EPOCHS):
        rng.shuffle(order)
        for i in order:
            fg.step(model,rows[i],.08/(1+.15*epoch))
        trace.append({"epoch":epoch+1,"train_mse":fg.loss(model,rows),
                      "validation_mse":fg.loss(model,val)})
    validate(model)
    return model,trace,len(rows),len(val)


def evaluate(model,out=None):
    w,h=48,32
    rows=[]
    # Fresh seed range, not used in prior FG or this model's training.
    for seed in range(SEED+2000,SEED+2009):
        name,frames=fg.dataset(seed,w,h)
        pair=fg.prepare(frames[0],frames[-1],w,h)
        # Reuse the same endpoint motion for all fractional phases.
        # 2x/3x/4x phase schedules; overlapping .5 is counted only once.
        phases=(.25,1/3,.5,2/3,.75)
        rng=random.Random(seed)
        motion={"dx":rng.uniform(-3.8,3.8),"dy":rng.uniform(-3.2,3.2),
                "angle_radians":rng.uniform(-.16,.16)}
        previous={}
        prev_truth=None
        for t in phases:
            truth=fg.render_scene(name,w,h,seed,motion,t)
            inputs=phase_inputs(pair,t)
            mask=[i for i,(_,_,_,status) in enumerate(inputs) if status!="trusted"]
            repairable=[i for i,(_,_,x,_) in enumerate(inputs) if x is not None]
            baseline=fg.render(pair,None,t,"splat")
            assert render(pair,model,t,"baseline",prepared=inputs)==baseline
            for mode in MODES:
                output=render(pair,model,t,mode,prepared=inputs)
                assert all(output[i]==baseline[i] for i,(_,_,x,_) in enumerate(inputs) if x is None)
                row={"scene":name,"seed":seed,"phase":t,"mode":mode,
                     "sha256":hashlib.sha256(output).hexdigest(),
                     "low_support_pixels":len(mask),"repairable_pixels":len(repairable),
                     "changed_pixels":sum(a!=b for a,b in zip(output,baseline)),
                     "low_support_mae":mean(abs(output[i]-truth[i]) for i in mask) if mask else None,
                     "repairable_mae":mean(abs(output[i]-truth[i]) for i in repairable) if repairable else None,
                     **image_metrics(truth,output)}
                row["edge_mae"]=edge_mae(truth,output,w,h)
                if prev_truth is not None:
                    row.update(temporal_pair_metrics(prev_truth,truth,previous[mode],output))
                rows.append(row)
                previous[mode]=output
                if out is not None:
                    prefix=out/name/str(seed)/str(t)
                    write_pgm(prefix/(mode+".pgm"),w,h,output)
            if out is not None:
                write_pgm(prefix/"reference.pgm",w,h,truth)
                write_pgm(prefix/"low_support.pgm",w,h,bytes(0 if s=="trusted" else 255 for _,_,_,s in inputs))
                write_pgm(prefix/"repairable.pgm",w,h,bytes(255 if x is not None else 0 for _,_,x,_ in inputs))
                write_pgm(prefix/"a.pgm",w,h,frames[0])
                write_pgm(prefix/"b.pgm",w,h,frames[-1])
            prev_truth=truth
    summaries=[]
    for mode in MODES:
        part=[r for r in rows if r["mode"]==mode]
        item={"mode":mode,"count":len(part)}
        for key in ("mae","rmse","psnr_db","ssim_global","edge_mae","temporal_delta_mae"):
            vals=[r[key] for r in part if r.get(key) is not None]
            item[key]=mean(vals) if vals else None
        for label in ("low_support","repairable"):
            n=sum(r[label+"_pixels"] for r in part)
            item[label+"_pixels"]=n
            item[label+"_mae"]=sum(r[label+"_pixels"]*r[label+"_mae"] for r in part
                                   if r[label+"_mae"] is not None)/n if n else None
        item["changed_pixels"]=sum(r["changed_pixels"] for r in part)
        summaries.append(item)
    return {"schema":1,"results":rows,"summaries":summaries}


def self_test():
    w,h=5,5
    n=w*h
    a=b=bytes([100])*n
    value=fg.LINEAR[100]
    sa=[(value,1.,1.)]*n
    sb=sa.copy()
    base=[value]*n
    center=12
    sa[center]=sb[center]=(0.,0.,0.)
    base[center]=0.
    inputs=repair_inputs(a,b,w,h,.5,sa,sb,base)
    assert inputs[center][3]=="repairable"
    assert abs(inputs[center][1]-value)<1e-12
    assert all(r[2] is None for i,r in enumerate(inputs) if i!=center)
    empty=[(0.,0.,0.)]*n
    assert all(r[3]=="unsupported" and r[2] is None
               for r in repair_inputs(a,b,w,h,.5,empty,empty,base))
    # Strong endpoint edge must not draw context from the other side.
    edge=bytearray(a)
    edge[center]=255
    assert repair_inputs(bytes(edge),bytes(edge),w,h,.5,sa,sb,base)[center][3]=="unsupported"
    m=initialize()
    x=inputs[center][2]
    row=(0.,value,.5,x,value*.9)
    before=fg.loss(m,[row])
    for _ in range(300):
        fg.step(m,row,.2)
    assert fg.loss(m,[row])<before
    pair=fg.prepare(a,bytes([110])*n,w,h)
    assert render(pair,m,.5,"learned",reset=True)==bytes([110])*n
    assert render(pair,m,.5,"learned",gap_ns=fg.MAX_GAP_NS+1)==bytes([110])*n
    assert render(pair,m,0.,"learned")==a
    assert render(pair,m,1.,"learned")==bytes([110])*n
    assert serialize(json.loads(serialize(m)))==serialize(m)
    print("MotionFG FG coverage repair self-test passed: local hole, trusted preservation, no-support/edge fallback, learning, timing and checkpoint.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        model,trace,n,nv=train()
        raw=serialize(model)
        (args.out/"model.json").write_bytes(raw)
        report=evaluate(json.loads(raw),args.out)
        assert len(report["results"])==135
        report.update({"model_sha256":hashlib.sha256(raw).hexdigest(),
                       "parameters":fg.HIDDEN*(fg.FEATURES+2)+1,
                       "training_trace":trace,"train_pixels":n,"validation_pixels":nv,
                       "train_seeds":[SEED,SEED+8],"validation_seeds":[SEED+1000,SEED+1005],
                       "test_seeds":[SEED+2000,SEED+2008]})
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        print("FG_REPAIR_TRAIN",json.dumps({"initial":trace[0],"final":trace[-1],
              "train_pixels":n,"validation_pixels":nv,"model_sha256":report["model_sha256"]},sort_keys=True))
        for item in report["summaries"]:
            print("FG_REPAIR",json.dumps(item,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
