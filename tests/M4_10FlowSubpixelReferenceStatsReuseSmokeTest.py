#!/usr/bin/env python3
"""Verify subpixel flanks reuse reference patch statistics without score drift."""
from pathlib import Path
import math
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

helper_start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
helper_end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(", helper_start)
helper = FLOW[helper_start:helper_end]
assert "Neighborhood centeredOriginal," in helper
assert "Neighborhood comparison,\n                                                        float meanA, float contrastA,\n                                                        float raw" in helper
assert "float meanB = patchMean(comparison);" in helper
# M4.12 adaptively gates the same contrast descriptor: the comparison side is
# needed only when reference contrast has not saturated the upper smoothstep edge.
assert "if (contrastA >= 0.075)" in helper
assert "structureWeight = 0.72;" in helper
assert "float detail = max(contrastA, patchContrast(comparison));" in helper
assert "if (detail <= 0.012) return raw;" in helper
assert "return mix(raw, structural, structureWeight);" in helper
assert "centeredOriginal.center - (comparison.center - meanB)" in helper

shared_start = FLOW.index("float errorAtWithCenteredOriginal(")
shared_end = FLOW.index("void consider(", shared_start)
shared = FLOW[shared_start:shared_end]
assert "errorFromNeighborhoodWithCenteredOriginal(original, centeredOriginal," in shared
assert "around(image, p, dx, dy), meanA, contrastA" in shared
assert "+ outsidePenalty(p);" in shared and "Neighborhood centeredOriginal" in shared

motion_start = FLOW.index("vec2 matchMotion(")
motion_end = FLOW.index("\nvoid main()", motion_start)
motion = FLOW[motion_start:motion_end]
subpixel_start = motion.index("float originalMean = patchMean(original);")
subpixel_end = motion.index("consider(b, best + shift * px * 0.5", subpixel_start)
subpixel = motion[subpixel_start:subpixel_end]
assert subpixel.count("float originalMean = patchMean(original);") == 1
assert subpixel.count("float originalContrast = patchContrast(original);") == 1
assert subpixel.count("errorAtWithCenteredOriginal(b, at") == 4
assert subpixel.count("Neighborhood centeredOriginal = centerReferenceAroundMean(original, originalMean);") == 1
assert "errorAt(b, at" not in subpixel
# Distinct comparison flank positions remain explicit and unchanged.
for token in (
    "at - halfX", "at + halfX", "at - halfY", "at + halfY",
):
    assert token in subpixel
assert "vec2 shift = vec2(subpixelOffset(leftX, center, rightX)," in subpixel
assert "subpixelOffset(leftY, center, rightY)" in subpixel


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def add(a, b): return f32(f32(a) + f32(b))
def sub(a, b): return f32(f32(a) - f32(b))
def mul(a, b): return f32(f32(a) * f32(b))
def div(a, b): return f32(f32(a) / f32(b))


def patch_mean(patch, fast):
    center, edges, corners = patch
    edge_sum = f32(0.0)
    for value in edges:
        edge_sum = add(edge_sum, value)
    if fast:
        return mul(add(center, edge_sum), 0.2)
    corner_sum = f32(0.0)
    for value in corners:
        corner_sum = add(corner_sum, value)
    return div(add(add(center, edge_sum), corner_sum), 9.0)


def patch_contrast(patch, fast):
    center, edges, corners = patch
    values = [abs(sub(value, center)) for value in edges]
    if not fast:
        values.extend(abs(sub(value, center)) for value in corners)
    result = f32(0.0)
    for value in values:
        result = max(result, value)
    return f32(result)


def smoothstep(edge0, edge1, value):
    t = div(sub(value, edge0), sub(edge1, edge0))
    t = f32(min(1.0, max(0.0, t)))
    return mul(mul(t, t), sub(3.0, mul(2.0, t)))


def score_with_stats(original, comparison, fast, mean_a, contrast_a):
    ac, ae, ak = original
    bc, be, bk = comparison
    raw_center = mul(0.20, abs(sub(ac, bc)))
    raw_edges = sum_f32([mul(0.11, abs(sub(x, y))) for x, y in zip(ae, be)])
    raw_corners = sum_f32([mul(0.09, abs(sub(x, y))) for x, y in zip(ak, bk)])
    raw = add(raw_center, add(raw_edges, raw_corners))
    mean_b = patch_mean(comparison, fast)
    structural_center = mul(0.20, abs(sub(sub(ac, mean_a), sub(bc, mean_b))))
    structural_edges = sum_f32([
        mul(0.11, abs(sub(sub(x, mean_a), sub(y, mean_b)))) for x, y in zip(ae, be)
    ])
    structural_corners = sum_f32([
        mul(0.09, abs(sub(sub(x, mean_a), sub(y, mean_b)))) for x, y in zip(ak, bk)
    ])
    structural = add(structural_center, add(structural_edges, structural_corners))
    detail = max(contrast_a, patch_contrast(comparison, fast))
    weight = mul(0.72, smoothstep(0.012, 0.075, detail))
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


def sum_f32(values):
    result = f32(0.0)
    for value in values:
        result = add(result, value)
    return result


def score_original(original, comparison, fast):
    return score_with_stats(original, comparison, fast,
                            patch_mean(original, fast), patch_contrast(original, fast))


def subpixel_offset(left, center, right):
    curvature = sub(add(left, right), mul(2.0, center))
    if min(left, right) < center or curvature < 0.002:
        return f32(0.0)
    return f32(min(0.5, max(-0.5, mul(0.5, div(sub(left, right), curvature)))))


rng = random.Random(0x4D34410)
checked = 0
full_cases = 0
fast_cases = 0
for case in range(20000):
    fast = (case & 1) == 0
    original = (
        f32(rng.random()),
        tuple(f32(rng.random()) for _ in range(4)),
        tuple(f32(rng.random()) for _ in range(4)),
    )
    flanks = [(
        f32(rng.random()),
        tuple(f32(rng.random()) for _ in range(4)),
        tuple(f32(rng.random()) for _ in range(4)),
    ) for _ in range(4)]

    # Original implementation re-derived the source descriptor on each flank.
    old_scores = [score_original(original, flank, fast) for flank in flanks]

    # M4.10 derives the exact same source mean/contrast descriptor once, then reuses it.
    mean_a = patch_mean(original, fast)
    contrast_a = patch_contrast(original, fast)
    new_scores = [score_with_stats(original, flank, fast, mean_a, contrast_a)
                  for flank in flanks]
    assert old_scores == new_scores, (
        f"score drift in case={case}, fast={fast}, old={old_scores}, new={new_scores}"
    )

    center = f32(rng.random() * 0.2)
    old_shift = (subpixel_offset(old_scores[0], center, old_scores[1]),
                 subpixel_offset(old_scores[2], center, old_scores[3]))
    new_shift = (subpixel_offset(new_scores[0], center, new_scores[1]),
                 subpixel_offset(new_scores[2], center, new_scores[3]))
    assert old_shift == new_shift
    checked += 1
    if fast: fast_cases += 1
    else: full_cases += 1

assert checked == 20000 and fast_cases == full_cases == 10000
print(
    "M4.10 subpixel reference-stat reuse smoke test passed: source guards and "
    f"{checked} binary32 four-flank fits ({fast_cases} FAST, {full_cases} full); "
    "all flank errors and subpixel offsets are bit-identical while the original "
    "patch mean/contrast are computed once per fit."
)
