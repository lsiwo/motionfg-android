#!/usr/bin/env python3
"""Offline MFM1 motion-estimator screen against the analytic SAD matcher.

Includes held-out translation-family cases and synthetic affine/blur stress.
This is deterministic CPU evidence, not a GLES/device benchmark.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random
import statistics
import sys

from motionfg_neural_fg import match
from motionfg_learned_motion import binary_model, learned_match, validate

WIDTH, HEIGHT = 32, 24
SEEDS = (92173, 92174, 92175)
MOTIONS = ((2, -1), (-3, 2), (1, 3))
TRANSLATION_CASES = (
    ("random-clean", "noise", 1.0, 0, 1, False, False, "synthetic-stress"),
    ("diagonal", "diagonal", 1.0, 0, 1, False, False, "synthetic-stress"),
    ("periodic-checker", "checker", 1.0, 0, 0, False, False, "synthetic-stress"),
    ("low-texture", "flat", 1.0, 0, 1, False, False, "synthetic-stress"),
    ("structured-edges", "edges", 1.0, 0, 1, False, False, "synthetic-stress"),
    ("gain-offset-noise", "noise", 1.15, -12, 2, False, False, "photometric-range-overlap"),
    ("global-flash", "diagonal", 1.0, 36, 1, False, False, "photometric-range-overlap; stress-texture"),
    ("partial-occlusion", "particles", 1.0, 0, 1, True, False, "synthetic-stress"),
    ("target-motion-blur", "noise", 1.0, 0, 1, False, True, "synthetic-stress"),
)
AFFINE_CASES = (
    ("rotation-7deg", "diagonal", 1.0, 7.0),
    ("scale-1.08", "noise", 1.08, 0.0),
)
MIN_GAIN = 0.01
REGRESSION_SLACK = 0.05


def clamp8(value: float) -> int:
    return max(0, min(255, int(round(value))))


def make_source(pattern: str, seed: int) -> bytes:
    rng = random.Random(seed)
    pixels = []
    particles = [(rng.randrange(2, WIDTH-2), rng.randrange(2, HEIGHT-2),
                  rng.randrange(1, 3), rng.choice((-75, 75)))
                 for _ in range(18)]
    for y in range(HEIGHT):
        for x in range(WIDTH):
            if pattern == "noise":
                value = rng.randrange(12, 244)
            elif pattern == "diagonal":
                value = 128 + 56*math.sin(.23*x+.37*y) + 43*math.cos(.31*x-.18*y)
                value += rng.randint(-5, 5)
            elif pattern == "checker":
                value = (220 if ((x//3+y//3)&1) else 35) + rng.randint(-4, 4)
            elif pattern == "flat":
                value = 128 + rng.randint(-2, 2)
            elif pattern == "edges":
                edge = (x % 9 < 2) or (y % 7 < 2) or (10 <= x < 13 and 7 <= y < 19)
                value = (215 if edge else 35) + rng.randint(-4, 4)
            elif pattern == "particles":
                value = 116 + rng.randint(-7, 7)
                for px, py, radius, delta in particles:
                    if (x-px)**2+(y-py)**2 <= radius*radius:
                        value += delta
            else:
                raise ValueError("unknown synthetic pattern")
            pixels.append(clamp8(value))
    return bytes(pixels)


def box_blur(image: bytes) -> bytes:
    output = []
    for y in range(HEIGHT):
        for x in range(WIDTH):
            values = [image[min(HEIGHT-1,max(0,y+j))*WIDTH
                            + min(WIDTH-1,max(0,x+i))]
                      for j in (-1,0,1) for i in (-1,0,1)]
            output.append(clamp8(sum(values)/9.0))
    return bytes(output)


def make_translation_pair(pattern: str, gain: float, offset: int, noise: int,
                          occlusion: bool, blur: bool, seed: int, dx: int, dy: int):
    rng = random.Random(seed+50000)
    source = make_source(pattern, seed)
    target = []
    ox0, oy0, ox1, oy1 = WIDTH//2-3, HEIGHT//2-3, WIDTH//2+4, HEIGHT//2+4
    for y in range(HEIGHT):
        for x in range(WIDTH):
            sx, sy = x-dx, y-dy
            value = source[sy*WIDTH+sx] if 0 <= sx < WIDTH and 0 <= sy < HEIGHT else rng.randrange(256)
            value = clamp8(gain*value + offset + rng.randint(-noise, noise))
            if occlusion and ox0 <= x < ox1 and oy0 <= y < oy1:
                value = rng.randrange(256)
            target.append(value)
    target_bytes = bytes(target)
    if blur:
        target_bytes = box_blur(target_bytes)
    return source, target_bytes, lambda x,y:(float(dx),float(dy)), \
        (ox0,oy0,ox1,oy1) if occlusion else None


def bilinear(image: bytes, x: float, y: float, rng: random.Random) -> int:
    if x < 0 or y < 0 or x > WIDTH-1 or y > HEIGHT-1:
        return rng.randrange(256)
    x0,y0=math.floor(x),math.floor(y)
    x1,y1=min(WIDTH-1,x0+1),min(HEIGHT-1,y0+1)
    fx,fy=x-x0,y-y0
    a=image[y0*WIDTH+x0]*(1-fx)+image[y0*WIDTH+x1]*fx
    b=image[y1*WIDTH+x0]*(1-fx)+image[y1*WIDTH+x1]*fx
    return clamp8(a*(1-fy)+b*fy)


def make_affine_pair(pattern: str, scale: float, angle_deg: float, seed: int):
    rng=random.Random(seed+90000)
    source=make_source(pattern,seed)
    theta=math.radians(angle_deg)
    c,s=math.cos(theta),math.sin(theta)
    cx,cy=(WIDTH-1)/2.0,(HEIGHT-1)/2.0
    target=[]
    for y in range(HEIGHT):
        for x in range(WIDTH):
            ux,uy=x-cx,y-cy
            sx=cx+(c*ux+s*uy)/scale
            sy=cy+(-s*ux+c*uy)/scale
            target.append(bilinear(source,sx,sy,rng))
    def flow(x: int,y: int):
        ux,uy=x-cx,y-cy
        tx=cx+scale*(c*ux-s*uy)
        ty=cy+scale*(s*ux+c*uy)
        return tx-x,ty-y
    return source,bytes(target),flow,None


def affine_patch_is_valid(x: int, y: int, scale: float, angle_deg: float) -> bool:
    """Require every target 3x3 sample to map inside the source image."""
    theta=math.radians(angle_deg)
    c,s=math.cos(theta),math.sin(theta)
    cx,cy=(WIDTH-1)/2.0,(HEIGHT-1)/2.0
    for j in (-1,0,1):
        for i in (-1,0,1):
            ux,uy=(x+i)-cx,(y+j)-cy
            sx=cx+(c*ux+s*uy)/scale
            sy=cy+(-s*ux+c*uy)/scale
            if not (0.0<=sx<=WIDTH-1 and 0.0<=sy<=HEIGHT-1):
                return False
    return True


def patch_std(image: bytes, x: int, y: int) -> float:
    values = [image[(y+j)*WIDTH+x+i] for j in (-1, 0, 1) for i in (-1, 0, 1)]
    avg = sum(values)/9.0
    return math.sqrt(sum((v-avg)**2 for v in values)/9.0)/255.0


def percentile95(values: list[float]) -> float:
    ordered = sorted(values)
    return ordered[max(0, math.ceil(.95*len(ordered))-1)]


def summarize(errors: list[float], exact: int) -> dict:
    if not errors:
        return {"valid_pixels": 0, "mean_epe_px": None, "p95_epe_px": None,
                "exact_rate": None}
    return {"valid_pixels": len(errors), "mean_epe_px": statistics.fmean(errors),
            "p95_epe_px": percentile95(errors), "exact_rate": exact/len(errors)}


def decide(baseline_mean: float, learned_mean: float,
           baseline_p95: float, learned_p95: float,
           scene_pairs: list[tuple[float, float, float, float, float, float]]) -> dict:
    gain = ((baseline_mean-learned_mean)/baseline_mean) if baseline_mean > 0 else 0.0
    regressions = sum(1 for base, candidate, _, _, _, _ in scene_pairs
                      if candidate > base + max(.02, base*REGRESSION_SLACK))
    p95_case_regressions = sum(1 for _, _, base, candidate, _, _ in scene_pairs
                               if candidate > base + max(.02, base*REGRESSION_SLACK))
    exact_rate_regressions = sum(1 for _, _, _, _, base, candidate in scene_pairs
                                 if candidate < base - .02)
    p95_regression = learned_p95 > baseline_p95 + max(.02, baseline_p95*REGRESSION_SLACK)
    passed = (gain >= MIN_GAIN and regressions == 0
              and p95_case_regressions == 0 and exact_rate_regressions == 0
              and not p95_regression)
    return {"relative_mean_epe_gain": gain, "regressed_cases": regressions,
            "p95_regressed_cases": p95_case_regressions,
            "exact_rate_regressed_cases": exact_rate_regressions,
            "p95_regression": p95_regression,
            "decision": "PASS_RESEARCH_ONLY" if passed else "KEEP_ANALYTIC"}


def audit(model: dict) -> dict:
    validate(model)
    binary = binary_model(model)
    all_baseline, all_learned = [], []
    case_rows = []
    ambiguous_total = out_of_bounds_total = occluded_total = 0
    cases = list(TRANSLATION_CASES) + [
        (name,pattern,scale,angle) for name,pattern,scale,angle in AFFINE_CASES
    ]
    for case_index, case in enumerate(cases):
        name=case[0]
        baseline_errors, learned_errors = [], []
        baseline_exact = learned_exact = ambiguous = out_of_bounds = occluded = 0
        for seed_index, seed in enumerate(SEEDS):
            affine_params=None
            if case_index < len(TRANSLATION_CASES):
                _,pattern,gain,offset,noise,has_occlusion,blur,domain=case
                dx,dy=MOTIONS[(seed+case_index)%len(MOTIONS)]
                source,target,flow,occ=make_translation_pair(
                    pattern,gain,offset,noise,has_occlusion,blur,
                    seed+case_index*100,dx,dy)
            else:
                _,pattern,scale,angle=case
                domain="out-of-distribution-affine"
                affine_params=(scale,angle)
                source,target,flow,occ=make_affine_pair(
                    pattern,scale,angle,seed+case_index*100)
            baseline = match(source, target, WIDTH, HEIGHT)
            learned = learned_match(source, target, WIDTH, HEIGHT, model)
            for y in range(1, HEIGHT-1):
                for x in range(1, WIDTH-1):
                    dx,dy=flow(x,y)
                    tx,ty=round(x+dx),round(y+dy)
                    if not (1 <= tx < WIDTH-1 and 1 <= ty < HEIGHT-1):
                        out_of_bounds += 1
                        continue
                    if affine_params is not None and not affine_patch_is_valid(
                            tx,ty,affine_params[0],affine_params[1]):
                        out_of_bounds += 1
                        continue
                    if occ is not None:
                        ox0, oy0, ox1, oy1 = occ
                        if any(ox0 <= tx+i < ox1 and oy0 <= ty+j < oy1
                               for i in (-1,0,1) for j in (-1,0,1)):
                            occluded += 1
                            continue
                    if patch_std(source, x, y) < .025:
                        ambiguous += 1
                        continue
                    k = y*WIDTH+x
                    bx, by, _ = baseline[k]
                    lx, ly, _ = learned[k]
                    eb = math.hypot(bx-dx, by-dy)
                    el = math.hypot(lx-dx, ly-dy)
                    baseline_errors.append(eb)
                    learned_errors.append(el)
                    baseline_exact += int(bx==round(dx) and by==round(dy))
                    learned_exact += int(lx==round(dx) and ly==round(dy))
        ambiguous_total += ambiguous
        out_of_bounds_total += out_of_bounds
        occluded_total += occluded
        b = summarize(baseline_errors, baseline_exact)
        m = summarize(learned_errors, learned_exact)
        case_rows.append({"case": name, "domain": domain, "baseline": b, "mfm1": m})
        all_baseline.extend(baseline_errors)
        all_learned.extend(learned_errors)

    baseline = summarize(all_baseline, sum(
        row["baseline"]["exact_rate"]*row["baseline"]["valid_pixels"]
        for row in case_rows if row["baseline"]["valid_pixels"]))
    learned = summarize(all_learned, sum(
        row["mfm1"]["exact_rate"]*row["mfm1"]["valid_pixels"]
        for row in case_rows if row["mfm1"]["valid_pixels"]))
    pairs = [(row["baseline"]["mean_epe_px"], row["mfm1"]["mean_epe_px"],
              row["baseline"]["p95_epe_px"], row["mfm1"]["p95_epe_px"],
              row["baseline"]["exact_rate"], row["mfm1"]["exact_rate"])
             for row in case_rows if row["baseline"]["valid_pixels"]]
    decision = decide(baseline["mean_epe_px"], learned["mean_epe_px"],
                      baseline["p95_epe_px"], learned["p95_epe_px"], pairs)
    return {
        "schema": 2,
        "candidate": "MFM1 learned patch ranking",
        "baseline_algorithm": "bounded analytic SAD patch matcher",
        "model_sha256": hashlib.sha256(binary).hexdigest(),
        "model_bytes": len(binary),
        "scope": "synthetic procedural CPU flow-EPE screen; translation-family and affine/blur stress; not GLES or device performance",
        "dimensions": [WIDTH, HEIGHT],
        "seeds": list(SEEDS),
        "case_count": len(cases),
        "baseline": baseline,
        "mfm1": learned,
        "ambiguous_low_texture_pixels_excluded": ambiguous_total,
        "out_of_bounds_pixels_excluded": out_of_bounds_total,
        "occluded_pixels_excluded": occluded_total,
        "cases": case_rows,
        "admission": decision,
        "limitations": [
            "Audit texture generators and scenes are separate from training; gain/offset/noise ranges overlap the training augmentation in two cases.",
            "Affine rotation/scale and target blur are synthetic stress cases, not real game footage.",
            "No HDR, temporal display cadence or user-perceived artifact test.",
            "No GLES shader execution, Adreno/Mali measurement, latency, energy or thermal measurement.",
            "A passing synthetic screen remains research-only and does not close Gate 3."
        ]
    }


def self_test() -> None:
    good = decide(1.0, .8, 2.0, 1.8, [(1.0,.9,2.0,1.8,.9,.9),(1.0,.9,2.0,1.8,.9,.9)])
    assert good["decision"] == "PASS_RESEARCH_ONLY"
    bad_scene = decide(1.0, .8, 2.0, 1.8, [(1.0,.9,2.0,1.8,.9,.9),(1.0,1.2,2.0,1.8,.9,.9)])
    assert bad_scene["decision"] == "KEEP_ANALYTIC"
    bad_case_tail = decide(1.0, .8, 2.0, 1.8, [(1.0,.9,2.0,1.8,.9,.9),(1.0,.9,2.0,2.2,.9,.9)])
    assert bad_case_tail["decision"] == "KEEP_ANALYTIC"
    bad_exact_rate = decide(1.0, .8, 2.0, 1.8, [(1.0,.9,2.0,1.8,.9,.9),(1.0,.9,2.0,1.8,.9,.87)])
    assert bad_exact_rate["decision"] == "KEEP_ANALYTIC"
    bad_tail = decide(1.0, .8, 2.0, 2.2, [(1.0,.9,2.0,1.8,.9,.9),(1.0,.9,2.0,1.8,.9,.9)])
    assert bad_tail["decision"] == "KEEP_ANALYTIC"
    no_gain = decide(1.0, .995, 2.0, 1.9, [(1.0,.99,2.0,1.9,.9,.9),(1.0,1.0,2.0,1.9,.9,.9)])
    assert no_gain["decision"] == "KEEP_ANALYTIC"
    print("MFM1_MOTION_AUDIT: 6 admission fixtures passed", flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        self_test()
    if args.model is not None or args.out is not None:
        if args.model is None or args.out is None:
            parser.error("--model and --out must be supplied together")
        model = json.loads(args.model.read_text(encoding="utf-8"))
        report = audit(model)
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps(report, indent=2, allow_nan=False)+"\n",
                            encoding="utf-8")
        print("MFM1_MOTION_AUDIT", json.dumps({
            "decision": report["admission"]["decision"],
            "baseline_mean_epe_px": report["baseline"]["mean_epe_px"],
            "mfm1_mean_epe_px": report["mfm1"]["mean_epe_px"],
            "valid_pixels": report["baseline"]["valid_pixels"],
            "model_sha256": report["model_sha256"]
        }, sort_keys=True), flush=True)
    elif not args.self_test:
        parser.error("Provide --model/--out or --self-test")
    return 0


if __name__ == "__main__":
    sys.exit(main())
