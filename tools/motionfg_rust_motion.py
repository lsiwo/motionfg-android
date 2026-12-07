#!/usr/bin/env python3
"""Rust dense field adapter and parity gate; optional host CPU backend."""
from __future__ import annotations
import argparse
import math
from pathlib import Path
import random
import struct
import subprocess
import time

import motionfg_neural_fg as fg
import motionfg_fg_repair as repair
import motionfg_fg_transfer as transfer


def prepare(a,b,w,h,binary):
    fg.validate_pair(a,b,w,h)
    payload=struct.pack(">II",w,h)+a+b
    run=subprocess.run([str(Path(binary).resolve())],input=payload,
                       capture_output=True,check=True,timeout=30)
    n=w*h
    if len(run.stdout)!=2*n*24:
        raise ValueError("Invalid native field length")
    f,r,fc,rc=[],[],[],[]
    for k,(dx,dy,c,rel) in enumerate(struct.iter_unpack(">iidd",run.stdout)):
        if not (-4<=dx<=4 and -4<=dy<=4 and math.isfinite(c) and 0<=c<=1
                and math.isfinite(rel) and 0<=rel<=1):
            raise ValueError("Invalid native motion result")
        (f if k<n else r).append((dx,dy,c))
        (fc if k<n else rc).append(rel)
    return a,b,w,h,f,r,fc,rc


def parity(binary):
    rng=random.Random(63221)
    pairs=[(bytes([3]),bytes([5]),1,1)]
    for w,h in ((1,9),(9,1),(8,8),(17,11)):
        a=bytes(rng.randrange(256) for _ in range(w*h))
        b=bytes(a[i//w*w+max(0,i%w-1)] for i in range(w*h))
        pairs.extend(((a,b,w,h),(bytes([77])*(w*h),bytes([88])*(w*h),w,h)))
    # Maximum permitted geometry, opposite motion directions and a flat
    # one-pixel-wide border exercise the complete binary field contract.
    w,h=64,64
    a=bytes(rng.randrange(256) for _ in range(w*h))
    b=bytes(a[i//w*w+min(w-1,i%w+4)] for i in range(w*h))
    pairs.extend(((a,b,w,h),(b,a,w,h)))
    for seed in range(63221,63224):
        _,frames=fg.dataset(seed,32,24)
        pairs.append((frames[0].translate(transfer.ENCODE),frames[-1].translate(transfer.ENCODE),32,24))
    maximum=0.
    fields=0
    compared_pixels=0
    py_time=rust_time=0.
    model=repair.initialize()
    model["head"]=[rng.uniform(-1,1) for _ in range(fg.HIDDEN)]
    for a,b,w,h in pairs:
        start=time.perf_counter()
        expected=fg.prepare(a,b,w,h)
        py_time+=time.perf_counter()-start
        start=time.perf_counter()
        actual=prepare(a,b,w,h,binary)
        rust_time+=time.perf_counter()-start
        for direction in (4,5):
            for m,n in zip(expected[direction],actual[direction]):
                if m[:2]!=n[:2]: raise AssertionError("Motion vector mismatch")
                maximum=max(maximum,abs(m[2]-n[2]))
                fields+=1
        for direction in (6,7):
            maximum=max(maximum,max(abs(m-n) for m,n in zip(expected[direction],actual[direction])))
        for t in (.25,.5,.75):
            for mode in repair.MODES:
                lhs=repair.render(expected,model,t,mode)
                rhs=repair.render(actual,model,t,mode)
                if lhs!=rhs: raise AssertionError("Downstream coverage frame mismatch")
                compared_pixels+=len(lhs)
    if maximum>2e-12: raise AssertionError("Native confidence/reliability mismatch")
    # Reject malformed and oversized requests at the CLI boundary.
    for malformed in (b"",struct.pack(">II",65,65),struct.pack(">II",0,1),
                      struct.pack(">II",0xffffffff,0xffffffff),
                      struct.pack(">II",1,1)+b"x",struct.pack(">II",1,1)+b"xyz"):
        run=subprocess.run([str(Path(binary).resolve())],input=malformed,
                           capture_output=True,timeout=30)
        if run.returncode==0 or run.stdout: raise AssertionError("Malformed input accepted")
    print("RUST_MOTION_PARITY",{"pairs":len(pairs),"directional_vectors":fields,
          "downstream_pixels":compared_pixels,"max_evidence_error":maximum,
          "python_seconds":py_time,"rust_cli_seconds":rust_time},flush=True)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parity(parser.parse_args().binary)
