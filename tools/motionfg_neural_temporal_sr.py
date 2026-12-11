#!/usr/bin/env python3
"""Independent neural residual refinement of registered temporal SR.

Grayscale, 2x, synthetic known shifts. No HR target, true mask, or scene
identity enters inference. Reuses the independently written deep MLP math.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random
from statistics import mean

import motionfg_deep_sr as deep
from motionfg_neural_sr import training_image
from motionfg_spatial_sr import SCENES, scene, reconstruct, box_downsample, quantize
from motionfg_temporal_sr import (Observation, solve, observation_rows, objective,
    make_history, ANCHOR_WEIGHT, MAX_HISTORY)
from motionfg_benchmark import image_metrics, edge_mae, write_pgm

SCHEMA="motionfg-neural-temporal-sr-v1"
SEED=49271
EPOCHS=8
SCALE=2
CONDITIONS=("registered","local_occlusion","wrong_registration","reset")
MODES=("spatial","temporal","neural","neural-guarded")


def initialize():
    model=deep.initialize()
    model["schema"]=SCHEMA
    return model


def validate(model):
    if not isinstance(model,dict) or model.get("schema")!=SCHEMA:
        raise ValueError("Invalid temporal neural checkpoint")
    deep.validate({**model,"schema":deep.SCHEMA})


def serialize(model):
    validate(model)
    return (json.dumps(model,sort_keys=True,separators=(",",":"),allow_nan=False)+"\n").encode()


def prepare(current,history,w,h):
    # Existing solver owns geometry, time, history and observation validation.
    base,diag=solve(current,history,w,h,SCALE,local_guard=True)
    spatial=reconstruct(current.pixels,w,h,SCALE,"bounded-projection")
    rows,accepted,reasons,local=observation_rows(current,history,w,h,SCALE,
                                                 list(map(float,spatial)),True)
    if len(accepted)!=diag["accepted_history"]:
        raise AssertionError("Inconsistent observation contract")
    residual=[0.]*len(base)
    count=[0]*len(base)
    for indices,target,weight in rows:
        if weight==ANCHOR_WEIGHT:
            continue
        error=target-mean(base[i] for i in indices)
        for i in indices:
            residual[i]+=error
            count[i]+=1
    residual=[v/n if n else 0. for v,n in zip(residual,count)]
    return spatial,base,rows,residual,count,diag


def features(current,prepared,w,h,x,y):
    spatial,base,_,residual,count,diag=prepared
    center=current.pixels[y*w+x]
    idx=deep.block_indices(w,x,y)
    ow,oh=w*2,h*2
    lr=[(current.pixels[min(h-1,max(0,y+j))*w+min(w-1,max(0,x+i))]-center)/255.
        for j in range(-2,3) for i in range(-2,3)]
    temporal=[(base[min(oh-1,max(0,2*y+j))*ow+min(ow-1,max(0,2*x+i))]-center)/255.
              for j in range(-1,3) for i in range(-1,3)]
    # Do not synthesize details in constant, fully agreeing neighborhoods.
    local_signal=lr+temporal+[residual[i]/255. for i in idx]
    if not any(local_signal) or not any(count[i] for i in idx):
        return None
    result=(local_signal+[count[i]/MAX_HISTORY for i in idx]
            +[(base[i]-spatial[i])/255. for i in idx]
            +[diag["accepted_history"]/MAX_HISTORY])
    assert len(result)==deep.SHAPES[0][1]
    return result


def refine(model,current,prepared,w,h,mode):
    validate(model)
    if mode not in MODES:
        raise ValueError("Unknown temporal neural mode")
    spatial,base,rows,_,_,diag=prepared
    if mode=="spatial":
        return spatial,{"alpha":0.}
    if mode=="temporal" or not diag["accepted_history"]:
        return base,{"alpha":0.}
    correction=[0.]*len(base)
    for y in range(h):
        for x in range(w):
            f=features(current,prepared,w,h,x,y)
            if f is None:
                continue
            for i,v in zip(deep.block_indices(w,x,y),deep.forward(model,f)[-1]):
                correction[i]=255*v
    base_cost=objective(base,spatial,rows,4)
    for alpha in ((1.,.5,.25,.125) if mode=="neural-guarded" else (1.,)):
        output=quantize(v+alpha*d for v,d in zip(base,correction))
        cost=objective(output,spatial,rows,4)
        if mode=="neural" or cost<=base_cost+1e-8:
            return output,{"alpha":alpha if output!=base else 0.,
                           "base_objective":base_cost,"output_objective":cost}
    return base,{"alpha":0.,"base_objective":base_cost,"output_objective":base_cost}


def input_case(high,w,h,condition):
    current=Observation(box_downsample(high,w*2,h*2,SCALE),300_000_000,2)
    history=make_history(high,w,h,SCALE,current.epoch,current.timestamp_ns,condition)
    return current,prepare(current,history,w,h)


def training_rows(seeds,w=8,h=6):
    for seed in seeds:
        high=training_image(w*2,h*2,seed)
        for condition in ("registered","local_occlusion","wrong_registration"):
            current,prepared=input_case(high,w,h,condition)
            base=prepared[1]
            for y in range(h):
                for x in range(w):
                    f=features(current,prepared,w,h,x,y)
                    if f is not None:
                        target=deep.zero_mean([(high[i]-base[i])/255.
                                               for i in deep.block_indices(w,x,y)])
                        yield f,target


def train():
    rows=list(training_rows(range(SEED,SEED+16)))
    validation=list(training_rows(range(SEED+1000,SEED+1006)))
    if not rows or not validation:
        raise ValueError("No valid training/validation observations")
    model=initialize()
    rng=random.Random(SEED+9)
    order=list(range(len(rows)))
    trace=[{"epoch":0,"train_mse":deep.loss(model,rows),
            "validation_mse":deep.loss(model,validation)}]
    for epoch in range(EPOCHS):
        rng.shuffle(order)
        for i in order:
            deep.step(model,*rows[i],.01/(1+.15*epoch))
        trace.append({"epoch":epoch+1,"train_mse":deep.loss(model,rows),
                      "validation_mse":deep.loss(model,validation)})
        if not all(math.isfinite(trace[-1][k]) for k in ("train_mse","validation_mse")):
            raise ValueError("Nonfinite loss")
    validate(model)
    return model,trace,len(rows),len(validation)


def evaluate(model,out=None):
    w,h=16,12
    cases=[("development",name+"-"+str(v),scene(name,w*2,h*2,v))
           for name in SCENES for v in (0,1)]
    cases.extend(("unseen-seeds",str(seed),training_image(w*2,h*2,seed))
                 for seed in range(SEED+2000,SEED+2008))
    results=[]
    for split,name,high in cases:
        for condition in CONDITIONS:
            current,prepared=input_case(high,w,h,condition)
            for mode in MODES:
                output,d=refine(model,current,prepared,w,h,mode)
                if condition=="reset":
                    assert output==prepared[0]==prepared[1]
                if mode=="neural-guarded" and "output_objective" in d:
                    assert d["output_objective"]<=d["base_objective"]+1e-8
                row={"split":split,"scene":name,"condition":condition,"mode":mode,
                     "diagnostics":d,"accepted_history":prepared[-1]["accepted_history"],
                     "sha256":hashlib.sha256(output).hexdigest(),**image_metrics(high,output)}
                row["edge_mae"]=edge_mae(high,output,w*2,h*2)
                row["observation_mae"]=image_metrics(current.pixels,
                    box_downsample(output,w*2,h*2,2))["mae"]
                results.append(row)
                if out is not None:
                    prefix=out/split/name/condition
                    write_pgm(prefix/(mode+".pgm"),w*2,h*2,output)
            if out is not None:
                write_pgm(prefix/"reference.pgm",w*2,h*2,high)
                write_pgm(prefix/"current.pgm",w,h,current.pixels)
    summaries=[]
    for split in ("development","unseen-seeds"):
        for condition in CONDITIONS:
            for mode in MODES:
                part=[r for r in results if (r["split"],r["condition"],r["mode"])==(split,condition,mode)]
                item={"split":split,"condition":condition,"mode":mode,"count":len(part),
                      "changed_count":sum(r["diagnostics"]["alpha"]>0 for r in part)}
                for key in ("mae","rmse","psnr_db","ssim_global","edge_mae","observation_mae"):
                    v=[r[key] for r in part if r[key] is not None]
                    item[key]=mean(v) if v else None
                summaries.append(item)
    return {"schema":1,"results":results,"summaries":summaries}


def self_test():
    model=initialize()
    w,h=8,6
    high=scene("fine_lines",w*2,h*2,1)
    current,prepared=input_case(high,w,h,"registered")
    assert prepared[-1]["accepted_history"]>0
    assert refine(model,current,prepared,w,h,"neural")[0]==prepared[1]
    # Exercise nonzero learned weights and the objective guard.
    rows=list(training_rows([SEED],w,h))
    assert rows
    for _ in range(3):
        for x,target in rows:
            deep.step(model,x,target,.01)
    assert any(v!=0 for row in model["weights"][-1] for v in row)
    output,d=refine(model,current,prepared,w,h,"neural-guarded")
    assert len(output)==len(high)
    assert d["output_objective"]<=d["base_objective"]+1e-8
    for condition in ("registered","reset"):
        cur,p=input_case(bytes([77])*len(high),w,h,condition)
        assert refine(model,cur,p,w,h,"neural")[0]==bytes([77])*len(high)
    cur,p=input_case(high,w,h,"reset")
    assert refine(model,cur,p,w,h,"neural")[0]==p[0]==p[1]
    raw=serialize(model)
    loaded=json.loads(raw)
    assert serialize(loaded)==raw
    assert refine(loaded,current,prepared,w,h,"neural")[0]==refine(model,current,prepared,w,h,"neural")[0]
    try:
        validate(deep.initialize())
    except ValueError:
        pass
    else:
        raise AssertionError("Spatial model accepted as temporal")
    print("MotionFG neural temporal SR self-test passed: history features, learned weights, objective guard, exact reset/flat fallback and checkpoint contract.")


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
        assert len(report["results"])==320
        report.update({"parameters":deep.PARAMETERS,"model_sha256":hashlib.sha256(raw).hexdigest(),
                       "training_trace":trace,"train_patches":n,"validation_patches":nv,
                       "train_seeds":[SEED,SEED+15],"validation_seeds":[SEED+1000,SEED+1005],
                       "test_seeds":[SEED+2000,SEED+2007]})
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        print("NEURAL_TEMPORAL_TRAIN",json.dumps({"initial":trace[0],"final":trace[-1],
            "train_patches":n,"validation_patches":nv,"model_sha256":report["model_sha256"]},sort_keys=True))
        for item in report["summaries"]:
            print("NEURAL_TEMPORAL_SR",json.dumps(item,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
