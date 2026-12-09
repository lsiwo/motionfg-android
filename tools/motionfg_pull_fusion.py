#!/usr/bin/env python3
"""Independent gather-domain fusion research, not an Android deployment model.

The existing splat-trained MFG1 checkpoint must not be used for this feature
contract. The reference uses dense SAD sampled on a tile grid as a stand-in
for GLES motion; interpolation, reciprocal masks, validity, conflict gating
and linear-light gathering follow the existing shader's grayscale subset.
No oracle motion, training labels or scene metadata are used at inference.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random

import motionfg_neural_fg as fg

SCHEMA = "motionfg-pull-fusion-gray-sdr-v1"
TILE = 8
RANGE = fg.RADIUS
SEED = 91531
PHASES = (.25, 1 / 3, .5, 2 / 3, .75)
ALPHA, BETA, MIN_CONFIDENCE = 1.5, .04, .22


def clamp(x, lo=0., hi=1.):
    return max(lo, min(hi, x))


def smoothstep(lo, hi, value):
    v = clamp((value - lo) / (hi - lo))
    return v * v * (3 - 2 * v)


def grid_taps(x, y, gw, gh):
    gx = clamp((x - TILE / 2) / TILE, 0, gw - 1)
    gy = clamp((y - TILE / 2) / TILE, 0, gh - 1)
    x0, y0 = math.floor(gx), math.floor(gy)
    x1, y1 = min(x0 + 1, gw - 1), min(y0 + 1, gh - 1)
    fx, fy = gx - x0, gy - y0
    taps = ((y0 * gw + x0, (1 - fx) * (1 - fy)),
            (y0 * gw + x1, fx * (1 - fy)),
            (y1 * gw + x0, (1 - fx) * fy),
            (y1 * gw + x1, fx * fy))
    guide = (y0 if fy <= .5 else y1) * gw + (x0 if fx <= .5 else x1)
    return taps, guide


def sample_flow(field, x, y, gw, gh, edge_aware):
    taps, guide_index = grid_taps(x, y, gw, gh)
    guide = field[guide_index]
    scale = 1.5 + .08 * math.hypot(*guide[:2])
    total = 0.
    result = [0., 0., 0.]
    for i, weight in taps:
        dx, dy, confidence = field[i]
        if edge_aware:
            delta = (dx - guide[0]) ** 2 + (dy - guide[1]) ** 2
            weight *= (.05 + .95 * confidence) / (1 + 2 * delta / scale ** 2)
        total += weight
        for c, v in enumerate((dx, dy, confidence)):
            result[c] += weight * v
    return tuple(v / total for v in result) if total > 1e-5 else guide


def tile_field(a, b, w, h, gw, gh):
    dense = fg.match(a, b, w, h)
    return [dense[min(y * TILE + TILE // 2, h - 1) * w
                  + min(x * TILE + TILE // 2, w - 1)]
            for y in range(gh) for x in range(gw)]


def masks(field, reverse, w, h, gw, gh):
    out = []
    for i, (dx, dy, cf) in enumerate(field):
        y, x = divmod(i, gw)
        tx = min((x + .5) * TILE, w - 1) + dx
        ty = min((y + .5) * TILE, h - 1) + dy
        if not (0 <= tx <= w - 1 and 0 <= ty <= h - 1):
            out.append(0.)
            continue
        rx, ry, cr = sample_flow(reverse, tx, ty, gw, gh, False)
        residual = math.hypot(dx + rx, dy + ry)
        threshold = ALPHA + BETA * (math.hypot(dx, dy) + math.hypot(rx, ry))
        confidence = min(cf, cr)
        reliability = (confidence * clamp(1 - residual / threshold)
                       if confidence >= MIN_CONFIDENCE and residual <= threshold else 0.)
        # The existing GLES consistency owner stores normalized RGBA8 masks.
        out.append(round(255 * clamp(reliability)) / 255.)
    return out


def prepare(a, b, w, h):
    fg.validate_pair(a, b, w, h)
    gw, gh = (w + TILE - 1) // TILE, (h + TILE - 1) // TILE
    f, r = tile_field(a, b, w, h, gw, gh), tile_field(b, a, w, h, gw, gh)
    return a, b, w, h, gw, gh, f, r, masks(f, r, w, h, gw, gh), masks(r, f, w, h, gw, gh)


def gather(image, x, y, w, h):
    # Caller checks source bounds. Interpolation is in linear light.
    x0, y0 = math.floor(x), math.floor(y)
    x1, y1 = min(x0 + 1, w - 1), min(y0 + 1, h - 1)
    fx, fy = x - x0, y - y0
    v = fg.LINEAR
    top = (1 - fx) * v[image[y0 * w + x0]] + fx * v[image[y0 * w + x1]]
    bottom = (1 - fx) * v[image[y1 * w + x0]] + fx * v[image[y1 * w + x1]]
    # Match the shader's encode/decode round trip mathematically, not code quantization.
    return clamp((1 - fy) * top + fy * bottom)


def observations(pair, phase):
    a, b, w, h, gw, gh, f, r, ma, mb = pair
    t = clamp(phase, .001, .999)
    for i in range(w * h):
        y, x = divmod(i, w)
        dx, dy, cf = sample_flow(f, x, y, gw, gh, True)
        rx, ry, cr = sample_flow(r, x, y, gw, gh, True)
        taps, _ = grid_taps(x, y, gw, gh)
        ca = clamp(cf * sum(ma[j] * v for j, v in taps))
        cb = clamp(cr * sum(mb[j] * v for j, v in taps))
        ax, ay = x - t * dx, y - t * dy
        bx, by = x - (1 - t) * rx, y - (1 - t) * ry
        va = ca > 1e-5 and 0 <= ax <= w - 1 and 0 <= ay <= h - 1
        vb = cb > 1e-5 and 0 <= bx <= w - 1 and 0 <= by <= h - 1
        if not (va and vb):
            fixed = (gather(a, ax, ay, w, h) if va else
                     gather(b, bx, by, w, h) if vb else fg.LINEAR[(a if t < .5 else b)[i]])
            yield fixed, fixed, 0., None
            continue
        left = gather(a, ax, ay, w, h)
        right = gather(b, bx, by, w, h)
        disagreement = clamp(abs(left - right) / max(left, right, .02))
        agreement = 1 - smoothstep(.08, .40, disagreement)
        # Preserve the current shader's hard conflict exclusion. A learned
        # residual must never revive an occluded or otherwise excluded source.
        if ca > cb * 1.15:
            cb *= agreement
        elif cb > ca * 1.15:
            ca *= agreement
        elif t < .5:
            cb *= agreement
        else:
            ca *= agreement
        wa, wb = (1 - t) * ca, t * cb
        prior = wb / (wa + wb)
        features = None
        if 0 < prior < 1:
            # Distinct gather contract, with flow confidence in place of
            # splat coverage. Last feature is relative warped disagreement.
            features = (left, right, abs(left - right), ca, cb, cf, cr, t, prior,
                        clamp(math.hypot(dx, dy) / (RANGE * math.sqrt(2))),
                        clamp(math.hypot(rx, ry) / (RANGE * math.sqrt(2))), disagreement)
        yield left, right, prior, features


def validate_model(model):
    if not isinstance(model, dict) or model.get("schema") != SCHEMA:
        raise ValueError("Expected gather-domain fusion checkpoint")
    # The tensor shape is shared, but the schema and features are not.
    fg.validate_model(dict(model, schema=fg.SCHEMA))


def render(pair, model, t):
    if not math.isfinite(t) or not 0 <= t <= 1:
        raise ValueError("Invalid phase")
    if model is not None:
        validate_model(model)
    a, b = pair[:2]
    if t == 0 or a == b:
        return a
    if t == 1:
        return b
    return bytes(fg.code(va + (vb - va) *
                 (fg.forward(model, x, prior)[1] if model is not None and x is not None else prior))
                 for va, vb, prior, x in observations(pair, t))


def examples(seeds):
    # Reuse independently procedural scene definitions, but split by seed.
    w, h = 40, 24
    for seed in seeds:
        name, frames = fg.dataset(seed, w, h)
        pair = prepare(frames[0], frames[-1], w, h)
        # The existing source dataset provides exact labels for these three phases.
        for t, truth in zip(fg.PHASES, frames[1:-1]):
            yield seed, name, pair, t, truth


def rows(seeds):
    result = []
    for _, _, pair, t, truth in examples(seeds):
        for i, (va, vb, prior, x) in enumerate(observations(pair, t)):
            if x is not None and abs(va - vb) > 1e-4 and i % 3 == 0:
                result.append((va, vb, prior, x, fg.LINEAR[truth[i]]))
    return result


def train(out):
    training = rows(range(SEED, SEED + 12))
    validation = rows(range(SEED + 1000, SEED + 1006))
    if not training or not validation:
        raise ValueError("No supported ambiguous gather samples; do not export a model")
    model = dict(fg.init_model(), schema=SCHEMA)
    rng = random.Random(SEED)
    order = list(range(len(training)))
    trace = []
    for epoch in range(fg.EPOCHS + 1):
        trace.append(dict(epoch=epoch, train_mse=fg.loss(model, training),
                          validation_mse=fg.loss(model, validation)))
        if epoch < fg.EPOCHS:
            rng.shuffle(order)
            for i in order:
                fg.step(model, training[i], .08 / (1 + .15 * epoch))
    validate_model(model)
    cases = []
    for seed, name, pair, t, truth in examples(range(SEED + 2000, SEED + 2009)):
        for label, candidate in (("analytic", None), ("learned", model)):
            image = render(pair, candidate, t)
            cases.append(dict(seed=seed, scene=name, phase=t, mode=label,
                              sha256=hashlib.sha256(image).hexdigest(),
                              **fg.image_metrics(truth, image)))
    raw = (json.dumps(model, sort_keys=True, separators=(",", ":"), allow_nan=False) + "\n").encode()
    out.mkdir(parents=True, exist_ok=True)
    (out / "model.json").write_bytes(raw)
    report = dict(schema=SCHEMA, scope="offline-gray-gather-tile-reference",
                  model_sha256=hashlib.sha256(raw).hexdigest(), training_rows=len(training),
                  validation_rows=len(validation), train_seeds=[SEED, SEED + 11],
                  validation_seeds=[SEED + 1000, SEED + 1005],
                  test_seeds=[SEED + 2000, SEED + 2008], training_trace=trace, cases=cases)
    (out / "report.json").write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    print("PULL_FUSION", json.dumps(dict(training_rows=len(training),
          validation_rows=len(validation), initial=trace[0], final=trace[-1],
          model_sha256=report["model_sha256"]), sort_keys=True))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    train(parser.parse_args().out)
