#!/usr/bin/env python3
"""Independent offline multi-observation temporal SR quality reference.

Requires explicitly registered integer output-grid offsets. This tests an
authorized known-jitter/translation contract, not an estimator for arbitrary
screen captures. No HR image, true visibility mask or scene label enters solve.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
from pathlib import Path
from statistics import mean, median

from motionfg_benchmark import image_metrics, edge_mae, write_pgm
from motionfg_spatial_sr import (SCALES, SCENES, validate, reconstruct, scene,
                                box_downsample, clamp, quantize, digest)

MAX_HISTORY = 15
MAX_AGE_NS = 250_000_000
MAX_PIXELS = 65_536
ITERATIONS = 48
HUBER_DELTA = 12.0
ANCHOR_WEIGHT = 2.0
PRIOR_WEIGHT = 0.025


@dataclass(frozen=True)
class Observation:
    pixels: bytes
    timestamp_ns: int
    epoch: int
    # LR sample (x,y) averages a scale-square in the current output grid
    # starting at (scale*x+dx, scale*y+dy). Positive dx is to the right.
    dx: int = 0
    dy: int = 0


def footprints(w, h, scale, dx, dy):
    ow, oh = w*scale, h*scale
    rows = []
    for y in range(h):
        sy = y*scale+dy
        for x in range(w):
            sx = x*scale+dx
            if sx < 0 or sy < 0 or sx+scale > ow or sy+scale > oh:
                continue
            indices = tuple((sy+j)*ow+sx+i for j in range(scale) for i in range(scale))
            rows.append((y*w+x, indices))
    return rows


def sample_registered(high, w, h, scale, dx, dy):
    """Dataset acquisition helper. Invalid boundary observations are ignored
    by the solver, never treated as a measured black pixel."""
    pixels = bytearray(w*h)
    for k, indices in footprints(w,h,scale,dx,dy):
        pixels[k] = round(mean(high[i] for i in indices))
    return bytes(pixels)


def anchor_interval(pixels, indices, w, scale):
    """Necessary feasibility interval of a shifted box observation.

    Current LR values are rounded means of disjoint HR blocks. With HR
    values in [0,255], a subset of k of n pixels has sum in
    [max(0,n*(v-.5)-255*(n-k)), min(255*k,n*(v+.5))].
    Sum the bounds for intersected current blocks, and allow historical
    observation quantization. No reconstructed or HR target image needed.
    """
    ow, area = w*scale, scale*scale
    counts = {}
    for i in indices:
        y,x = divmod(i,ow)
        block = (y//scale)*w+x//scale
        counts[block] = counts.get(block,0)+1
    lower, upper = 0.0,0.0
    for block,k in counts.items():
        v = pixels[block]
        lower += max(0.0,area*(v-.5)-255*(area-k))
        upper += min(255*k,area*(v+.5))
    return max(0.0,lower/area-.5),min(255.0,upper/area+.5)


def locally_valid_rows(current, frame, fp, w, scale):
    valid, rejected = [],0
    for k,indices in fp:
        lo,hi = anchor_interval(current.pixels,indices,w,scale)
        value = frame.pixels[k]
        if value < lo-1e-9 or value > hi+1e-9:
            rejected += 1
        else:
            valid.append((indices,float(value),1.0))
    return valid,rejected


def observation_rows(current, history, w, h, scale, initial, local_guard=False):
    rows = [(indices,float(current.pixels[k]),ANCHOR_WEIGHT)
            for k, indices in footprints(w,h,scale,0,0)]
    accepted, reasons = [], {}
    local = {"tested":0,"rejected":0,"accepted":0}
    seen = {(0,0)}
    last = -1
    def reject(reason):
        reasons[reason] = reasons.get(reason,0)+1
    for frame in history:
        if not isinstance(frame,Observation):
            reject("invalid"); continue
        if not isinstance(frame.timestamp_ns,int) or frame.timestamp_ns <= last:
            reject("nonmonotonic"); continue
        last = frame.timestamp_ns
        if frame.epoch != current.epoch:
            reject("epoch_reset"); continue
        age = current.timestamp_ns-frame.timestamp_ns
        if age <= 0 or age > MAX_AGE_NS:
            reject("age"); continue
        if (not isinstance(frame.pixels,bytes) or len(frame.pixels) != w*h
                or type(frame.dx) is not int or type(frame.dy) is not int
                or abs(frame.dx) > scale*2 or abs(frame.dy) > scale*2):
            reject("invalid"); continue
        if (frame.dx,frame.dy) in seen:
            reject("duplicate_offset"); continue
        fp = footprints(w,h,scale,frame.dx,frame.dy)
        if len(fp) < max(4,w*h//2):
            reject("overlap"); continue
        errors = [abs(mean(initial[i] for i in indices)-frame.pixels[k])
                  for k,indices in fp]
        # Conservative frame-level discontinuity gate. Thresholds are
        # provisional code-value units, not a calibrated scene-cut detector.
        if median(errors) > 32 or sum(e > 64 for e in errors)/len(errors) > .4:
            reject("photometric_discontinuity"); continue
        if local_guard:
            valid, invalid = locally_valid_rows(current,frame,fp,w,scale)
            local["tested"] += len(fp)
            local["rejected"] += invalid
            if not valid:
                reject("local_infeasible"); continue
            local["accepted"] += len(valid)
        else:
            valid = [(indices,float(frame.pixels[k]),1.0) for k,indices in fp]
        seen.add((frame.dx,frame.dy))
        accepted.append((frame.dx,frame.dy))
        rows.extend(valid)
    return rows,accepted,reasons,local


def objective(values, initial, rows, area):
    cost = 0.0
    for indices,target,weight in rows:
        error = abs(sum(values[i] for i in indices)/area-target)
        loss = .5*error*error
        if weight != ANCHOR_WEIGHT and error > HUBER_DELTA:
            loss = HUBER_DELTA*(error-.5*HUBER_DELTA)
        cost += weight*area*loss
    return cost+.5*PRIOR_WEIGHT*sum((x-y)**2 for x,y in zip(values,initial))


def solve(current, history, w, h, scale, iterations=ITERATIONS, *, local_guard=False):
    if not isinstance(current,Observation):
        raise ValueError("Current observation required")
    validate(current.pixels,w,h,scale)
    if (w*h*scale*scale > MAX_PIXELS or len(history) > MAX_HISTORY
            or type(current.timestamp_ns) is not int or current.timestamp_ns < 0
            or current.dx != 0 or current.dy != 0
            or type(iterations) is not int or not 1 <= iterations <= ITERATIONS):
        raise ValueError("Invalid temporal SR contract or work bound")
    initial_bytes = reconstruct(current.pixels,w,h,scale,"bounded-projection")
    initial = list(map(float,initial_bytes))
    rows,accepted,reasons,local = observation_rows(current,history,w,h,scale,initial,local_guard)
    diagnostics = {"accepted_history":len(accepted),"accepted_offsets":accepted,
                   "rejected":reasons,"history_count":len(history),
                   "iterations":0,"initial_objective":None,"final_objective":None}
    if local_guard:
        diagnostics["local_observations"] = local
    if not accepted:
        return initial_bytes,diagnostics
    area = scale*scale
    # For box means, the scaled adjoint adds the residual to every footprint
    # pixel. Diagonal row-coverage normalization is an upper bound on the
    # corresponding quadratic majorizer; Huber influence limits outliers.
    coverage = [PRIOR_WEIGHT]*len(initial)
    for indices,_,weight in rows:
        for i in indices:
            coverage[i] += weight
    values = initial.copy()
    diagnostics["initial_objective"] = objective(values,initial,rows,area)
    for _ in range(iterations):
        correction = [PRIOR_WEIGHT*(base-v) for base,v in zip(initial,values)]
        for indices,target,weight in rows:
            error = target-sum(values[i] for i in indices)/area
            if weight != ANCHOR_WEIGHT:
                error = clamp(error,-HUBER_DELTA,HUBER_DELTA)
            update = weight*error
            for i in indices:
                correction[i] += update
        values = [clamp(v+.9*d/c,0,255)
                  for v,d,c in zip(values,correction,coverage)]
    diagnostics["iterations"] = iterations
    diagnostics["final_objective"] = objective(values,initial,rows,area)
    return quantize(values),diagnostics


def make_history(high, w, h, scale, epoch, current_time, condition):
    offsets = [(x,y) for y in range(scale) for x in range(scale) if x or y]
    history = []
    for i,(dx,dy) in enumerate(offsets):
        data = sample_registered(high,w,h,scale,dx,dy)
        stamp = current_time-(len(offsets)-i)*8_000_000
        frame_epoch = epoch
        if condition == "wrong_registration":
            # Deliberately swap the measured offsets, without changing samples.
            # Cyclic mapping never supplies the original offset.
            dx,dy = offsets[(i+1)%len(offsets)]
        elif condition == "local_occlusion":
            damaged = bytearray(data)
            for y in range(h//4,h//2):
                for x in range(w//4,w//2):
                    damaged[y*w+x] = 255-damaged[y*w+x]
            data = bytes(damaged)
        elif condition == "reset":
            frame_epoch -= 1
        elif condition != "registered":
            raise ValueError("Unknown condition")
        history.append(Observation(data,stamp,frame_epoch,dx,dy))
    return history


def evaluate(out=None, variants=(0,1)):
    w,h = 16,12
    conditions = ("registered","wrong_registration","local_occlusion","reset")
    results = []
    for scale in SCALES:
        ow,oh = w*scale,h*scale
        for name in SCENES:
            for variant in variants:
                high = scene(name,ow,oh,variant)
                low = box_downsample(high,ow,oh,scale)
                current = Observation(low,300_000_000,2)
                spatial = reconstruct(low,w,h,scale,"bounded-projection")
                prefix = f"{scale}x/{name}-{variant}"
                if out is not None:
                    write_pgm(out/prefix/"reference.pgm",ow,oh,high)
                    write_pgm(out/prefix/"current.pgm",w,h,low)
                    write_pgm(out/prefix/"spatial.pgm",ow,oh,spatial)
                for condition in ("spatial",)+conditions:
                    history = [] if condition == "spatial" else make_history(
                        high,w,h,scale,current.epoch,current.timestamp_ns,condition)
                    output,diag = solve(current,history,w,h,scale)
                    if condition == "reset" and output != spatial:
                        raise AssertionError("Reset must equal the spatial fallback")
                    metrics = image_metrics(high,output)
                    metrics["edge_mae"] = edge_mae(high,output,ow,oh)
                    metrics["current_observation_mae"] = image_metrics(
                        low,box_downsample(output,ow,oh,scale))["mae"]
                    results.append({"scale":scale,"scene":name,"variant":variant,
                                    "condition":condition,"input_sha256":digest(low),
                                    "reference_sha256":digest(high),
                                    "output_sha256":digest(output),
                                    "history":[{"offset":[f.dx,f.dy],"epoch":f.epoch,
                                                "timestamp_ns":f.timestamp_ns,
                                                "sha256":digest(f.pixels)} for f in history],
                                    "diagnostics":diag,**metrics})
                    if out is not None and condition != "spatial":
                        write_pgm(out/prefix/(condition+".pgm"),ow,oh,output)
                        for i,f in enumerate(history):
                            write_pgm(out/prefix/condition/f"history-{i:02}.pgm",w,h,f.pixels)
    summaries = []
    for scale in SCALES:
        for condition in ("spatial",)+conditions:
            rows = [r for r in results if r["scale"] == scale and r["condition"] == condition]
            item = {"scale":scale,"condition":condition,"count":len(rows)}
            for key in ("mae","rmse","psnr_db","ssim_global","edge_mae",
                        "current_observation_mae"):
                values = [r[key] for r in rows if r[key] is not None]
                item[key] = mean(values) if values else None
            item["accepted_history_mean"] = mean(r["diagnostics"]["accepted_history"] for r in rows)
            summaries.append(item)
    return {"schema":1,"domain":"8-bit grayscale code values",
            "registration":"externally provided integer output-grid offsets",
            "source_size":[w,h],"iterations":ITERATIONS,
            "results":results,"summaries":summaries}


def self_test():
    for scale in SCALES:
        w,h = 10,8
        ow,oh = w*scale,h*scale
        high = scene("texture",ow,oh,0)
        low = box_downsample(high,ow,oh,scale)
        current = Observation(low,300_000_000,2)
        baseline = reconstruct(low,w,h,scale,"bounded-projection")
        history = make_history(high,w,h,scale,2,current.timestamp_ns,"registered")
        output,d = solve(current,history,w,h,scale)
        assert d["accepted_history"] > 0
        assert d["final_objective"] <= d["initial_objective"]+1e-6,d
        assert len(output) == len(high)
        assert output != baseline
        # All history from a prior epoch is invalid, regardless of image content.
        reset = make_history(high,w,h,scale,2,current.timestamp_ns,"reset")
        output,d = solve(current,reset,w,h,scale)
        assert output == baseline and d["rejected"]["epoch_reset"] == len(reset)
        stale = Observation(low,1,2,1,0)
        assert solve(current,[stale],w,h,scale)[0] == baseline
        duplicate = Observation(low,290_000_000,2,0,0)
        assert solve(current,[duplicate],w,h,scale)[0] == baseline
        # A photometric discontinuity must not create persistent history.
        cut_current = Observation(bytes(w*h),300_000_000,2)
        cut = Observation(bytes([255]*(w*h)),290_000_000,2,1,0)
        output,d = solve(cut_current,[cut],w,h,scale)
        assert output == bytes(w*h*scale*scale)
        assert d["rejected"]["photometric_discontinuity"] == 1
        # Reject malformed geometry and excessive history before allocating.
        try:
            solve(current,[duplicate]*(MAX_HISTORY+1),w,h,scale)
        except ValueError:
            pass
        else:
            raise AssertionError("Excessive history accepted")
        # Footprint origin and sign must agree with the acquisition operator.
        small = bytes(range(ow*oh)) if ow*oh <= 256 else bytes(i%256 for i in range(ow*oh))
        sampled = sample_registered(small,w,h,scale,1,1)
        assert sampled[0] == round(mean(small[(1+j)*ow+1+i]
                                       for j in range(scale) for i in range(scale)))
    # Feasibility is exact for the synthetic rounded box model, even with
    # large shifts and arbitrary high-frequency structure. Exercise all
    # geometries and both signs, without passing the HR target to the guard.
    import random
    rng = random.Random(631)
    for scale in SCALES:
        w,h=8,6
        ow,oh=w*scale,h*scale
        high=bytes(rng.randrange(256) for _ in range(ow*oh))
        low=box_downsample(high,ow,oh,scale)
        current=Observation(low,300_000_000,2)
        for dx in range(1-scale,scale):
            for dy in range(1-scale,scale):
                fp=footprints(w,h,scale,dx,dy)
                frame=Observation(sample_registered(high,w,h,scale,dx,dy),
                                  290_000_000,2,dx,dy)
                valid,rejected=locally_valid_rows(current,frame,fp,w,scale)
                assert rejected==0 and len(valid)==len(fp)
        # One bright corrupted LR sample in a dark static field.
        current=Observation(bytes(w*h),300_000_000,2)
        damaged=bytearray(w*h)
        damaged[w+1]=255
        frame=Observation(bytes(damaged),290_000_000,2,1,0)
        output,diag=solve(current,[frame],w,h,scale,local_guard=True)
        assert output==bytes(ow*oh)
        assert diag["local_observations"]["rejected"]==1,diag
        assert diag["local_observations"]["accepted"]>0
        # The unguarded control really does receive the corrupted measurement.
        unguarded,_=solve(current,[frame],w,h,scale)
        assert any(unguarded)
    print("MotionFG temporal SR self-test passed: 2/3/4x registered observations, objective descent, reset, stale/duplicate/cut fallback and bounds.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    args = parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        report = evaluate(args.out)
        assert len(report["results"]) == 180
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",
                                           encoding="utf-8")
        for r in report["summaries"]:
            print("TEMPORAL_SR",json.dumps(r,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__ == "__main__":
    main()
