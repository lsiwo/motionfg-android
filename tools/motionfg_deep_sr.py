#!/usr/bin/env python3
"""Independent deep residual SR reference. CPU, grayscale, 2x, no external weights."""
from __future__ import annotations

import argparse
import copy
import hashlib
import json
import math
from pathlib import Path
import random
from statistics import mean

from motionfg_benchmark import image_metrics, edge_mae, write_pgm
from motionfg_spatial_sr import (SCENES, DEGRADATIONS, scene, degrade, interpolate,
                                project_box, quantize, box_downsample)
from motionfg_neural_sr import training_image

SHAPES=((48,54),(32,48),(4,32))
PARAMETERS=sum(a*b for a,b in SHAPES)
MAX_PIXELS=65536
EPOCHS=10
SEED=26107
MODES=("bounded-projection","deep-residual","deep-projected")
SCHEMA="motionfg-deep-residual-sr-v1"


def initialize():
    rng=random.Random(SEED)
    weights=[]
    for layer,(n,m) in enumerate(SHAPES):
        limit=math.sqrt(6/(n+m))
        weights.append([[rng.uniform(-limit,limit) if layer<2 else 0.
                         for _ in range(m)] for _ in range(n)])
    return {"schema":SCHEMA,"scale":2,"weights":weights}


def validate(model):
    if (not isinstance(model,dict) or model.get("schema")!=SCHEMA
            or model.get("scale")!=2 or not isinstance(model.get("weights"),list)
            or len(model["weights"])!=len(SHAPES)):
        raise ValueError("Invalid deep SR model")
    for matrix,(n,m) in zip(model["weights"],SHAPES):
        if (not isinstance(matrix,list) or len(matrix)!=n
                or any(not isinstance(row,list) or len(row)!=m
                       or any(type(v) not in (int,float) or not math.isfinite(v)
                              or abs(v)>100 for v in row) for row in matrix)):
            raise ValueError("Invalid deep SR weights")


def serialize(model):
    validate(model)
    return (json.dumps(model,sort_keys=True,separators=(",",":"),allow_nan=False)+"\n").encode()


def base_image(low,w,h):
    return project_box(interpolate(low,w,h,2,"lanczos3"),low,w,h,2)


def block_indices(w,x,y):
    i=(2*y)*(2*w)+2*x
    return (i,i+1,i+2*w,i+2*w+1)


def features(low,base,w,h,x,y):
    center=low[y*w+x]
    result=[]
    # Shared 5x5 neighborhoods at two dilation rates; no image label.
    for dilation in (1,2):
        result.extend((low[min(h-1,max(0,y+j*dilation))*w+
                           min(w-1,max(0,x+i*dilation))]-center)/255.
                      for j in range(-2,3) for i in range(-2,3))
    result.extend((base[i]-center)/255. for i in block_indices(w,x,y))
    return result


def zero_mean(values):
    dc=sum(values)/len(values)
    return [v-dc for v in values]


def forward(model,x):
    a=x
    activations=[x]
    for layer,matrix in enumerate(model["weights"]):
        z=[sum(u*v for u,v in zip(row,a)) for row in matrix]
        a=[math.tanh(v) for v in z] if layer<2 else zero_mean(z)
        activations.append(a)
    return activations


def gradients(model,x,target):
    acts=forward(model,x)
    error=[a-b for a,b in zip(acts[-1],target)]
    delta=zero_mean(error)
    weights=model["weights"]
    result=[None]*len(weights)
    for layer in range(len(weights)-1,-1,-1):
        a=acts[layer]
        result[layer]=[[d*v for v in a] for d in delta]
        if layer:
            delta=[(1-v*v)*sum(d*row[j] for d,row in zip(delta,weights[layer]))
                   for j,v in enumerate(a)]
    return result,mean(e*e for e in error)


def step(model,x,target,rate):
    g,err=gradients(model,x,target)
    for mat,gm in zip(model["weights"],g):
        for row,gr in zip(mat,gm):
            for j,v in enumerate(gr):
                row[j]-=rate*v
    return err


def loss(model,rows):
    return mean(mean((a-b)**2 for a,b in zip(forward(model,x)[-1],target))
                for x,target in rows)


def training_rows(seeds,w=10,h=8):
    for seed in seeds:
        high=training_image(w*2,h*2,seed)
        for degradation in DEGRADATIONS:
            low=degrade(high,w*2,h*2,2,degradation)
            base=base_image(low,w,h)
            for y in range(h):
                for x in range(w):
                    idx=block_indices(w,x,y)
                    target=zero_mean([(high[i]-base[i])/255. for i in idx])
                    yield features(low,base,w,h,x,y),target


def train():
    rows=list(training_rows(range(SEED,SEED+24)))
    validation=list(training_rows(range(SEED+1000,SEED+1008)))
    model=initialize()
    rng=random.Random(SEED+7)
    order=list(range(len(rows)))
    trace=[{"epoch":0,"train_mse":loss(model,rows),"validation_mse":loss(model,validation)}]
    for epoch in range(EPOCHS):
        rng.shuffle(order)
        rate=.012/(1+.15*epoch)
        for i in order:
            step(model,*rows[i],rate)
        trace.append({"epoch":epoch+1,"train_mse":loss(model,rows),
                      "validation_mse":loss(model,validation)})
        if not all(math.isfinite(trace[-1][k]) for k in ("train_mse","validation_mse")):
            raise ValueError("Nonfinite training loss")
    validate(model)
    return model,trace


def infer(model,low,w,h,mode="deep-projected"):
    validate(model)
    if (mode not in MODES or type(w) is not int or type(h) is not int or w<1 or h<1
            or w*h*4>MAX_PIXELS or not isinstance(low,bytes) or len(low)!=w*h):
        raise ValueError("Invalid deep SR input")
    base=base_image(low,w,h)
    if mode=="bounded-projection":
        return quantize(base)
    output=base.copy()
    changed=False
    for y in range(h):
        for x in range(w):
            residual=forward(model,features(low,base,w,h,x,y))[-1]
            for i,v in zip(block_indices(w,x,y),residual):
                output[i]+=255*v
                changed=changed or v!=0.
    if mode=="deep-projected" and changed:
        output=project_box(output,low,w,h,2)
    return quantize(output)


def evaluate(model,out=None):
    w,h=24,18
    cases=[("development",name+"-"+str(v),scene(name,w*2,h*2,v))
           for name in SCENES for v in (0,1)]
    # Third seed range, never used in training or validation. Same procedural
    # generator family, larger geometry; NOT a real image generalization test.
    cases.extend(("unseen-seeds",str(seed),training_image(w*2,h*2,seed))
                 for seed in range(SEED+2000,SEED+2008))
    rows=[]
    for split,name,high in cases:
        for degradation in DEGRADATIONS:
            low=degrade(high,w*2,h*2,2,degradation)
            for mode in MODES:
                pred=infer(model,low,w,h,mode)
                r={"split":split,"scene":name,"degradation":degradation,"mode":mode,
                   "sha256":hashlib.sha256(pred).hexdigest(),**image_metrics(high,pred)}
                r["edge_mae"]=edge_mae(high,pred,w*2,h*2)
                r["observation_mae"]=image_metrics(low,box_downsample(pred,w*2,h*2,2))["mae"]
                rows.append(r)
                if out is not None:
                    prefix=out/split/name/degradation
                    write_pgm(prefix/(mode+".pgm"),w*2,h*2,pred)
            if out is not None:
                write_pgm(prefix/"reference.pgm",w*2,h*2,high)
                write_pgm(prefix/"input.pgm",w,h,low)
    summaries=[]
    for split in ("development","unseen-seeds"):
        for degradation in DEGRADATIONS:
            for mode in MODES:
                part=[r for r in rows if (r["split"],r["degradation"],r["mode"])==(split,degradation,mode)]
                item={"split":split,"degradation":degradation,"mode":mode,"count":len(part)}
                for key in ("mae","rmse","psnr_db","ssim_global","edge_mae","observation_mae"):
                    vals=[r[key] for r in part if r[key] is not None]
                    item[key]=mean(vals) if vals else None
                summaries.append(item)
    return {"schema":1,"results":rows,"summaries":summaries}


def self_test():
    model=initialize()
    low=bytes([0,44,150,255,90,120])
    assert infer(model,low,3,2)==infer(model,low,3,2,"bounded-projection")
    x=[math.sin(i*.7)*.4 for i in range(SHAPES[0][1])]
    target=[.15,-.12,.08,-.11]
    # First update turns the zero-initialized head into a nonzero head.
    step(model,x,target,.02)
    g,_=gradients(model,x,target)
    for layer,i,j in ((0,0,3),(1,4,5),(2,2,7)):
        row=model["weights"][layer][i]
        old=row[j]
        eps=1e-6
        row[j]=old+eps
        a=2*loss(model,[(x,target)])
        row[j]=old-eps
        b=2*loss(model,[(x,target)])
        row[j]=old
        assert abs((a-b)/(2*eps)-g[layer][i][j])<1e-8
    before=loss(model,[(x,target)])
    for _ in range(160):
        step(model,x,target,.02)
    assert loss(model,[(x,target)])<before*.05
    assert abs(sum(forward(model,x)[-1]))<1e-12
    assert infer(model,bytes([73])*6,3,2)==bytes([73])*24
    pred=infer(model,low,3,2)
    assert image_metrics(low,box_downsample(pred,6,4,2))["mae"]<=.5
    raw=serialize(model)
    assert serialize(json.loads(raw))==raw
    assert infer(json.loads(raw),low,3,2)==pred
    invalid=copy.deepcopy(model)
    invalid["weights"][2][0][0]=float("nan")
    try:
        validate(invalid)
    except ValueError:
        pass
    else:
        raise AssertionError("Invalid model accepted")
    print("MotionFG deep residual SR self-test passed: baseline identity, three-layer gradients, learning, flat/box consistency, checkpoint validation.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        model,trace=train()
        raw=serialize(model)
        (args.out/"model.json").write_bytes(raw)
        report=evaluate(json.loads(raw),args.out)
        assert len(report["results"])==120
        report.update({"parameters":PARAMETERS,"model_sha256":hashlib.sha256(raw).hexdigest(),
                       "training_trace":trace,"train_seeds":[SEED,SEED+23],
                       "validation_seeds":[SEED+1000,SEED+1007],
                       "test_seeds":[SEED+2000,SEED+2007]})
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        print("DEEP_SR_TRAIN",json.dumps({"initial":trace[0],"final":trace[-1],
                 "parameters":PARAMETERS,"model_sha256":report["model_sha256"]},sort_keys=True))
        for item in report["summaries"]:
            print("DEEP_SR",json.dumps(item,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
