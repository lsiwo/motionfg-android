#!/usr/bin/env python3
"""Independent quality-first registration experiment for temporal SR.

Estimates bounded global translation from LR observations only. Ground-truth
offsets and HR pixels are used by the benchmark, never by estimate().
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import math
from pathlib import Path
from statistics import mean

from motionfg_benchmark import image_metrics, edge_mae, write_pgm
from motionfg_spatial_sr import (SCALES, SCENES, validate, interpolate, reconstruct,
                                scene, box_downsample, digest)
from motionfg_temporal_sr import (Observation, solve, sample_registered,
                                  MAX_AGE_NS, MAX_HISTORY)

MAX_LR_PIXELS = 4096
MAX_HR_PIXELS = 65536
# Conservative experimental thresholds in 8-bit code-value units.
MIN_STD = 4.0
MAX_COST = 18.0
MIN_MARGIN = 0.30
MIN_REL_MARGIN = 0.08


@dataclass(frozen=True)
class RawFrame:
    pixels: bytes
    timestamp_ns: int
    epoch: int


def integral(values,w,h):
    stride = w+1
    table = [0.0]*((h+1)*stride)
    for y in range(h):
        row_sum = 0.0
        for x in range(w):
            row_sum += values[y*w+x]
            table[(y+1)*stride+x+1] = table[y*stride+x+1]+row_sum
    return table


def rect_mean(table,stride,x,y,side):
    a = y*stride+x
    b = a+side
    c = a+side*stride
    d = c+side
    return (table[d]-table[b]-table[c]+table[a])/(side*side)


def robust_cost(errors):
    # Huber-like bounded-influence ranking with fixed support. Cap the
    # contribution of an unrelated region; do not remove arbitrary samples
    # differently for each candidate.
    return mean(e if e <= 24 else 24+.25*(e-24) for e in errors)


def rank_offsets(reference, target, w, h, scale):
    ow,oh = w*scale,h*scale
    # Bicubic is only a prediction surface for registration, not the output.
    # Predict LR box observations for each displacement on an HR grid.
    surface = interpolate(reference,w,h,scale,"bicubic")
    table = integral(surface,ow,oh)
    # Identical interior support for every offset. Two LR pixels exclude
    # shifted acquisition borders and reduce boundary-extension influence.
    support = [(x,y,target[y*w+x]) for y in range(2,h-2) for x in range(2,w-2)]
    if not support:
        return None
    samples = [v for _,_,v in support]
    avg = mean(samples)
    if math.sqrt(mean((v-avg)**2 for v in samples)) < MIN_STD:
        return None
    scores = []
    limit = scale-1
    for dy in range(-limit,limit+1):
        for dx in range(-limit,limit+1):
            errors = [abs(rect_mean(table,ow+1,x*scale+dx,y*scale+dy,scale)-v)
                      for x,y,v in support]
            scores.append((robust_cost(errors),dx*dx+dy*dy,dx,dy))
    scores.sort()
    cost,_,dx,dy = scores[0]
    runner = scores[1][0]
    return {"offset":[dx,dy],"cost":cost,"runner_up_cost":runner,
            "margin":runner-cost,"support":len(support)}


def estimate(current, previous, w, h, scale):
    validate(current,w,h,scale)
    validate(previous,w,h,scale)
    if w*h > MAX_LR_PIXELS or w*h*scale*scale > MAX_HR_PIXELS:
        raise ValueError("Registration work bound exceeded")
    if w < 8 or h < 8:
        return {"accepted":False,"reason":"insufficient_support"}
    if current == previous:
        return {"accepted":False,"reason":"identical"}
    forward = rank_offsets(current,previous,w,h,scale)
    reverse = rank_offsets(previous,current,w,h,scale)
    result = {"accepted":False,"forward":forward,"reverse":reverse}
    if forward is None or reverse is None:
        return {**result,"reason":"low_texture"}
    for check in (forward,reverse):
        if check["cost"] > MAX_COST:
            return {**result,"reason":"photometric_mismatch"}
        margin = max(MIN_MARGIN,MIN_REL_MARGIN*check["runner_up_cost"])
        if check["margin"] < margin:
            return {**result,"reason":"ambiguous"}
    dx,dy = forward["offset"]
    if reverse["offset"] != [-dx,-dy]:
        return {**result,"reason":"inconsistent"}
    if dx == 0 and dy == 0:
        return {**result,"reason":"zero_offset"}
    return {**result,"accepted":True,"reason":"registered","offset":[dx,dy]}


def solve_unregistered(current,history,w,h,scale, *, local_guard=False):
    if not isinstance(current,RawFrame) or len(history)>MAX_HISTORY:
        raise ValueError("Invalid history contract")
    validate(current.pixels,w,h,scale)
    if w*h>MAX_LR_PIXELS or w*h*scale*scale>MAX_HR_PIXELS:
        raise ValueError("Registration work bound exceeded")
    if type(current.timestamp_ns) is not int or current.timestamp_ns<0:
        raise ValueError("Invalid current timestamp")
    base = Observation(current.pixels,current.timestamp_ns,current.epoch)
    registered, diagnostics = [], []
    last = -1
    for index,f in enumerate(history):
        result = {"accepted":False}
        if (not isinstance(f,RawFrame) or not isinstance(f.pixels,bytes)
                or len(f.pixels)!=w*h or type(f.timestamp_ns) is not int):
            result["reason"]="invalid"
        elif f.timestamp_ns<=last:
            result["reason"]="nonmonotonic"
        else:
            last=f.timestamp_ns
            age=current.timestamp_ns-f.timestamp_ns
            if f.epoch!=current.epoch:
                result["reason"]="epoch_reset"
            elif not 0<age<=MAX_AGE_NS:
                result["reason"]="age"
            else:
                result=estimate(current.pixels,f.pixels,w,h,scale)
        if result["accepted"]:
            dx,dy=result["offset"]
            registered.append(Observation(f.pixels,f.timestamp_ns,f.epoch,dx,dy))
        diagnostics.append({"index":index,**result})
    output, reconstruction = solve(base,registered,w,h,scale,local_guard=local_guard)
    return output, {"registration":diagnostics,"reconstruction":reconstruction}


def make_inputs(high,w,h,scale,condition,current):
    # Mixed signs, all subpixel phases distinct modulo scale.
    offsets = [(x if x<=scale//2 else x-scale,
                y if y<=(scale-1)//2 else y-scale)
               for y in range(scale) for x in range(scale) if x or y]
    raw,oracle = [],[]
    for i,(dx,dy) in enumerate(offsets):
        data = sample_registered(high,w,h,scale,dx,dy)
        if condition=="local_corruption":
            damaged=bytearray(data)
            for y in range(h//4,h//2):
                for x in range(w//4,w//2):
                    damaged[y*w+x]=255-damaged[y*w+x]
            data=bytes(damaged)
        epoch=current.epoch-(condition=="reset")
        stamp=current.timestamp_ns-(len(offsets)-i)*8_000_000
        raw.append(RawFrame(data,stamp,epoch))
        oracle.append(Observation(data,stamp,epoch,dx,dy))
    return raw,oracle


def evaluate(out=None):
    w,h=16,12
    rows=[]
    for scale in SCALES:
        ow,oh=w*scale,h*scale
        for name in SCENES:
            high=scene(name,ow,oh,1)
            low=box_downsample(high,ow,oh,scale)
            current=RawFrame(low,300_000_000,2)
            anchor=Observation(low,current.timestamp_ns,current.epoch)
            spatial=reconstruct(low,w,h,scale,"bounded-projection")
            prefix=f"{scale}x/{name}"
            if out is not None:
                write_pgm(out/prefix/"reference.pgm",ow,oh,high)
                write_pgm(out/prefix/"current.pgm",w,h,low)
                write_pgm(out/prefix/"spatial.pgm",ow,oh,spatial)
            for condition in ("clean","local_corruption","reset"):
                raw,oracle=make_inputs(high,w,h,scale,condition,current)
                estimated,diag=solve_unregistered(current,raw,w,h,scale)
                known,known_diag=solve(anchor,oracle,w,h,scale)
                guarded,guard_diag=solve_unregistered(current,raw,w,h,scale,local_guard=True)
                known_guarded,known_guard_diag=solve(anchor,oracle,w,h,scale,local_guard=True)
                assert guard_diag["registration"]==diag["registration"]
                if condition=="clean":
                    assert known_guarded==known
                    assert known_guard_diag["local_observations"]["rejected"]==0
                matches=0
                accepted=0
                error_sum=0.0
                for item,actual in zip(diag["registration"],oracle):
                    if item["accepted"]:
                        accepted+=1
                        dx,dy=item["offset"]
                        error_sum+=math.hypot(dx-actual.dx,dy-actual.dy)
                        matches+= (dx,dy)==(actual.dx,actual.dy)
                if condition=="reset":
                    assert estimated==spatial==known==guarded==known_guarded
                    assert accepted==0
                for mode,output in (("spatial",spatial),("oracle",known),("estimated",estimated),
                                    ("oracle-guarded",known_guarded),("estimated-guarded",guarded)):
                    row={"scale":scale,"scene":name,"condition":condition,"mode":mode,
                         "output_sha256":digest(output),**image_metrics(high,output)}
                    row["edge_mae"]=edge_mae(high,output,ow,oh)
                    if mode in ("estimated","estimated-guarded"):
                        row.update({"attempted":len(raw),"accepted":accepted,
                                    "correct":matches,
                                    "offset_error_sum_hr":error_sum,
                                    "diagnostics":guard_diag if mode=="estimated-guarded" else diag})
                    elif mode in ("oracle","oracle-guarded"):
                        row["diagnostics"]=known_guard_diag if mode=="oracle-guarded" else known_diag
                    rows.append(row)
                    if out is not None:
                        write_pgm(out/prefix/condition/(mode+".pgm"),ow,oh,output)
                if out is not None:
                    for i,f in enumerate(raw):
                        write_pgm(out/prefix/condition/f"history-{i:02}.pgm",w,h,f.pixels)
    summaries=[]
    for scale in SCALES:
        for condition in ("clean","local_corruption","reset"):
            for mode in ("spatial","oracle","estimated","oracle-guarded","estimated-guarded"):
                part=[r for r in rows if r["scale"]==scale and r["condition"]==condition and r["mode"]==mode]
                summary={"scale":scale,"condition":condition,"mode":mode,"count":len(part)}
                for metric in ("mae","rmse","ssim_global","edge_mae","psnr_db"):
                    vals=[r[metric] for r in part if r[metric] is not None]
                    summary[metric]=mean(vals) if vals else None
                if mode in ("estimated","estimated-guarded"):
                    n=sum(r["accepted"] for r in part)
                    summary.update({"attempted":sum(r["attempted"] for r in part),
                                    "accepted":n,"correct":sum(r["correct"] for r in part),
                                    "accepted_offset_epe_hr":sum(r["offset_error_sum_hr"] for r in part)/n if n else None})
                if mode.endswith("-guarded"):
                    local=[(r["diagnostics"]["reconstruction"] if mode=="estimated-guarded"
                            else r["diagnostics"])["local_observations"] for r in part]
                    summary["local_observations"]={key:sum(x[key] for x in local)
                                                    for key in ("tested","rejected","accepted")}
                summaries.append(summary)
    return {"schema":2,"registration":"estimated global translation from LR only",
            "results":rows,"summaries":summaries}


def self_test():
    # Analytic affine intensity field, subpixel displacement with unique
    # x/y gradients in the bounded scale-2 candidate grid.
    w,h,scale=10,8,2
    ow,oh=w*scale,h*scale
    high=bytes(25+4*x+7*y for y in range(oh) for x in range(ow))
    low=box_downsample(high,ow,oh,scale)
    shifted=sample_registered(high,w,h,scale,1,0)
    d=estimate(low,shifted,w,h,scale)
    assert d["accepted"] and d["offset"]==[1,0],d
    reverse=estimate(shifted,low,w,h,scale)
    assert reverse["accepted"] and reverse["offset"]==[-1,0],reverse
    assert not estimate(low,low,w,h,scale)["accepted"]
    assert not estimate(bytes(w*h),bytes([255])* (w*h),w,h,scale)["accepted"]
    # A one-dimensional ramp has no vertical information; reject the tie.
    ambiguous=bytes(20+5*x for y in range(oh) for x in range(ow))
    a=box_downsample(ambiguous,ow,oh,scale)
    b=sample_registered(ambiguous,w,h,scale,1,0)
    assert not estimate(a,b,w,h,scale)["accepted"]
    current=RawFrame(low,300_000_000,2)
    history=[RawFrame(shifted,290_000_000,1)]
    output,diag=solve_unregistered(current,history,w,h,scale)
    assert output==reconstruct(low,w,h,scale,"bounded-projection")
    assert diag["registration"][0]["reason"]=="epoch_reset"
    stale=RawFrame(shifted,1,2)
    assert solve_unregistered(current,[stale],w,h,scale)[1]["registration"][0]["reason"]=="age"
    print("MotionFG estimated registration self-test passed: signed subpixel translation, reverse consistency, ambiguity, identical/cut rejection and history reset.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        report=evaluate(args.out)
        assert len(report["results"])==270
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        for item in report["summaries"]:
            print("REGISTERED_SR",json.dumps(item,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
