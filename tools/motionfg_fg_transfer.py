#!/usr/bin/env python3
"""Transfer-consistent FG evaluation, separate from historical linear GRAY8.

Recoding a linear synthetic frame is not a physical camera or game renderer.
Use the same inputs for both candidates; never use golden pixels for inference.
"""
from __future__ import annotations

import argparse
import copy
import json
import math
from pathlib import Path
from statistics import mean
import tempfile

import motionfg_benchmark as bench
from motionfg_rgb_temporal_aa import decode, encode

ENCODE=bytes(round(255*encode(i/255,"sRGB")) for i in range(256))
DECODE=tuple(decode(i/255,"sRGB") for i in range(256))
GENERATOR=bench.GENERATOR_VERSION+"-srgb-recode-v1"
MODES=("edge-ablation-011","edge-ablation-111")
FLOW_MODES=("reference","correlation","correlation-fractional")


def records(manifest):
    for seq in manifest["sequences"]:
        yield seq["source_a"]
        yield seq["source_b"]
        for phase in seq["phases"]:
            yield phase["reference"]


def recode(source,destination):
    source=source.resolve()
    destination=destination.resolve()
    if source==destination or source in destination.parents or destination in source.parents:
        raise ValueError("Datasets must be distinct and non-nested")
    original=bench.load_and_verify_dataset(source)
    if original.get("transfer_function")!="linear_synthetic":
        raise ValueError("Expected historical linear synthetic dataset")
    if destination.exists() and (not destination.is_dir() or any(destination.iterdir())):
        raise ValueError("Destination must be empty")
    destination.mkdir(parents=True,exist_ok=True)
    converted=copy.deepcopy(original)
    converted["generator_version"]=GENERATOR
    converted["transfer_function"]="sRGB"
    converted["source_manifest_sha256"]=bench.sha256_file(source/"manifest.json")
    converted["source_quantization"]="linear-gray8-before-srgb-gray8"
    seen=set()
    for rec in records(converted):
        relative=rec["path"]
        if relative in seen:
            raise ValueError("Duplicate record path")
        seen.add(relative)
        w,h,p=bench.read_pgm(bench.safe_path(source,relative))
        target=bench.safe_path(destination,relative)
        bench.write_pgm(target,w,h,p.translate(ENCODE))
        rec["sha256"]=bench.sha256_file(target)
    (destination/"manifest.json").write_text(json.dumps(converted,indent=2,sort_keys=True)+"\n",encoding="utf-8")
    return bench.load_and_verify_dataset(destination)


def linear_errors(reference,candidate):
    if not reference or len(reference)!=len(candidate):
        raise ValueError("Invalid metric inputs")
    d=[DECODE[c]-DECODE[r] for r,c in zip(reference,candidate)]
    return {"linear_mae":mean(abs(v) for v in d),
            "linear_rmse":math.sqrt(mean(v*v for v in d))}


def linear_temporal(r0,r1,c0,c1):
    if not r0 or not len(r0)==len(r1)==len(c0)==len(c1):
        raise ValueError("Invalid temporal metric inputs")
    return mean(abs((DECODE[d]-DECODE[c])-(DECODE[b]-DECODE[a]))
                for a,b,c,d in zip(r0,r1,c0,c1))


def evaluate_linear(dataset,candidate,manifest):
    rows=[]
    transitions=[]
    for seq in manifest["sequences"]:
        prev=None
        for phase in sorted(seq["phases"],key=lambda p:p["timestamp_ns"]):
            w,h,r=bench.read_pgm(bench.safe_path(dataset,phase["reference"]["path"]))
            cw,ch,c=bench.read_pgm(bench.safe_path(candidate,phase["candidate_path"]))
            if (w,h)!=(cw,ch):
                raise ValueError("Frame geometry mismatch")
            row={"scene":seq["scene"],"phase":phase["phase"],
                 "reference_sha256":phase["reference"]["sha256"],**linear_errors(r,c)}
            rows.append(row)
            if prev is not None:
                transitions.append({"scene":seq["scene"],"phase":phase["phase"],
                                    "linear_temporal_mae":linear_temporal(prev[0],r,prev[1],c)})
            prev=(r,c)
    if not rows or not transitions:
        raise ValueError("No comparison samples")
    per_scene={}
    for scene in sorted({r["scene"] for r in rows}):
        rr=[r for r in rows if r["scene"]==scene]
        tt=[r for r in transitions if r["scene"]==scene]
        per_scene[scene]={"count":len(rr),
                          "linear_mae":mean(r["linear_mae"] for r in rr),
                          "linear_rmse":mean(r["linear_rmse"] for r in rr),
                          "linear_temporal_mae":mean(r["linear_temporal_mae"] for r in tt) if tt else None}
    return {"count":len(rows),"transition_count":len(transitions),
            "linear_mae":mean(r["linear_mae"] for r in rows),
            "linear_rmse":mean(r["linear_rmse"] for r in rows),
            "linear_temporal_mae":mean(r["linear_temporal_mae"] for r in transitions),
            "per_scene":per_scene,"frames":rows,"transitions":transitions}


def run(out, flow_mode="correlation"):
    if flow_mode not in FLOW_MODES:
        raise ValueError("Unsupported flow mode: " + flow_mode)
    out.mkdir(parents=True,exist_ok=True)
    source=out/"linear-original"
    dataset=out/"srgb"
    original=bench.generate_dataset(source,96,64)
    source_hash=bench.sha256_file(source/"manifest.json")
    manifest=recode(source,dataset)
    if manifest["source_manifest_sha256"]!=source_hash:
        raise AssertionError("Wrong provenance")
    if original["transfer_function"]!="linear_synthetic" or bench.sha256_file(source/"manifest.json")!=source_hash:
        raise AssertionError("Original benchmark changed")
    bench.load_and_verify_dataset(source)
    rows=[]
    motion=None
    reference_hashes=None
    for mode in MODES:
        folder=out/mode
        count=bench.render_cpu_reference(dataset,folder,8,3,32,"none",mode,flow_mode)
        report=bench.evaluate_dataset(dataset,folder,out/(mode+".json"))
        linear=evaluate_linear(dataset,folder,manifest)
        if count!=45 or linear["count"]!=45 or linear["transition_count"]!=30:
            raise AssertionError("Unexpected frame/transition count")
        hashes=[(r["sequence_id"],r["phase"],r["reference_sha256"]) for r in report["results"]]
        diagnostics=report["candidate_metadata"]["flow_diagnostics"]
        if motion is None:
            motion,reference_hashes=diagnostics,hashes
        elif diagnostics!=motion or hashes!=reference_hashes:
            raise AssertionError("Different flow or references within comparison")
        row={"mode":mode,"flow_mode":flow_mode,"transfer":"sRGB","code_metrics":report["aggregate"],
             "code_temporal":report["temporal_aggregate"],"linear_metrics":linear}
        rows.append(row)
        print("FG_TRANSFER",json.dumps({**row,"linear_metrics":{k:v for k,v in linear.items()
                         if k not in ("frames","transitions","per_scene")}},sort_keys=True,allow_nan=False),flush=True)
    result={"schema":1,"comparison_count":90,"flow_mode":flow_mode,"dataset_manifest_sha256":bench.sha256_file(dataset/"manifest.json"),
            "source_manifest_sha256":source_hash,"generator":GENERATOR,"variants":rows,
            "linear_mae_delta":rows[1]["linear_metrics"]["linear_mae"]-rows[0]["linear_metrics"]["linear_mae"],
            "code_mae_delta":rows[1]["code_metrics"]["mae_mean"]-rows[0]["code_metrics"]["mae_mean"]}
    (out/"summary.json").write_text(json.dumps(result,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("FG_TRANSFER_EFFECT",json.dumps({k:v for k,v in result.items() if k!="variants"},sort_keys=True),flush=True)


def self_test():
    assert FLOW_MODES == ("reference","correlation","correlation-fractional")
    assert ENCODE[0]==0 and ENCODE[255]==255 and ENCODE[128]==188
    assert all(a<=b for a,b in zip(ENCODE,ENCODE[1:]))
    assert max(abs(DECODE[ENCODE[i]]-i/255) for i in range(256))<.0045
    assert linear_errors(bytes([0,255]),bytes([0,255]))=={"linear_mae":0.,"linear_rmse":0.}
    assert linear_errors(bytes([0]),bytes([255]))["linear_mae"]==1.
    assert linear_temporal(bytes([0]),bytes([255]),bytes([0]),bytes([255]))==0.
    assert linear_temporal(bytes([0]),bytes([255]),bytes([0]),bytes([0]))==1.
    with tempfile.TemporaryDirectory(prefix="motionfg-transfer-") as tmp:
        a,b,c=(Path(tmp)/name for name in ("linear","srgb","repeat"))
        original=bench.generate_dataset(a,24,24)
        old_hash=bench.sha256_file(a/"manifest.json")
        converted=recode(a,b)
        assert converted==recode(a,c)
        assert bench.sha256_file(b/"manifest.json")==bench.sha256_file(c/"manifest.json")
        assert converted["transfer_function"]=="sRGB"
        assert converted["source_manifest_sha256"]==old_hash
        for x,y in zip(records(original),records(converted)):
            assert x["path"]==y["path"]
            assert bench.read_pgm(b/y["path"])[2]==bench.read_pgm(a/x["path"])[2].translate(ENCODE)
        assert bench.sha256_file(a/"manifest.json")==old_hash
        bench.load_and_verify_dataset(a)
        try:
            recode(b,Path(tmp)/"invalid")
        except ValueError:
            pass
        else:
            raise AssertionError("Double encoding accepted")
    print("MotionFG FG transfer self-test passed: sRGB LUT, linear metrics, deterministic recoding, original identity and double-encoding rejection.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    parser.add_argument("--flow-mode",choices=FLOW_MODES,default="correlation")
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        run(args.out,args.flow_mode)
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
