#!/usr/bin/env python3
"""Train an isolated MFM1 candidate with affine and blur augmentation.

The pinned MFM1 checkpoint is never overwritten. Output is research-only.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random
import sys

from motionfg_learned_motion import (
    SCHEMA, FEATURES, HIDDEN, features, patch_at, forward, probability,
    validate, binary_model, java_parity,
)
from motionfg_learned_motion_audit import (
    WIDTH, HEIGHT, MOTIONS, make_translation_pair, make_affine_pair, patch_std,
    affine_patch_is_valid,
)

SEED = 89174
EPOCHS = 8
SAMPLES_PER_SCENE = 24
PATTERNS = ("noise", "diagonal", "edges", "particles")


def make_model() -> dict:
    rng = random.Random(SEED)
    model = {
        "schema": SCHEMA,
        "weights": [[rng.uniform(-.3,.3) for _ in range(FEATURES)]
                    for _ in range(HIDDEN)],
        "bias": [0.]*HIDDEN,
        "head": [0.]*HIDDEN,
        "offset": 0.0,
    }
    validate(model)
    return model


def target_patch_is_occluded(x: int, y: int, occ) -> bool:
    if occ is None:
        return False
    ox0,oy0,ox1,oy1=occ
    return any(ox0 <= x+i < ox1 and oy0 <= y+j < oy1
               for i in (-1,0,1) for j in (-1,0,1))


def generate_rows(seed: int, scenes: int) -> tuple[list[tuple[tuple[float,...],float]],dict]:
    rng=random.Random(seed)
    rows=[]
    counts={"translation":0,"affine":0,"blur":0}
    for scene in range(scenes):
        scene_seed=seed+scene*37
        pattern=PATTERNS[scene%len(PATTERNS)]
        kind=scene%3
        affine_params=None
        if kind==0:
            dx,dy=MOTIONS[rng.randrange(len(MOTIONS))]
            source,target,flow,occ=make_translation_pair(
                pattern,rng.uniform(.75,1.25),rng.randint(-30,30),
                rng.randint(0,5),False,False,scene_seed,dx,dy)
            counts["translation"]+=1
        elif kind==1:
            scale,angle=rng.uniform(.94,1.08),rng.uniform(-7.0,7.0)
            source,target,flow,occ=make_affine_pair(pattern,scale,angle,scene_seed)
            affine_params=(scale,angle)
            counts["affine"]+=1
        else:
            dx,dy=MOTIONS[rng.randrange(len(MOTIONS))]
            source,target,flow,occ=make_translation_pair(
                pattern,rng.uniform(.75,1.25),rng.randint(-30,30),
                rng.randint(0,5),False,True,scene_seed,dx,dy)
            counts["blur"]+=1

        accepted=0
        attempts=0
        while accepted<SAMPLES_PER_SCENE and attempts<SAMPLES_PER_SCENE*30:
            attempts+=1
            x,y=rng.randint(2,WIDTH-3),rng.randint(2,HEIGHT-3)
            if patch_std(source,x,y)<.025:
                continue
            dx,dy=flow(x,y)
            tx,ty=round(x+dx),round(y+dy)
            if not (1<=tx<WIDTH-1 and 1<=ty<HEIGHT-1):
                continue
            if affine_params is not None and not affine_patch_is_valid(
                    tx,ty,affine_params[0],affine_params[1]):
                continue
            if target_patch_is_occluded(tx,ty,occ):
                continue
            if patch_std(target,tx,ty)<.008:
                continue
            src=patch_at(source,WIDTH,x,y)
            positive=features(src,patch_at(target,WIDTH,tx,ty))
            offsets=[(tx+ox,ty+oy) for ox,oy in ((-1,0),(1,0),(0,-1),(0,1))
                     if 1<=tx+ox<WIDTH-1 and 1<=ty+oy<HEIGHT-1
                     and not target_patch_is_occluded(tx+ox,ty+oy,occ)]
            if not offsets:
                continue
            nx,ny=rng.choice(offsets)
            negative=features(src,patch_at(target,WIDTH,nx,ny))
            rows.append((positive,1.0))
            rows.append((negative,0.0))
            accepted+=1
        if accepted!=SAMPLES_PER_SCENE:
            raise RuntimeError(f"Could not build enough augmented patches for scene {scene}: {accepted}")
    return rows,counts


def train() -> tuple[dict,dict]:
    rows,train_counts=generate_rows(SEED,64)
    rng=random.Random(SEED+1)
    model=make_model()
    for epoch in range(EPOCHS):
        rng.shuffle(rows)
        rate=.045/(1+.2*epoch)
        for x,target in rows:
            hidden,logit=forward(model,x)
            gradient=probability(logit)-target
            back=[gradient*a*(1-v*v) for a,v in zip(model["head"],hidden)]
            for j,delta in enumerate(back):
                for k,value in enumerate(x):
                    model["weights"][j][k]-=rate*delta*value
                model["bias"][j]-=rate*delta
            for j,value in enumerate(hidden):
                model["head"][j]-=rate*gradient*value
            model["offset"]-=rate*gradient
    validate(model)
    held,held_counts=generate_rows(SEED+1000,12)
    loss=0.0
    for x,target in held:
        probability_value=probability(forward(model,x)[1])
        loss+=-target*math.log(max(1e-12,probability_value)) \
              -(1-target)*math.log(max(1e-12,1-probability_value))
    loss/=len(held)
    return model,{
        "schema":1,
        "training_rows":len(rows),
        "held_out_rows":len(held),
        "held_out_cross_entropy":loss,
        "seed":SEED,
        "epochs":EPOCHS,
        "samples_per_scene":SAMPLES_PER_SCENE,
        "training_augmentation_scenes":train_counts,
        "held_out_augmentation_scenes":held_counts,
        "augmentations":{
            "translation":"random integer displacement ±3 with gain/offset/noise",
            "affine":"scale 0.94–1.08 and rotation ±7 degrees",
            "blur":"target-only 3x3 box blur on translated pairs",
        },
    }


def self_test() -> None:
    rows,counts=generate_rows(12345,3)
    assert len(rows)==3*SAMPLES_PER_SCENE*2
    assert sum(counts.values())==3
    assert all(len(vector)==FEATURES and target in (0.0,1.0) for vector,target in rows)
    model=make_model()
    validate(model)
    print("MFM1_AUGMENTED_TRAINER: deterministic translation/affine/blur fixtures passed",
          flush=True)


def main() -> int:
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path)
    parser.add_argument("--classes",type=Path)
    parser.add_argument("--fusion-model",type=Path)
    parser.add_argument("--self-test",action="store_true")
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.classes is not None:
        if args.out is None or args.fusion_model is None:
            parser.error("--classes requires --out and --fusion-model")
        java_parity(args.classes,args.out/"motion.json",args.fusion_model)
        print("MFM1_AUGMENTED_JAVA_PARITY: passed",flush=True)
        return 0
    if args.out is not None:
        model,report=train()
        args.out.mkdir(parents=True,exist_ok=True)
        model_bytes=binary_model(model)
        (args.out/"motion.json").write_text(json.dumps(model,indent=2,allow_nan=False)+"\n",
                                              encoding="utf-8")
        (args.out/"motion.mfm").write_bytes(model_bytes)
        report["binary_sha256"]=hashlib.sha256(model_bytes).hexdigest()
        report["json_sha256"]=hashlib.sha256((args.out/"motion.json").read_bytes()).hexdigest()
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",
                                              encoding="utf-8")
        print("MFM1_AUGMENTED_TRAINING",json.dumps({
            "rows":report["training_rows"],
            "held_out_rows":report["held_out_rows"],
            "held_out_cross_entropy":report["held_out_cross_entropy"],
            "binary_sha256":report["binary_sha256"]
        },sort_keys=True),flush=True)
    elif not args.self_test:
        parser.error("Provide --out or --self-test")
    return 0


if __name__=="__main__":
    sys.exit(main())
