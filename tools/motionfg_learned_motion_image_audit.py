#!/usr/bin/env python3
"""Compare MFM1 motion against analytic SAD on final synthetic interpolated frames."""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import statistics
import sys

from motionfg_neural_fg import (
    SEED, PHASES, dataset, prepare, render, image_metrics, edge_mae,
    temporal_pair_metrics,
)
from motionfg_learned_motion import binary_model, prepare_learned, validate

RELATIVE_SLACK = .005
MIN_GAIN = .01
WIDTH, HEIGHT = 48, 32
TEST_SEEDS = tuple(range(SEED+2000, SEED+2009))


def assess(results: list[dict], model_bytes: bytes) -> dict:
    digest=hashlib.sha256(model_bytes).hexdigest()
    index={}
    baseline_mae=[]
    candidate_mae=[]
    regressions=[]
    changed=0
    scenes={}
    for row in results:
        seed,phase,scene=row["seed"],row["phase"],row["scene"]
        key=(seed,phase)
        if seed not in TEST_SEEDS or phase not in PHASES or key in index:
            raise ValueError("Unexpected or duplicate MFM1 image result")
        if scenes.setdefault(seed,scene)!=scene:
            raise ValueError("Scene identity changed within seed")
        for side in ("baseline","candidate"):
            metrics=row[side]
            for metric in ("mae","edge_mae","temporal_delta_mae"):
                value=metrics.get(metric)
                if metric=="temporal_delta_mae" and phase==PHASES[0]:
                    if value is not None:
                        raise ValueError("Unexpected first temporal metric")
                    continue
                if type(value) not in (int,float) or not math.isfinite(value) or value<0:
                    raise ValueError("Invalid MFM1 image metric")
        if not isinstance(row.get("baseline_sha256"),str) or not isinstance(row.get("candidate_sha256"),str):
            raise ValueError("Missing output digest")
        changed+=int(row["baseline_sha256"]!=row["candidate_sha256"])
        baseline_mae.append(row["baseline"]["mae"])
        candidate_mae.append(row["candidate"]["mae"])
        for metric in ("mae","edge_mae","temporal_delta_mae"):
            base=row["baseline"].get(metric)
            candidate=row["candidate"].get(metric)
            if base is None:
                continue
            if candidate-base>max(1e-6,RELATIVE_SLACK*base):
                regressions.append({"seed":seed,"scene":scene,"phase":phase,
                                    "metric":metric,"baseline":base,"candidate":candidate})
        index[key]=row
    expected=len(TEST_SEEDS)*len(PHASES)
    if len(index)!=expected:
        raise ValueError("Incomplete MFM1 image report")
    base_mean=statistics.fmean(baseline_mae)
    candidate_mean=statistics.fmean(candidate_mae)
    gain=(base_mean-candidate_mean)/base_mean if base_mean>0 else None
    passed=not regressions and changed>0 and gain is not None and gain>=MIN_GAIN
    return {
        "schema":1,
        "candidate":"MFM1 learned motion + analytic splat",
        "baseline":"analytic SAD motion + analytic splat",
        "model_sha256":digest,
        "frame_count":len(index),
        "scene_count":len(TEST_SEEDS),
        "phases":list(PHASES),
        "baseline_mean_mae":base_mean,
        "candidate_mean_mae":candidate_mean,
        "relative_mean_mae_gain":gain,
        "changed_frames":changed,
        "regressions":regressions,
        "decision":"PASS_RESEARCH_ONLY" if passed else "KEEP_ANALYTIC",
        "scope":"synthetic CPU final-frame quality; same analytic splat, only motion backend differs",
        "limitations":[
            "Procedural benchmark scenes only; no real game captures or user footage.",
            "No GLES shader execution, Adreno/Mali timing, CPU/XNNPACK, QNN, latency, energy or thermal measurement.",
            "Passing this audit is research-only and does not close Gate 3."
        ]
    }


def audit(model: dict) -> tuple[dict,dict]:
    validate(model)
    raw=binary_model(model)
    rows=[]
    for seed in TEST_SEEDS:
        scene,frames=dataset(seed,WIDTH,HEIGHT)
        baseline_pair=prepare(frames[0],frames[-1],WIDTH,HEIGHT)
        candidate_pair=prepare_learned(frames[0],frames[-1],WIDTH,HEIGHT,model)
        previous_truth=previous_baseline=previous_candidate=None
        for phase,truth in zip(PHASES,frames[1:-1]):
            baseline=render(baseline_pair,None,phase,"splat")
            candidate=render(candidate_pair,None,phase,"splat")
            bm={**image_metrics(truth,baseline),"edge_mae":edge_mae(truth,baseline,WIDTH,HEIGHT)}
            cm={**image_metrics(truth,candidate),"edge_mae":edge_mae(truth,candidate,WIDTH,HEIGHT)}
            if previous_truth is None:
                bm["temporal_delta_mae"]=None
                cm["temporal_delta_mae"]=None
            else:
                bm.update(temporal_pair_metrics(previous_truth,truth,previous_baseline,baseline))
                cm.update(temporal_pair_metrics(previous_truth,truth,previous_candidate,candidate))
            rows.append({
                "scene":scene,"seed":seed,"phase":phase,
                "baseline":bm,"candidate":cm,
                "baseline_sha256":hashlib.sha256(baseline).hexdigest(),
                "candidate_sha256":hashlib.sha256(candidate).hexdigest()
            })
            previous_truth,previous_baseline,previous_candidate=truth,baseline,candidate
    return assess(rows,raw),{"schema":1,"model_sha256":hashlib.sha256(raw).hexdigest(),"results":rows}


def self_test() -> None:
    raw=b"fixture"
    rows=[]
    for seed in TEST_SEEDS:
        for phase in PHASES:
            temporal=None if phase==PHASES[0] else 4.0
            rows.append({
                "seed":seed,"scene":"fixture","phase":phase,
                "baseline":{"mae":10.0,"edge_mae":5.0,"temporal_delta_mae":temporal},
                "candidate":{"mae":9.8,"edge_mae":4.9,"temporal_delta_mae":None if temporal is None else 3.9},
                "baseline_sha256":"a","candidate_sha256":"b"
            })
    assert assess(rows,raw)["decision"]=="PASS_RESEARCH_ONLY"
    bad=[dict(r) for r in rows]
    bad[-1]=dict(bad[-1],candidate={**bad[-1]["candidate"],"edge_mae":6.0})
    assert assess(bad,raw)["decision"]=="KEEP_ANALYTIC"
    noop=[dict(r,candidate_sha256="a") for r in rows]
    assert assess(noop,raw)["decision"]=="KEEP_ANALYTIC"
    no_gain=[dict(r,candidate={**r["candidate"],"mae":10.0}) for r in rows]
    assert assess(no_gain,raw)["decision"]=="KEEP_ANALYTIC"
    try:
        assess(rows[:-1],raw)
    except ValueError:
        pass
    else:
        raise AssertionError("Incomplete image report accepted")
    print("MFM1_IMAGE_AUDIT: 5 fixtures passed",flush=True)


def main() -> int:
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model",type=Path)
    parser.add_argument("--out",type=Path)
    parser.add_argument("--self-test",action="store_true")
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.model is not None or args.out is not None:
        if args.model is None or args.out is None:
            parser.error("--model and --out must be supplied together")
        model=json.loads(args.model.read_text(encoding="utf-8"))
        summary,report=audit(model)
        args.out.parent.mkdir(parents=True,exist_ok=True)
        args.out.write_text(json.dumps({"summary":summary,**report},indent=2,allow_nan=False)+"\n",
                            encoding="utf-8")
        print("MFM1_IMAGE_AUDIT",json.dumps({
            "decision":summary["decision"],
            "baseline_mean_mae":summary["baseline_mean_mae"],
            "candidate_mean_mae":summary["candidate_mean_mae"],
            "relative_gain":summary["relative_mean_mae_gain"],
            "regressions":len(summary["regressions"]),
            "changed_frames":summary["changed_frames"],
            "model_sha256":summary["model_sha256"]
        },sort_keys=True),flush=True)
    elif not args.self_test:
        parser.error("Provide --model/--out or --self-test")
    return 0


if __name__=="__main__":
    sys.exit(main())
