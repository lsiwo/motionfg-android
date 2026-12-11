#!/usr/bin/env python3
"""Compare local trajectory reconstruction and phase-aware foreground metrics."""
from __future__ import annotations
import argparse
import json
from pathlib import Path
import motionfg_benchmark as bench
import motionfg_fg_transfer as transfer

MODES=("edge-aware-sdr","edge-local-sdr")
BASELINE_MAE=15.556727430555556

def foreground_mask(scene,w,h,t):
    # These are the exact rectangular masks of the existing synthetic renderer.
    # Evaluation only; no mask or scene ID is passed to the Java reconstructor.
    if scene=="thin_foreground":
        left,top,ow,oh=round(18+10*t),8,2,max(8,h-16)
    elif scene=="occlusion_foreground":
        left,top,ow,oh=round(8+14*t),14,max(5,w//5),max(7,h//3)
    else:
        raise ValueError("Unsupported foreground scene")
    return {y*w+x for y in range(top,min(h,top+oh))
            for x in range(max(0,left),min(w,left+ow))}


def dilate(mask,w,h):
    return {yy*w+xx for i in mask
            for y,x in [divmod(i,w)]
            for yy in range(max(0,y-1),min(h,y+2))
            for xx in range(max(0,x-1),min(w,x+2))}


def foreground_metrics(dataset,folder,manifest):
    rows=[]
    for seq in manifest["sequences"]:
        scene=seq["scene"]
        if scene not in ("thin_foreground","occlusion_foreground"):
            continue
        w,h=seq["width"],seq["height"]
        old=foreground_mask(scene,w,h,0)
        new=foreground_mask(scene,w,h,1)
        for phase in seq["phases"]:
            t=phase["phase"]
            current=foreground_mask(scene,w,h,t)
            # One-pixel inner and outer boundary at the target time.
            exterior=dilate(current,w,h)-current
            interior={i for i in current if any(j in exterior for j in dilate({i},w,h))}
            masks={"foreground":current,"target_boundary":exterior|interior,
                   "endpoint_footprint_outside_target":(old|new)-current}
            _,_,r=bench.read_pgm(bench.safe_path(dataset,phase["reference"]["path"]))
            _,_,c=bench.read_pgm(bench.safe_path(folder,phase["candidate_path"]))
            for label,mask in masks.items():
                if not mask: continue
                indices=sorted(mask)
                errors=transfer.linear_errors(bytes(r[i] for i in indices),bytes(c[i] for i in indices))
                rows.append({"scene":scene,"phase":t,"region":label,"pixels":len(indices),
                             "code_mae":sum(abs(r[i]-c[i]) for i in indices)/len(indices),**errors})
    groups=[]
    for scene in ("thin_foreground","occlusion_foreground"):
        for region in ("foreground","target_boundary","endpoint_footprint_outside_target"):
            part=[r for r in rows if r["scene"]==scene and r["region"]==region]
            n=sum(r["pixels"] for r in part)
            if n<=0: raise AssertionError("Empty regional evaluation")
            groups.append({"scene":scene,"region":region,"pixels":n,
                           **{key:sum(r["pixels"]*r[key] for r in part)/n
                              for key in ("code_mae","linear_mae")}})
    return {"groups":groups,"frames":rows}


def run(out):
    out.mkdir(parents=True,exist_ok=True)
    source=out/"linear-original"
    dataset=out/"srgb"
    bench.generate_dataset(source,96,64)
    manifest=transfer.recode(source,dataset)
    rows=[]
    hashes=None
    for mode in MODES:
        folder=out/mode
        count=bench.render_cpu_reference(dataset,folder,8,3,32,"none",mode,"correlation-fractional")
        report=bench.evaluate_dataset(dataset,folder,out/(mode+".json"))
        linear=transfer.evaluate_linear(dataset,folder,manifest)
        if count!=45 or linear["transition_count"]!=30:
            raise AssertionError("Unexpected coverage")
        now=[(r["sequence_id"],r["phase"],r["reference_sha256"]) for r in report["results"]]
        if hashes is None:
            hashes=now
        elif hashes!=now:
            raise AssertionError("Reference changed")
        row={"mode":mode,"aggregate":report["aggregate"],"temporal":report["temporal_aggregate"],
             "linear":linear,"flow":report["candidate_metadata"]["flow_diagnostics"],
             "work":report["candidate_metadata"]["flow_work"],"per_scene":report["per_scene"],
             "foreground":foreground_metrics(dataset,folder,manifest)}
        rows.append(row)
        print("FG_LOCAL",json.dumps({**row,"linear":{k:v for k,v in linear.items()
                     if k not in ("frames","transitions","per_scene")},"flow":None,"per_scene":None,"foreground":row["foreground"]["groups"]},
                     sort_keys=True,allow_nan=False),flush=True)
    baseline_ok=abs(rows[0]["aggregate"]["mae_mean"]-BASELINE_MAE)<1e-8
    if rows[1]["flow"]!=rows[0]["flow"]:
        raise AssertionError("Local reconstruction changed motion diagnostics")
    result={"schema":1,"comparison_count":90,"baseline_reproduced":baseline_ok,
            "dataset_manifest_sha256":bench.sha256_file(dataset/"manifest.json"),"variants":rows}
    (out/"summary.json").write_text(json.dumps(result,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("FG_LOCAL_EFFECT",json.dumps({"baseline_reproduced":baseline_ok,
            "mae_delta":rows[1]["aggregate"]["mae_mean"]-rows[0]["aggregate"]["mae_mean"],
            "linear_mae_delta":rows[1]["linear"]["linear_mae"]-rows[0]["linear"]["linear_mae"]},
            sort_keys=True),flush=True)
    if not baseline_ok:
        raise AssertionError("Prior sRGB baseline did not reproduce")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    run(parser.parse_args().out)
