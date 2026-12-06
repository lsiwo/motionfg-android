#!/usr/bin/env python3
"""Independent quality-first grayscale spatial SR reference and controls.

No Android runtime, model weights, motion vectors or high-resolution reference
are supplied to reconstruction. Box projection is an explicit assumed image
formation model, not an assertion about DLSS or arbitrary captured images.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

from motionfg_benchmark import image_metrics, edge_mae, write_pgm

MODES = ("nearest", "bilinear", "bicubic", "lanczos3", "bounded-projection")
SCALES = (2, 3, 4)
SCENES = ("slanted_edge", "fine_lines", "glyphs", "radial", "texture", "smooth")
DEGRADATIONS = ("box", "blur_box")
MAX_OUTPUT_PIXELS = 262144


def clamp(x, lo, hi):
    return min(hi, max(lo, x))


def quantize(values):
    return bytes(round(clamp(v, 0, 255)) for v in values)


def validate(low, w, h, scale):
    if (not isinstance(low, bytes) or w < 1 or h < 1 or len(low) != w*h
            or scale not in SCALES or w*h*scale*scale > MAX_OUTPUT_PIXELS):
        raise ValueError("Invalid or excessive SR input")


def sinc(x):
    return 1.0 if abs(x) < 1e-12 else math.sin(math.pi*x)/(math.pi*x)


def kernel(mode, x):
    x = abs(x)
    if mode == "bilinear":
        return max(0.0, 1-x)
    if mode == "bicubic":
        if x < 1:
            return 1.5*x**3-2.5*x*x+1
        if x < 2:
            return -.5*x**3+2.5*x*x-4*x+2
        return 0.0
    if mode == "lanczos3":
        return sinc(x)*sinc(x/3) if x < 3 else 0.0
    raise ValueError("Unknown resampling kernel")


def axis_weights(n, scale, mode):
    radius = {"bilinear": 1, "bicubic": 2, "lanczos3": 3}[mode]
    result = []
    for pos in range(n*scale):
        u = (pos+.5)/scale-.5
        base = math.floor(u)
        merged = {}
        for j in range(base-radius+1, base+radius+1):
            k = clamp(j, 0, n-1)
            merged[k] = merged.get(k, 0.0)+kernel(mode, u-j)
        total = sum(merged.values())
        result.append(tuple((k, v/total) for k, v in merged.items()))
    return result


def interpolate(low, w, h, scale, mode):
    ow, oh = w*scale, h*scale
    if mode == "nearest":
        return [float(low[(y//scale)*w+x//scale])
                for y in range(oh) for x in range(ow)]
    wx, wy = axis_weights(w, scale, mode), axis_weights(h, scale, mode)
    horizontal = [sum(low[y*w+k]*v for k, v in weights)
                  for y in range(h) for weights in wx]
    return [sum(horizontal[k*ow+x]*v for k, v in weights)
            for weights in wy for x in range(ow)]


def project_box(initial, low, w, h, scale):
    """L2 projection onto a per-block mean and local intensity interval.

    Given candidate z, solve min ||x-z||^2 with mean(x)=observed LR value
    and local range constraints, independently for each box footprint.
    The solution is clip(z+lambda, lo, hi); bisection solves lambda.
    The local interval uses only observed LR values, suppressing ringing
    at the cost of possibly suppressing unrecoverable fine contrast.
    """
    ow = w*scale
    result = initial.copy()
    for ly in range(h):
        for lx in range(w):
            target = low[ly*w+lx]
            neighborhood = [low[y*w+x]
                            for y in range(max(0,ly-1), min(h,ly+2))
                            for x in range(max(0,lx-1), min(w,lx+2))]
            lo, hi = min(neighborhood), max(neighborhood)
            indices = [(ly*scale+y)*ow+lx*scale+x
                       for y in range(scale) for x in range(scale)]
            if target == lo or target == hi:
                for i in indices:
                    result[i] = float(target)
                continue
            values = [initial[i] for i in indices]
            left, right = lo-max(values), hi-min(values)
            for _ in range(30):
                mid = .5*(left+right)
                if mean(clamp(v+mid, lo, hi) for v in values) < target:
                    left = mid
                else:
                    right = mid
            shift = .5*(left+right)
            for i, v in zip(indices, values):
                result[i] = clamp(v+shift, lo, hi)
    return result


def reconstruct(low, w, h, scale, mode):
    validate(low, w, h, scale)
    if mode not in MODES:
        raise ValueError("Unknown reconstruction mode")
    initial = interpolate(low, w, h, scale,
                          "lanczos3" if mode == "bounded-projection" else mode)
    if mode == "bounded-projection":
        initial = project_box(initial, low, w, h, scale)
    return quantize(initial)


def box_downsample(high, w, h, scale):
    if (w%scale or h%scale or len(high) != w*h):
        raise ValueError("Invalid box input")
    return quantize(mean(high[(y+dy)*w+x+dx]
                         for dy in range(scale) for dx in range(scale))
                    for y in range(0,h,scale) for x in range(0,w,scale))


def degrade(high, w, h, scale, kind):
    if kind == "blur_box":
        # Explicit mismatched PSF: separable [1,2,1]/4, clamp borders.
        horizontal = [(high[y*w+max(0,x-1)]+2*high[y*w+x]
                       +high[y*w+min(w-1,x+1)])/4
                      for y in range(h) for x in range(w)]
        high = [(horizontal[max(0,y-1)*w+x]+2*horizontal[y*w+x]
                 +horizontal[min(h-1,y+1)*w+x])/4
                for y in range(h) for x in range(w)]
    elif kind != "box":
        raise ValueError("Unknown degradation")
    return box_downsample(high,w,h,scale)


def scene(name, w, h, variant):
    """Analytic HR only for dataset construction and evaluation."""
    phase = 0.37 + variant*0.61
    def sample(x, y):
        u, v = x/w, y/h
        if name == "slanted_edge":
            return 36 if x < w*.37 + .46*y + phase else 216
        if name == "fine_lines":
            return 220 if ((x+.31*y+phase)%7 < 1.4
                           or (y-.19*x+phase)%11 < 1.1) else 32
        if name == "glyphs":
            # Thin synthetic glyph strokes, not an OCR or semantic metric.
            gx, gy = (x+phase)%13, (y+phase)%17
            on = ((2 < gx < 3.4 or 9 < gx < 10.4) and 3 < gy < 13
                  or 2 < gx < 10.4 and (3 < gy < 4.4 or 7 < gy < 8.4))
            return 235 if on else 24 + 28*u
        if name == "radial":
            angle = math.atan2(v-.5,u-.5)
            return 126 + 93*math.cos(19*angle+phase)
        if name == "texture":
            return 128+42*math.sin(31*u+17*v+phase)+37*math.cos(71*u-53*v)
        if name == "smooth":
            return 28+160*u+30*v+12*math.sin(9*v+phase)
        raise ValueError("Unknown scene")
    # Four subpixel samples per axis to avoid treating aliased HR samples as truth.
    return quantize(mean(sample(x+(sx+.5)/4, y+(sy+.5)/4)
                         for sy in range(4) for sx in range(4))
                    for y in range(h) for x in range(w))


def local_range_violation(low, w, h, scale, output):
    ow = w*scale
    count, excess = 0, 0
    for y in range(h*scale):
        for x in range(ow):
            lx, ly = x//scale, y//scale
            values = [low[j*w+i] for j in range(max(0,ly-1),min(h,ly+2))
                      for i in range(max(0,lx-1),min(w,lx+2))]
            v = output[y*ow+x]
            d = max(0, min(values)-v, v-max(values))
            count += d > 0
            excess += d
    return {"range_violation_fraction": count/len(output),
            "range_excess_mae": excess/len(output)}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def evaluate(out=None, variants=(0, 1)):
    # Fixed independent variants; not a natural-image held-out dataset.
    w, h = 24, 18
    results = []
    for scale in SCALES:
        ow, oh = w*scale, h*scale
        for name in SCENES:
            for variant in variants:
                high = scene(name,ow,oh,variant)
                for degradation in DEGRADATIONS:
                    low = degrade(high,ow,oh,scale,degradation)
                    key = f"{scale}x/{name}-{variant}/{degradation}"
                    if out is not None:
                        write_pgm(out/key/"reference.pgm",ow,oh,high)
                        write_pgm(out/key/"input.pgm",w,h,low)
                    for mode in MODES:
                        predicted = reconstruct(low,w,h,scale,mode)
                        metrics = image_metrics(high,predicted)
                        metrics["edge_mae"] = edge_mae(high,predicted,ow,oh)
                        metrics["observation_mae"] = image_metrics(
                            low,box_downsample(predicted,ow,oh,scale))["mae"]
                        metrics.update(local_range_violation(low,w,h,scale,predicted))
                        results.append({"scene": name,"variant": variant,
                                        "scale": scale,"degradation": degradation,
                                        "mode": mode,"input_sha256": digest(low),
                                        "reference_sha256": digest(high),
                                        "candidate_sha256": digest(predicted),**metrics})
                        if out is not None:
                            write_pgm(out/key/(mode+".pgm"),ow,oh,predicted)
    summaries = []
    keys = ("mae","rmse","psnr_db","ssim_global","edge_mae",
            "observation_mae","range_violation_fraction","range_excess_mae")
    for mode in MODES:
        for scale in SCALES:
            for degradation in DEGRADATIONS:
                rows = [r for r in results if r["mode"] == mode
                        and r["scale"] == scale and r["degradation"] == degradation]
                summary = {"mode":mode,"scale":scale,"degradation":degradation,
                           "count":len(rows)}
                for metric in keys:
                    values = [r[metric] for r in rows if r[metric] is not None]
                    summary[metric] = mean(values) if values else None
                summaries.append(summary)
    return {"schema":1,"domain":"8-bit grayscale code values",
            "source_size":[w,h],"variants":list(variants),
            "observation_metric":"assumed box model, even for blur_box",
            "results":results,"summaries":summaries}


def self_test():
    for scale in SCALES:
        for mode in MODES:
            assert reconstruct(bytes([77]*6),3,2,scale,mode) == bytes([77]*6*scale*scale)
            assert reconstruct(bytes([253]),1,1,scale,mode) == bytes([253]*scale*scale)
        low = bytes([0,17,255,42,128,201])
        result = reconstruct(low,3,2,scale,"bounded-projection")
        error = image_metrics(low,box_downsample(result,3*scale,2*scale,scale))["mae"]
        assert error <= .5, (scale,error)
        assert local_range_violation(low,3,2,scale,result)["range_violation_fraction"] == 0
    for bad in ((b"",1,1,2),(b"1",1,1,5),(bytes(512*512),512,512,4)):
        try:
            reconstruct(*bad,"bilinear")
        except ValueError:
            pass
        else:
            raise AssertionError("Invalid SR input accepted")
    report = evaluate(variants=(0,))
    assert len(report["results"]) == len(MODES)*len(SCALES)*len(SCENES)*len(DEGRADATIONS)
    for r in report["results"]:
        if r["mode"] == "bounded-projection":
            assert r["observation_mae"] <= .5
            assert r["range_violation_fraction"] == 0
    print("MotionFG spatial SR self-test passed: scales 2/3/4, constant preservation, box consistency, local bounds, limits and two degradation models.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--out",type=Path)
    args = parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        report = evaluate(args.out)
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",
                                           encoding="utf-8")
        for r in report["summaries"]:
            print("SR_BENCHMARK",json.dumps(r,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__ == "__main__":
    main()
