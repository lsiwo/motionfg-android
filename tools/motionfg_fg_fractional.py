#!/usr/bin/env python3
"""Compare parabolic and sampled fractional flow with identical sRGB inputs."""
from __future__ import annotations
import argparse
import json
from pathlib import Path
import motionfg_benchmark as bench
import motionfg_fg_transfer as transfer

MODES=("correlation","correlation-fractional")
BASELINE_MAE=15.803580729166667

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
        count=bench.render_cpu_reference(dataset,folder,8,3,32,"none","edge-aware-sdr",mode)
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
             "work":report["candidate_metadata"]["flow_work"],"per_scene":report["per_scene"]}
        rows.append(row)
        print("FG_FRACTIONAL",json.dumps({**row,"linear":{k:v for k,v in linear.items()
                     if k not in ("frames","transitions","per_scene")},"flow":None,"per_scene":None},
                     sort_keys=True,allow_nan=False),flush=True)
    baseline_ok=abs(rows[0]["aggregate"]["mae_mean"]-BASELINE_MAE)<1e-8
    if rows[1]["work"]["full_patch_samples"]<=rows[0]["work"]["full_patch_samples"]:
        raise AssertionError("Fractional work did not increase")
    result={"schema":1,"comparison_count":90,"baseline_reproduced":baseline_ok,
            "dataset_manifest_sha256":bench.sha256_file(dataset/"manifest.json"),"variants":rows}
    (out/"summary.json").write_text(json.dumps(result,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("FG_FRACTIONAL_EFFECT",json.dumps({"baseline_reproduced":baseline_ok,
            "mae_delta":rows[1]["aggregate"]["mae_mean"]-rows[0]["aggregate"]["mae_mean"],
            "linear_mae_delta":rows[1]["linear"]["linear_mae"]-rows[0]["linear"]["linear_mae"]},
            sort_keys=True),flush=True)
    if not baseline_ok:
        raise AssertionError("Prior sRGB baseline did not reproduce")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    run(parser.parse_args().out)
