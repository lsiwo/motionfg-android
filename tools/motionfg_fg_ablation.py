#!/usr/bin/env python3
"""Same-input 2^3 reconstruction ablation; not a runtime quality gate."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
from statistics import mean

from motionfg_benchmark import generate_dataset, render_cpu_reference, evaluate_dataset

OLD_MAE=22.42706524884259
CURRENT_MAE=26.59208984375
MODES=tuple(format(i,"03b") for i in range(8))
FACTORS=("linear_warp","phase_weights","confidence_policy")


def run(out):
    out.mkdir(parents=True,exist_ok=True)
    dataset=out/"dataset"
    generate_dataset(dataset,96,64)
    rows=[]
    reports={}
    reference_hashes=None
    motion=None
    for bits in MODES:
        mode="edge-ablation-"+bits
        candidate=out/mode
        count=render_cpu_reference(dataset,candidate,8,3,32,"none",mode,"correlation")
        report=evaluate_dataset(dataset,candidate,out/(mode+".json"))
        if count!=45 or report["aggregate"]["image_count"]!=45:
            raise AssertionError("Unexpected comparison count")
        hashes=[(r["sequence_id"],r["phase"],r["reference_sha256"]) for r in report["results"]]
        diagnostics=report["candidate_metadata"]["flow_diagnostics"]
        if motion is None:
            reference_hashes,motion=hashes,diagnostics
        elif hashes!=reference_hashes or diagnostics!=motion:
            raise AssertionError("Ablation changed motion or reference inputs")
        reports[bits]=report
        row={"bits":bits,"factors":dict(zip(FACTORS,(bool(int(x)) for x in bits))),
             "aggregate":report["aggregate"],"temporal":report["temporal_aggregate"],
             "per_scene":report["per_scene"]}
        rows.append(row)
        print("FG_ABLATION",json.dumps(row,sort_keys=True,allow_nan=False),flush=True)
    # Verify both historical endpoints independently. A mismatch is not
    # silently treated as a successful reproduction.
    actual_old=reports["000"]["aggregate"]["mae_mean"]
    actual_current=reports["111"]["aggregate"]["mae_mean"]
    reproduction={"historical_expected":OLD_MAE,"historical_actual":actual_old,
                  "current_expected":CURRENT_MAE,"current_actual":actual_current,
                  "matches":abs(actual_old-OLD_MAE)<1e-8 and abs(actual_current-CURRENT_MAE)<1e-8}
    # Average paired effects, not automatic promotion. Interactions matter;
    # all combinations and per-scene metrics remain available.
    effects={}
    for pos,name in enumerate(FACTORS):
        pairs=[]
        for bits in MODES:
            if bits[pos]!="0":
                continue
            other=bits[:pos]+"1"+bits[pos+1:]
            pairs.append({"off":bits,"on":other,
                "mae_delta":reports[other]["aggregate"]["mae_mean"]-reports[bits]["aggregate"]["mae_mean"],
                "edge_mae_delta":reports[other]["aggregate"]["edge_mae_mean"]-reports[bits]["aggregate"]["edge_mae_mean"]})
        effects[name]={"mean_mae_delta":mean(p["mae_delta"] for p in pairs),
                       "mean_edge_mae_delta":mean(p["edge_mae_delta"] for p in pairs),"pairs":pairs}
    result={"schema":1,"comparison_count":360,"reproduction":reproduction,"effects":effects,"variants":rows}
    (out/"summary.json").write_text(json.dumps(result,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("FG_ABLATION_EFFECTS",json.dumps({"reproduction":reproduction,"effects":effects},sort_keys=True),flush=True)
    if not reproduction["matches"]:
        raise AssertionError("Historical endpoints did not reproduce; inspect reports before interpretation")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    run(args.out)


if __name__=="__main__":
    main()
