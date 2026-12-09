#!/usr/bin/env python3
"""Bounded source-anchored inverse gather reference; offline research only."""
from __future__ import annotations

import math
import motionfg_pull_fusion as pull
import motionfg_neural_fg as fg

MAX_RESIDUAL = .5
ITERATIONS = 3


def inverse_sample(image, field, mask, x, y, fraction, w, h, gw, gh):
    # Solve p + fraction * F(p) = q using source-domain motion and masks.
    taps, _ = pull.grid_taps(x, y, gw, gh)
    seeds = {(float(x), float(y))}
    for i, _ in taps:
        dx, dy, _ = field[i]
        seeds.add((x - fraction * dx, y - fraction * dy))
    best = None
    for sx, sy in sorted(seeds):
        for _ in range(ITERATIONS + 1):
            if not (0 <= sx <= w - 1 and 0 <= sy <= h - 1):
                break
            dx, dy, confidence = pull.sample_flow(field, sx, sy, gw, gh, True)
            source_taps, _ = pull.grid_taps(sx, sy, gw, gh)
            reliability = pull.clamp(confidence * sum(mask[i] * v for i, v in source_taps))
            ex, ey = x - fraction * dx, y - fraction * dy
            residual = math.hypot(ex - sx, ey - sy)
            if (residual < MAX_RESIDUAL and reliability > 1e-5
                    and 0 <= sx + dx <= w - 1 and 0 <= sy + dy <= h - 1):
                reliability *= 1 - residual / MAX_RESIDUAL
                key = (reliability, -residual, -math.hypot(sx - x, sy - y))
                if best is None or key > best[0]:
                    best = key, sx, sy
            if residual <= 1e-7:
                break
            sx, sy = ex, ey
    if best is None:
        return None
    key, sx, sy = best
    return pull.gather(image, sx, sy, w, h), key[0]


def render(pair, phase):
    if not math.isfinite(phase) or not 0 <= phase <= 1:
        raise ValueError("Invalid inverse-gather phase")
    a, b, w, h, gw, gh, f, r, ma, mb = pair
    if phase == 0 or a == b:
        return a
    if phase == 1:
        return b
    t = pull.clamp(phase, .001, .999)
    result = bytearray(w * h)
    for i in range(w * h):
        y, x = divmod(i, w)
        left = inverse_sample(a, f, ma, x, y, t, w, h, gw, gh)
        right = inverse_sample(b, r, mb, x, y, 1 - t, w, h, gw, gh)
        if left is None and right is None:
            result[i] = (a if t < .5 else b)[i]
            continue
        if left is None or right is None:
            result[i] = fg.code((left if left is not None else right)[0])
            continue
        va, ca = left
        vb, cb = right
        disagreement = pull.clamp(abs(va - vb) / max(va, vb, .02))
        agreement = 1 - pull.smoothstep(.08, .40, disagreement)
        if ca > cb * 1.15:
            cb *= agreement
        elif cb > ca * 1.15:
            ca *= agreement
        elif t < .5:
            cb *= agreement
        else:
            ca *= agreement
        wa, wb = (1 - t) * ca, t * cb
        result[i] = fg.code(va + (vb - va) * wb / (wa + wb))
    return bytes(result)
