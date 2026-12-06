#!/usr/bin/env python3
"""Independent neural fusion FG reference: estimated motion, no oracle at inference.

The learned module selects a blend of motion-splatted endpoints. It is not
a full neural motion estimator, inpainting network, or NVIDIA implementation.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random
from statistics import mean

from motionfg_benchmark import (render_scene, image_metrics, edge_mae,
    temporal_pair_metrics, write_pgm)
from motionfg_rgb_temporal_aa import decode, encode

SCHEMA="motionfg-neural-fg-v1"
MAX_PIXELS=4096
MAX_GAP_NS=100_000_000
RADIUS=4
FEATURES=12
HIDDEN=16
EPOCHS=8
SEED=78221
PHASES=(.25,.5,.75)
MODES=("nearest","crossfade","splat","neural")
SCENES=("translation_subpixel","diagonal","rotation","scale","hud_over_motion",
        "transparent_particles","thin_foreground","occlusion_foreground","flash_with_motion")
# Separate procedural seeds and an established development benchmark family.
# Scene names and motion parameters are strictly dataset-renderer inputs.


def clamp(x,lo=0.,hi=1.):
    return min(hi,max(lo,x))


def validate_pair(a,b,w,h):
    if (type(w) is not int or type(h) is not int or w<1 or h<1
            or w*h>MAX_PIXELS or not isinstance(a,bytes) or not isinstance(b,bytes)
            or len(a)!=w*h or len(b)!=w*h):
        raise ValueError("Invalid FG frame pair")


def linear(v):
    return decode(v/255.,"sRGB")


def code(v):
    return round(clamp(encode(v,"sRGB"))*255)


LINEAR=tuple(linear(v) for v in range(256))


def match(a,b,w,h):
    """Integer dense SAD on fixed, valid source patch support.

    Border candidates must contain that same support. No target clipping
    or evaluation metadata. Confidence is heuristic, not probability.
    """
    field=[]
    for y in range(h):
        for x in range(w):
            support=[(i,j,a[(y+j)*w+x+i])
                     for j in range(max(-1,-y),min(1,h-1-y)+1)
                     for i in range(max(-1,-x),min(1,w-1-x)+1)]
            values=[v for _,_,v in support]
            avg=mean(values)
            variance=mean((v-avg)**2 for v in values)
            best=None
            second=math.inf
            for dy in range(-RADIUS,RADIUS+1):
                for dx in range(-RADIUS,RADIUS+1):
                    if any(not (0<=x+dx+i<w and 0<=y+dy+j<h)
                           for i,j,_ in support):
                        continue
                    cost=sum(abs(v-b[(y+dy+j)*w+x+dx+i]) for i,j,v in support)/len(support)
                    key=(cost,dx*dx+dy*dy,dx,dy)
                    if best is None or key<best:
                        if best is not None:
                            second=min(second,best[0])
                        best=key
                    else:
                        second=min(second,cost)
            cost,_,dx,dy=best
            margin=max(0.,second-cost) if math.isfinite(second) else 0.
            confidence=clamp(variance/256)*clamp(margin/12)*clamp(1-cost/48)
            field.append((dx,dy,confidence))
    return field


def consistency(field,other,w,h):
    result=[]
    for k,(dx,dy,c) in enumerate(field):
        y,x=divmod(k,w)
        px,py=x+dx,y+dy
        if not (0<=px<w and 0<=py<h):
            result.append(0.)
            continue
        bx,by,bc=other[py*w+px]
        result.append(c*bc/(1+(dx+bx)**2+(dy+by)**2))
    return result


def splat(pixels,field,reliability,w,h,t):
    n=w*h
    colors=[0.]*n
    weights=[0.]*n
    coverage=[0.]*n
    quality=[0.]*n
    for k,(dx,dy,_) in enumerate(field):
        y,x=divmod(k,w)
        u,v=x+t*dx,y+t*dy
        ix,iy=math.floor(u),math.floor(v)
        fx,fy=u-ix,v-iy
        for sx,sy,g in ((ix,iy,(1-fx)*(1-fy)),(ix+1,iy,fx*(1-fy)),
                        (ix,iy+1,(1-fx)*fy),(ix+1,iy+1,fx*fy)):
            if g<=0 or not (0<=sx<w and 0<=sy<h):
                continue
            j=sy*w+sx
            r=reliability[k]
            # Retain low-confidence coverage for ablation, mark it as low
            # quality. A soft collision rule, not true visibility ordering.
            weight=g*(.05+.95*r)
            colors[j]+=weight*LINEAR[pixels[k]]
            weights[j]+=weight
            coverage[j]+=g
            quality[j]+=g*r
    return [(colors[i]/weights[i],clamp(quality[i]/coverage[i]),coverage[i])
            if weights[i]>0 else (0.,0.,0.) for i in range(n)]


def prepare(a,b,w,h):
    validate_pair(a,b,w,h)
    f,r=match(a,b,w,h),match(b,a,w,h)
    return (a,b,w,h,f,r,consistency(f,r,w,h),consistency(r,f,w,h))


def phase_inputs(pair,t):
    a,b,w,h,f,r,fc,rc=pair
    sa=splat(a,f,fc,w,h,t)
    sb=splat(b,r,rc,w,h,1-t)
    result=[]
    for i,((va,ca,na),(vb,cb,nb)) in enumerate(zip(sa,sb)):
        fallback=LINEAR[(a if t<.5 else b)[i]]
        if na==0 or nb==0:
            fixed=va if na else vb if nb else fallback
            result.append((fixed,fixed,0.,None))
            continue
        wa,wb=(1-t)*(.05+.95*ca),t*(.05+.95*cb)
        prior=wb/(wa+wb)
        # 12 bounded features. Relative motion at original grid coordinate
        # is context, not an asserted flow vector in the intermediate frame.
        dx,dy,_=f[i]
        bx,by,_=r[i]
        features=(va,vb,abs(va-vb),ca,cb,min(na,4)/4,min(nb,4)/4,
                  t,prior,math.hypot(dx,dy)/(RADIUS*math.sqrt(2)),
                  math.hypot(bx,by)/(RADIUS*math.sqrt(2)),
                  abs(LINEAR[a[i]]-LINEAR[b[i]]))
        result.append((va,vb,prior,features))
    return result


def init_model():
    rng=random.Random(SEED)
    return {"schema":SCHEMA,"hidden":[[rng.uniform(-.2,.2) for _ in range(FEATURES)]
                                     for _ in range(HIDDEN)],
            "bias":[0.]*HIDDEN,"head":[0.]*HIDDEN,"offset":0.}


def validate_model(m):
    if not isinstance(m,dict) or m.get("schema")!=SCHEMA:
        raise ValueError("Invalid FG model schema")
    def vector(v,n):
        return isinstance(v,list) and len(v)==n and all(
            type(x) in (float,int) and math.isfinite(x) and abs(x)<=100 for x in v)
    if (not isinstance(m.get("hidden"),list) or len(m["hidden"])!=HIDDEN
            or not all(vector(r,FEATURES) for r in m["hidden"])
            or not vector(m.get("bias"),HIDDEN) or not vector(m.get("head"),HIDDEN)
            or not vector([m.get("offset")],1)):
        raise ValueError("Invalid FG model coefficients")


def forward(m,x,prior):
    h=[math.tanh(sum(a*b for a,b in zip(row,x))+bias)
       for row,bias in zip(m["hidden"],m["bias"])]
    # Zero-initialized head exactly reproduces the analytic prior.
    z=math.log(prior/(1-prior))+sum(a*b for a,b in zip(h,m["head"]))+m["offset"]
    p=1/(1+math.exp(-clamp(z,-30.,30.)))
    return h,p


def step(m,row,rate):
    va,vb,prior,x,target=row
    h,p=forward(m,x,prior)
    error=va+(vb-va)*p-target
    g=error*(vb-va)*p*(1-p)
    hidden_grad=[g*a*(1-v*v) for a,v in zip(m["head"],h)]
    for j,d in enumerate(hidden_grad):
        for k,v in enumerate(x):
            m["hidden"][j][k]-=rate*d*v
        m["bias"][j]-=rate*d
    for j,v in enumerate(h):
        m["head"][j]-=rate*g*v
    m["offset"]-=rate*g


def loss(m,rows):
    return mean((va+(vb-va)*forward(m,x,prior)[1]-target)**2
                for va,vb,prior,x,target in rows)


def render(pair,m,t,mode,*,gap_ns=16_000_000,reset=False,prepared=None):
    a,b,w,h,*_=pair
    if mode not in MODES or not math.isfinite(t) or not 0<=t<=1:
        raise ValueError("Invalid FG mode or phase")
    if type(gap_ns) is not int or type(reset) is not bool:
        raise ValueError("Invalid FG timing metadata")
    if t==0:
        return a
    if t==1 or reset or not 0<gap_ns<=MAX_GAP_NS:
        return b
    if a==b:
        return a
    if mode=="nearest":
        return a if t<.5 else b
    if mode=="crossfade":
        return bytes(code((1-t)*LINEAR[x]+t*LINEAR[y]) for x,y in zip(a,b))
    if mode=="neural":
        validate_model(m)
    inputs=phase_inputs(pair,t) if prepared is None else prepared
    return bytes(code(va+(vb-va)*(forward(m,x,prior)[1]
                                 if mode=="neural" and x is not None else prior))
                 for va,vb,prior,x in inputs)


def dataset(seed,w,h):
    rng=random.Random(seed)
    name=SCENES[seed%len(SCENES)]
    motion={"dx":rng.uniform(-3.8,3.8),"dy":rng.uniform(-3.2,3.2),
            "angle_radians":rng.uniform(-.16,.16)}
    # Scene metadata never passes to match, splat, features or neural render.
    frames=[render_scene(name,w,h,seed,motion,t) for t in (0.,*PHASES,1.)]
    return name,frames


def training_rows(seeds):
    rows=[]
    w,h=40,24
    for seed in seeds:
        _,frames=dataset(seed,w,h)
        pair=prepare(frames[0],frames[-1],w,h)
        for t,truth in zip(PHASES,frames[1:-1]):
            for i,(va,vb,prior,x) in enumerate(phase_inputs(pair,t)):
                if x is not None and abs(va-vb)>1e-4 and i%3==0:
                    rows.append((va,vb,prior,x,LINEAR[truth[i]]))
    return rows


def train():
    rows=training_rows(range(SEED,SEED+12))
    validation=training_rows(range(SEED+1000,SEED+1006))
    if not rows or not validation:
        raise ValueError("Empty FG train/validation")
    m=init_model()
    rng=random.Random(SEED+7)
    trace=[{"epoch":0,"train_mse":loss(m,rows),"validation_mse":loss(m,validation)}]
    order=list(range(len(rows)))
    for epoch in range(EPOCHS):
        rng.shuffle(order)
        for i in order:
            step(m,rows[i],.08/(1+.15*epoch))
        trace.append({"epoch":epoch+1,"train_mse":loss(m,rows),
                      "validation_mse":loss(m,validation)})
    validate_model(m)
    return m,trace,len(rows),len(validation)


def evaluate(m,out=None):
    w,h=48,32
    results=[]
    for seed in range(SEED+2000,SEED+2009):
        name,frames=dataset(seed,w,h)
        pair=prepare(frames[0],frames[-1],w,h)
        prev_truth=None
        previous={}
        for t,truth in zip(PHASES,frames[1:-1]):
            inputs=phase_inputs(pair,t)
            for mode in MODES:
                output=render(pair,m,t,mode,prepared=inputs)
                r={"scene":name,"seed":seed,"phase":t,"mode":mode,
                   "sha256":hashlib.sha256(output).hexdigest(),
                   **image_metrics(truth,output)}
                r["edge_mae"]=edge_mae(truth,output,w,h)
                if prev_truth is not None:
                    r.update(temporal_pair_metrics(prev_truth,truth,previous[mode],output))
                results.append(r)
                previous[mode]=output
                if out is not None:
                    prefix=out/name/str(seed)/str(t)
                    write_pgm(prefix/(mode+".pgm"),w,h,output)
            if out is not None:
                write_pgm(prefix/"reference.pgm",w,h,truth)
                write_pgm(prefix/"a.pgm",w,h,frames[0])
                write_pgm(prefix/"b.pgm",w,h,frames[-1])
            prev_truth=truth
    summaries=[]
    for mode in MODES:
        part=[r for r in results if r["mode"]==mode]
        row={"mode":mode,"count":len(part)}
        for key in ("mae","rmse","psnr_db","ssim_global","edge_mae","temporal_delta_mae"):
            values=[r[key] for r in part if r.get(key) is not None]
            row[key]=mean(values) if values else None
        summaries.append(row)
    return {"schema":1,"results":results,"summaries":summaries}


def serialize(m):
    validate_model(m)
    return (json.dumps(m,sort_keys=True,separators=(",",":"),allow_nan=False)+"\n").encode()


def self_test():
    m=init_model()
    w,h=8,6
    a=bytes((i*37+i*i*13)%256 for i in range(w*h))
    b=bytes(a[y*w+max(0,x-1)] for y in range(h) for x in range(w))
    pair=prepare(a,b,w,h)
    assert pair[4][3*w+3][:2]==(1,0)
    assert pair[5][3*w+4][:2]==(-1,0)
    assert render(pair,m,.25,"neural")==render(pair,m,.25,"splat")
    assert render(pair,m,0.,"neural")==a
    assert render(pair,m,1.,"neural")==b
    assert render(pair,m,.25,"neural",reset=True)==b
    assert render(pair,m,.25,"neural",gap_ns=MAX_GAP_NS+1)==b
    assert render(prepare(a,a,w,h),m,.5,"neural")==a
    row=(.1,.9,.5,(.3,)*FEATURES,.85)
    before=loss(m,[row])
    # Check finite differences across both layers after making the head nonzero.
    step(m,row,.1)
    import copy
    updated=copy.deepcopy(m)
    rate=.1
    step(updated,row,rate)
    for key,index in (("head",(3,)),("hidden",(2,4)),("bias",(2,))):
        original=m[key]
        changed=updated[key]
        if len(index)==2:
            original,changed=original[index[0]],changed[index[0]]
        j=index[-1]
        old=original[j]
        original[j]=old+1e-6
        plus=.5*loss(m,[row])
        original[j]=old-1e-6
        minus=.5*loss(m,[row])
        original[j]=old
        assert abs((plus-minus)/2e-6-(old-changed[j])/rate)<1e-8
    for _ in range(500):
        step(m,row,.1)
    assert loss(m,[row])<before*.05
    raw=serialize(m)
    assert serialize(json.loads(raw))==raw
    assert render(pair,m,.5,"neural")==render(pair,json.loads(raw),.5,"neural")
    print("MotionFG neural FG self-test passed: estimated motion signs, prior identity, endpoint/reset/gap/duplicate fallback, gradients, convergence and checkpoint.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        m,trace,n,nv=train()
        raw=serialize(m)
        (args.out/"model.json").write_bytes(raw)
        report=evaluate(json.loads(raw),args.out)
        assert len(report["results"])==108
        report.update({"model_sha256":hashlib.sha256(raw).hexdigest(),
                       "parameters":HIDDEN*(FEATURES+2)+1,
                       "training_trace":trace,"train_patches":n,"validation_patches":nv,
                       "train_seeds":[SEED,SEED+11],"validation_seeds":[SEED+1000,SEED+1005],
                       "test_seeds":[SEED+2000,SEED+2008]})
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        print("NEURAL_FG_TRAIN",json.dumps({"initial":trace[0],"final":trace[-1],
            "train_patches":n,"validation_patches":nv,"model_sha256":report["model_sha256"]},sort_keys=True))
        for row in report["summaries"]:
            print("NEURAL_FG",json.dumps(row,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
