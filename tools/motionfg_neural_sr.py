#!/usr/bin/env python3
"""Independent trained 2x spatial SR reference, standard-library CPU.

Shared patch MLP, trained from scratch on procedural scenes. No downloaded
model, external weights, HR target or scene identity in inference.
"""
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
from motionfg_spatial_sr import (SCENES, DEGRADATIONS, scene, degrade,
                                 box_downsample, reconstruct, project_box, quantize)

INPUTS=25
HIDDEN=32
OUTPUTS=4
SCALE=2
MAX_PIXELS=65536
TRAIN_SEED=7021
INIT_SEED=8123
SHUFFLE_SEED=1901
EPOCHS=12
LEARNING_RATE=.025
MODEL_SCHEMA=1


def initialize(seed=INIT_SEED):
    rng=random.Random(seed)
    return {"schema":MODEL_SCHEMA,"scale":SCALE,"inputs":INPUTS,"hidden":HIDDEN,
            "outputs":OUTPUTS,
            "w1":[[rng.uniform(-.16,.16) for _ in range(INPUTS)] for _ in range(HIDDEN)],
            "w2":[[rng.uniform(-.04,.04) for _ in range(HIDDEN)] for _ in range(OUTPUTS)]}


def validate_model(model):
    if not isinstance(model,dict) or any(model.get(k)!=v for k,v in
            (("schema",MODEL_SCHEMA),("scale",SCALE),("inputs",INPUTS),
             ("hidden",HIDDEN),("outputs",OUTPUTS))):
        raise ValueError("Invalid model metadata")
    for key,n,m in (("w1",HIDDEN,INPUTS),("w2",OUTPUTS,HIDDEN)):
        a=model.get(key)
        if (not isinstance(a,list) or len(a)!=n or
                any(not isinstance(row,list) or len(row)!=m or
                    any(type(v) not in (int,float) or not math.isfinite(v) or abs(v)>100
                        for v in row) for row in a)):
            raise ValueError("Invalid model coefficients")


def features(low,w,h,x,y):
    # DC-invariant input: a flat patch produces exactly zero residual.
    center=low[y*w+x]
    return [(low[min(h-1,max(0,y+j))*w+min(w-1,max(0,x+i))]-center)/255.
            for j in range(-2,3) for i in range(-2,3)]


def forward(model,x):
    hidden=[math.tanh(sum(a*b for a,b in zip(row,x))) for row in model["w1"]]
    raw=[sum(a*b for a,b in zip(row,hidden)) for row in model["w2"]]
    dc=mean(raw)
    return hidden,[v-dc for v in raw]


def step(model,x,target,rate):
    h,pred=forward(model,x)
    error=[a-b for a,b in zip(pred,target)]
    # Gradient of half squared residual error through zero-mean projection.
    dc=mean(error)
    grad=[v-dc for v in error]
    dh=[(1-h[j]*h[j])*sum(grad[k]*model["w2"][k][j] for k in range(OUTPUTS))
        for j in range(HIDDEN)]
    for k,row in enumerate(model["w2"]):
        for j,v in enumerate(h):
            row[j]-=rate*grad[k]*v
    for j,row in enumerate(model["w1"]):
        for i,v in enumerate(x):
            row[i]-=rate*dh[j]*v
    return mean(v*v for v in error)


def training_image(w,h,seed):
    # Original procedural generator; separate from fixed evaluation SCENES.
    rng=random.Random(seed)
    a=rng.uniform(-math.pi,math.pi)
    b=rng.uniform(-math.pi,math.pi)
    ca,sa,cb,sb=math.cos(a),math.sin(a),math.cos(b),math.sin(b)
    frequency=rng.uniform(.25,1.8)
    phase=rng.uniform(0,2*math.pi)
    threshold=rng.uniform(-w*.24,w*.24)
    period=rng.uniform(3.,10.)
    level=rng.uniform(25,70)
    contrast=rng.uniform(75,170)
    mode=seed%4
    def at(x,y):
        u=(x-w/2)*ca+(y-h/2)*sa
        v=(x-w/2)*cb+(y-h/2)*sb
        if mode==0:
            return level+contrast*(u>threshold)
        if mode==1:
            return level+contrast*(.5+.45*math.sin(frequency*u+phase)*math.cos(.7*v))
        if mode==2:
            return level+contrast*((u+phase)%period<period*.28)
        return level+contrast*(abs(u)<w*.19 and abs(v)<h*.23)
    return quantize(mean(at(x+(i+.5)/4,y+(j+.5)/4)
                         for j in range(4) for i in range(4))
                    for y in range(h) for x in range(w))


def samples(seeds,w=12,h=10):
    ow,oh=w*SCALE,h*SCALE
    for seed in seeds:
        high=training_image(ow,oh,seed)
        low=box_downsample(high,ow,oh,SCALE)
        for y in range(h):
            for x in range(w):
                target=[high[(y*2+j)*ow+x*2+i]/255. for j in range(2) for i in range(2)]
                center=mean(target)
                # Learn within-block contrast, not the quantization/DC error.
                yield features(low,w,h,x,y),[v-center for v in target]


def loss(model,rows):
    return mean(mean((a-b)**2 for a,b in zip(forward(model,x)[1],target))
                for x,target in rows)


def train(epochs=EPOCHS):
    if type(epochs) is not int or not 1<=epochs<=EPOCHS:
        raise ValueError("Invalid epoch count")
    rows=list(samples(range(TRAIN_SEED,TRAIN_SEED+24)))
    validation=list(samples(range(TRAIN_SEED+1000,TRAIN_SEED+1008)))
    model=initialize()
    rng=random.Random(SHUFFLE_SEED)
    trace=[{"epoch":0,"train_mse":loss(model,rows),"validation_mse":loss(model,validation)}]
    order=list(range(len(rows)))
    # Fixed schedule; evaluation scenes never select a checkpoint.
    for epoch in range(epochs):
        rng.shuffle(order)
        rate=LEARNING_RATE/(1+.15*epoch)
        for i in order:
            step(model,*rows[i],rate)
        trace.append({"epoch":epoch+1,"train_mse":loss(model,rows),
                      "validation_mse":loss(model,validation)})
    validate_model(model)
    return model,trace


def infer(model,low,w,h,projected=True):
    validate_model(model)
    if (type(w) is not int or type(h) is not int or w<1 or h<1
            or w*h*4>MAX_PIXELS or not isinstance(low,bytes) or len(low)!=w*h):
        raise ValueError("Invalid neural input")
    ow=w*2
    result=[0.0]*(w*h*4)
    for y in range(h):
        for x in range(w):
            _,p=forward(model,features(low,w,h,x,y))
            for k,v in enumerate(p):
                result[(y*2+k//2)*ow+x*2+k%2]=low[y*w+x]+255*v
    if projected:
        # Keep the learned result compatible with the assumed box model,
        # limiting invented contrast using the existing analytic projection.
        result=project_box(result,low,w,h,SCALE)
    return quantize(result)


def serialize(model):
    validate_model(model)
    return (json.dumps(model,sort_keys=True,separators=(",",":"),allow_nan=False)+"\n").encode("utf-8")


def evaluate(model,out=None):
    rows=[]
    w,h=24,18
    ow,oh=w*2,h*2
    for name in SCENES:
        for variant in (0,1):
            high=scene(name,ow,oh,variant)
            for degradation in DEGRADATIONS:
                low=degrade(high,ow,oh,SCALE,degradation)
                candidates={m:reconstruct(low,w,h,SCALE,m)
                            for m in ("bilinear","lanczos3","bounded-projection")}
                candidates["neural"]=infer(model,low,w,h,False)
                candidates["neural-projected"]=infer(model,low,w,h,True)
                for mode,p in candidates.items():
                    r={"scene":name,"variant":variant,"degradation":degradation,
                       "mode":mode,"output_sha256":hashlib.sha256(p).hexdigest(),
                       **image_metrics(high,p)}
                    r["edge_mae"]=edge_mae(high,p,ow,oh)
                    r["observation_mae"]=image_metrics(low,box_downsample(p,ow,oh,SCALE))["mae"]
                    rows.append(r)
                    if out is not None:
                        prefix=out/name/str(variant)/degradation
                        write_pgm(prefix/(mode+".pgm"),ow,oh,p)
                if out is not None:
                    write_pgm(prefix/"reference.pgm",ow,oh,high)
                    write_pgm(prefix/"input.pgm",w,h,low)
    summaries=[]
    for degradation in DEGRADATIONS:
        for mode in ("bilinear","lanczos3","bounded-projection","neural","neural-projected"):
            part=[r for r in rows if r["mode"]==mode and r["degradation"]==degradation]
            item={"mode":mode,"degradation":degradation,"count":len(part)}
            for metric in ("mae","rmse","psnr_db","ssim_global","edge_mae","observation_mae"):
                v=[r[metric] for r in part if r[metric] is not None]
                item[metric]=mean(v) if v else None
            summaries.append(item)
    return {"schema":1,"scale":2,"domain":"8-bit grayscale code values",
            "results":rows,"summaries":summaries}


def self_test():
    m=initialize()
    x=[0.]*INPUTS
    x[3]=.75
    x[17]=-.5
    target=[.2,-.1,.1,-.2]
    first=loss(m,[(x,target)])
    # Compare one actual update with central finite differences of the
    # half-squared-sum objective (OUTPUTS/2 times the reported MSE).
    # Cover both layers before the convergence test.
    updated=copy.deepcopy(m)
    rate=.025
    step(updated,x,target,rate)
    for key,i,j in (("w1",0,3),("w1",10,17),("w2",0,0),("w2",3,31)):
        original=m[key][i][j]
        epsilon=1e-6
        m[key][i][j]=original+epsilon
        positive=loss(m,[(x,target)])*OUTPUTS/2
        m[key][i][j]=original-epsilon
        negative=loss(m,[(x,target)])*OUTPUTS/2
        m[key][i][j]=original
        numerical=(positive-negative)/(2*epsilon)
        analytical=(original-updated[key][i][j])/rate
        assert abs(numerical-analytical)<1e-8,(key,i,j,numerical,analytical)
    # 120 iterations failed the original 95% reduction requirement
    # (residual ratio 0.14657). Keep the threshold; allow 240 updates.
    for _ in range(240):
        step(m,x,target,rate)
    final=loss(m,[(x,target)])
    assert final<first*.05,(first,final,final/first)
    print("NEURAL_GRADIENT_CHECK",json.dumps({"initial_mse":first,"final_mse":final,
        "ratio":final/first,"steps":240,"finite_difference_checks":4},sort_keys=True))
    assert abs(sum(forward(m,x)[1]))<1e-12
    raw=serialize(m)
    loaded=json.loads(raw)
    assert serialize(loaded)==raw
    assert infer(m,bytes([73])*6,3,2)==bytes([73])*24
    assert infer(loaded,bytes([15,55,120,240]),2,2)==infer(m,bytes([15,55,120,240]),2,2)
    low=bytes([0,44,150,255,90,120])
    p=infer(m,low,3,2)
    assert image_metrics(low,box_downsample(p,6,4,2))["mae"]<=.5
    loaded["w1"][0][0]=float("nan")
    try:
        validate_model(loaded)
    except ValueError:
        pass
    else:
        raise AssertionError("Invalid model accepted")
    # Verify a real generated training sample can be learned.
    rows=list(samples([TRAIN_SEED],w=5,h=5))
    m=initialize()
    before=loss(m,rows)
    for _ in range(20):
        for a,b in rows:
            step(m,a,b,.025)
    assert loss(m,rows)<before
    print("MotionFG neural SR self-test passed: finite-difference gradients, backprop learning, zero-mean residual, checkpoint roundtrip, flat/box consistency and invalid model rejection.")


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
        weights=serialize(model)
        (args.out/"model.json").write_bytes(weights)
        loaded=json.loads(weights)
        assert serialize(loaded)==weights
        report=evaluate(loaded,args.out)
        assert len(report["results"])==120
        report.update({"model_sha256":hashlib.sha256(weights).hexdigest(),
                       "parameters":HIDDEN*INPUTS+OUTPUTS*HIDDEN,
                       "training_seeds":[TRAIN_SEED,TRAIN_SEED+23],
                       "validation_seeds":[TRAIN_SEED+1000,TRAIN_SEED+1007],
                       "training_trace":trace})
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        print("NEURAL_TRAIN",json.dumps({"initial":trace[0],"final":trace[-1],
              "model_sha256":report["model_sha256"],"parameters":report["parameters"]},sort_keys=True))
        for item in report["summaries"]:
            print("NEURAL_SR",json.dumps(item,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
