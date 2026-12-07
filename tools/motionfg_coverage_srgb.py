#!/usr/bin/env python3
"""Transfer-consistent coverage training using the optional Rust CPU field backend."""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import random
from statistics import mean

import motionfg_neural_fg as fg
import motionfg_fg_repair as repair
import motionfg_fg_transfer as transfer
import motionfg_rust_motion as native
from motionfg_benchmark import image_metrics,edge_mae,temporal_pair_metrics,write_pgm

MODES=("baseline","context","legacy","srgb-trained")
PHASES=(.25,1/3,.5,2/3,.75)


def recoded_dataset(seed,w,h):
    name,frames=fg.dataset(seed,w,h)
    return name,[p.translate(transfer.ENCODE) for p in frames]


def rows_for(seeds,binary):
    rows=[]
    for seed in seeds:
        w,h=40,24
        _,frames=recoded_dataset(seed,w,h)
        pair=native.prepare(frames[0],frames[-1],w,h,binary)
        for t,truth in zip(fg.PHASES,frames[1:-1]):
            for i,(old,context,x,_) in enumerate(repair.phase_inputs(pair,t)):
                if x is not None and abs(old-context)>1e-4:
                    rows.append((old,context,.5,x,fg.LINEAR[truth[i]]))
    return rows


def train(legacy,binary):
    rows=rows_for(range(repair.SEED,repair.SEED+9),binary)
    val=rows_for(range(repair.SEED+1000,repair.SEED+1006),binary)
    if not rows or not val: raise ValueError("Empty recoded split")
    model=repair.initialize()
    rng=random.Random(repair.SEED+5)
    order=list(range(len(rows)))
    trace=[{"epoch":0,"train_mse":fg.loss(model,rows),"validation_mse":fg.loss(model,val)}]
    for epoch in range(repair.EPOCHS):
        rng.shuffle(order)
        for i in order: fg.step(model,rows[i],.08/(1+.15*epoch))
        trace.append({"epoch":epoch+1,"train_mse":fg.loss(model,rows),"validation_mse":fg.loss(model,val)})
    repair.validate(model)
    return model,{"trace":trace,"train_pixels":len(rows),"validation_pixels":len(val),
                  "legacy_validation_mse":fg.loss(legacy,val)}


def evaluate(legacy,trained,binary,out):
    w,h=48,32
    rows=[]
    for seed in range(repair.SEED+2000,repair.SEED+2009):
        name,frames=recoded_dataset(seed,w,h)
        pair=native.prepare(frames[0],frames[-1],w,h,binary)
        rng=random.Random(seed)
        motion={"dx":rng.uniform(-3.8,3.8),"dy":rng.uniform(-3.2,3.2),
                "angle_radians":rng.uniform(-.16,.16)}
        previous={}
        prev_truth=None
        for t in PHASES:
            truth=fg.render_scene(name,w,h,seed,motion,t).translate(transfer.ENCODE)
            inputs=repair.phase_inputs(pair,t)
            mask=[i for i,(_,_,x,_) in enumerate(inputs) if x is not None]
            baseline=repair.render(pair,None,t,"baseline",prepared=inputs)
            prefix=out/name/str(seed)/str(t)
            for mode in MODES:
                checkpoint=legacy if mode=="legacy" else trained
                output=repair.render(pair,checkpoint,t,mode if mode in ("baseline","context") else "learned",prepared=inputs)
                assert all(output[i]==baseline[i] for i,(_,_,x,_) in enumerate(inputs) if x is None)
                row={"scene":name,"seed":seed,"phase":t,"mode":mode,
                     "reference_sha256":hashlib.sha256(truth).hexdigest(),
                     "output_sha256":hashlib.sha256(output).hexdigest(),
                     "repairable_pixels":len(mask),"changed_pixels":sum(a!=b for a,b in zip(output,baseline)),
                     "repairable_linear_mae":mean(abs(fg.LINEAR[truth[i]]-fg.LINEAR[output[i]]) for i in mask) if mask else None,
                     **image_metrics(truth,output),**transfer.linear_errors(truth,output)}
                row["edge_mae"]=edge_mae(truth,output,w,h)
                if prev_truth is not None:
                    row.update(temporal_pair_metrics(prev_truth,truth,previous[mode],output))
                    row["linear_temporal_mae"]=transfer.linear_temporal(prev_truth,truth,previous[mode],output)
                rows.append(row)
                previous[mode]=output
                write_pgm(prefix/(mode+".pgm"),w,h,output)
            write_pgm(prefix/"reference.pgm",w,h,truth)
            write_pgm(prefix/"a.pgm",w,h,frames[0])
            write_pgm(prefix/"b.pgm",w,h,frames[-1])
            write_pgm(prefix/"repairable.pgm",w,h,bytes(255 if x is not None else 0 for _,_,x,_ in inputs))
            prev_truth=truth
    summaries=[]
    for mode in MODES:
        part=[r for r in rows if r["mode"]==mode]
        n=sum(r["repairable_pixels"] for r in part)
        item={"mode":mode,"count":len(part),"repairable_pixels":n,
              "changed_pixels":sum(r["changed_pixels"] for r in part)}
        for key in ("mae","rmse","ssim_global","edge_mae","temporal_delta_mae",
                    "linear_mae","linear_rmse","linear_temporal_mae"):
            vals=[r[key] for r in part if r.get(key) is not None]
            item[key]=mean(vals) if vals else None
        item["repairable_linear_mae"]=sum(r["repairable_pixels"]*r["repairable_linear_mae"]
                          for r in part if r["repairable_linear_mae"] is not None)/n if n else None
        summaries.append(item)
    return {"results":rows,"summaries":summaries}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    args=parser.parse_args()
    args.out.mkdir(parents=True,exist_ok=True)
    # Reproduce historical training with its original Python implementation.
    legacy,legacy_trace,_,_=repair.train()
    old=repair.serialize(legacy)
    (args.out/"legacy-model.json").write_bytes(old)
    model,training=train(legacy,args.binary)
    raw=repair.serialize(model)
    (args.out/"model.json").write_bytes(raw)
    report=evaluate(legacy,json.loads(raw),args.binary,args.out)
    assert len(report["results"])==180
    report.update({"schema":1,"transfer":"sRGB","source_quantization":"linear-gray8-before-srgb-gray8",
                   "field_backend":"rust-motion-reference-v1","legacy_sha256":hashlib.sha256(old).hexdigest(),
                   "model_sha256":hashlib.sha256(raw).hexdigest(),"legacy_training_trace":legacy_trace,
                   "training":training,"train_seeds":[repair.SEED,repair.SEED+8],
                   "validation_seeds":[repair.SEED+1000,repair.SEED+1005],
                   "test_seeds":[repair.SEED+2000,repair.SEED+2008]})
    (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("COVERAGE_SRGB_TRAIN",json.dumps({"initial":training["trace"][0],"final":training["trace"][-1],
          "legacy_validation_mse":training["legacy_validation_mse"],"model_sha256":report["model_sha256"]},sort_keys=True))
    for item in report["summaries"]:
        print("COVERAGE_SRGB",json.dumps(item,sort_keys=True,allow_nan=False))


if __name__=="__main__":
    main()
