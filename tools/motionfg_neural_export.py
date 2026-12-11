#!/usr/bin/env python3
"""Lossless reference export and cross-language parity for MotionFG fusion.

Not a deployment or admission mechanism. No model is copied into app/assets.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import random
import struct
import subprocess

import motionfg_neural_fg as fg
import motionfg_fg_repair as repair

KINDS={fg.SCHEMA:1,repair.SCHEMA:2}
MAX_JSON=1_000_000
MODEL_BYTES=1805


def encode_model(model):
    if not isinstance(model,dict) or model.get("schema") not in KINDS:
        raise ValueError("Unsupported neural checkpoint schema")
    kind=KINDS[model["schema"]]
    if kind==1:
        fg.validate_model(model)
    else:
        repair.validate(model)
    coeff=[v for row in model["hidden"] for v in row]+model["bias"]+model["head"]+[model["offset"]]
    result=b"MFG1"+bytes([kind])+struct.pack(">225d",*coeff)
    assert len(result)==MODEL_BYTES
    return result


def parity(model,classes,java):
    raw=encode_model(model)
    kind=raw[4]
    rng=random.Random(50119)
    fixtures=[([0.]*12,.5),([1.]*12,.5),([.5]*12,.001),([.5]*12,.999)]
    fixtures.extend(([rng.random() for _ in range(12)],rng.uniform(.001,.999)) for _ in range(92))
    payload=bytes([kind])+hashlib.sha256(raw).digest()+raw+struct.pack(">i",len(fixtures))
    for x,prior in fixtures:
        p=fg.forward(model,x,prior)[1]
        payload+=struct.pack(">14d",*x,prior,p)
    subprocess.run([java,"-cp",str(classes),"dev.lsiwo.motionfg.EngineNeuralFusionReferenceTest"],
                   input=payload,check=True,timeout=30)
    return raw


def self_test(classes,java):
    for factory in (fg.init_model,repair.initialize):
        model=factory()
        # Exercise prior identity and genuinely nonzero hidden/head paths.
        parity(model,classes,java)
        rng=random.Random(801)
        model["head"]=[rng.uniform(-1,1) for _ in range(16)]
        model["bias"]=[rng.uniform(-.3,.3) for _ in range(16)]
        model["offset"]=.125
        parity(model,classes,java)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classes",type=Path,required=True)
    parser.add_argument("--java",default="java")
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--model",type=Path)
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test(args.classes,args.java)
    if args.model is not None:
        if args.out is None:
            parser.error("--model requires --out")
        with args.model.open("rb") as stream:
            raw=stream.read(MAX_JSON+1)
        if len(raw)>MAX_JSON:
            raise ValueError("Excessive model checkpoint size")
        model=json.loads(raw)
        binary=parity(model,args.classes,args.java)
        args.out.parent.mkdir(parents=True,exist_ok=True)
        args.out.write_bytes(binary)
        report={"schema":model["schema"],"source_sha256":hashlib.sha256(raw).hexdigest(),
                "binary_sha256":hashlib.sha256(binary).hexdigest(),"bytes":len(binary),
                "cases":96,"status":"host-reference-parity-only"}
        args.out.with_suffix(".json").write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
        print("NEURAL_BINARY_EXPORT",json.dumps(report,sort_keys=True))
    elif not args.self_test:
        parser.error("Provide --self-test or --model")


if __name__=="__main__":
    main()
