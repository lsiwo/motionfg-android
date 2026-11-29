#!/usr/bin/env python3
"""Verify pre-centered reference samples preserve subpixel flank scores exactly."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

center_start = FLOW.index("Neighborhood centerReferenceAroundMean(")
center_end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(", center_start)
center_helper = FLOW[center_start:center_end]
assert "original.center - meanA" in center_helper
assert "original.edges - vec4(meanA)" in center_helper
assert "original.corners - vec4(meanA)" in center_helper

score_start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
score_end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(", score_start)
score_helper = FLOW[score_start:score_end]
assert "centeredOriginal.center - (comparison.center - meanB)" in score_helper
assert "centeredOriginal.edges - (comparison.edges - vec4(meanB))" in score_helper
assert "centeredOriginal.corners - (comparison.corners - vec4(meanB))" in score_helper
assert "float repeatedCornerTerm = 0.09 * abs(meanB - meanA);" in score_helper
assert "if (quality == 0 && refine != 0)" in score_helper
assert "return mix(raw, structural, structureWeight);" in score_helper

flank_start = FLOW.index("float errorAtWithCenteredOriginal(")
flank_end = FLOW.index("// A conservative partial-error bound", flank_start)
flank_helper = FLOW[flank_start:flank_end]
assert "errorFromNeighborhoodWithCenteredOriginal(original, centeredOriginal," in flank_helper
assert "around(image, p, dx, dy), meanA, contrastA" in flank_helper

motion_start = FLOW.index("vec2 matchMotion(")
motion_end = FLOW.index("\nvoid main()", motion_start)
motion = FLOW[motion_start:motion_end]
descriptor_start = motion.index("float originalMean = patchMean(original);")
descriptor_end = motion.index("if (score < 0.003)", descriptor_start)
descriptor = motion[descriptor_start:descriptor_end]
assert descriptor.count("Neighborhood centeredOriginal = centerReferenceAroundMean(original, originalMean);") == 1
assert descriptor.count("patchMean(original)") == 1
assert descriptor.count("patchContrast(original)") == 1
subpixel_start = motion.index("vec2 at = uv + best;")
subpixel_end = motion.index("consider(b, best + shift * px * 0.5", subpixel_start)
subpixel = motion[subpixel_start:subpixel_end]
assert "centerReferenceAroundMean(original, originalMean)" not in subpixel
assert "patchMean(original)" not in subpixel and "patchContrast(original)" not in subpixel
assert subpixel.count("errorAtWithCenteredOriginal(b, at") == 4
assert subpixel.count("centeredOriginal, originalMean, originalContrast") == 4
for token in ("at - halfX", "at + halfX", "at - halfY", "at + halfY"):
    assert token in subpixel
assert "subpixelOffset(leftX, center, rightX)" in subpixel
assert "subpixelOffset(leftY, center, rightY)" in subpixel


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def add(a, b): return f32(f32(a) + f32(b))
def sub(a, b): return f32(f32(a) - f32(b))
def mul(a, b): return f32(f32(a) * f32(b))
def div(a, b): return f32(f32(a) / f32(b))


def sum_f32(values):
    result = f32(0.0)
    for value in values:
        result = add(result, value)
    return result


def patch_mean(patch, fast):
    center, edges, corners = patch
    edge_sum = sum_f32(edges)
    if fast:
        return mul(add(center, edge_sum), 0.2)
    return div(add(add(center, edge_sum), sum_f32(corners)), 9.0)


def patch_contrast(patch, fast):
    center, edges, corners = patch
    values = [abs(sub(value, center)) for value in edges]
    if not fast:
        values.extend(abs(sub(value, center)) for value in corners)
    return max(values)


def smoothstep(edge0, edge1, value):
    t = div(sub(value, edge0), sub(edge1, edge0))
    t = f32(min(1.0, max(0.0, t)))
    return mul(mul(t, t), sub(3.0, mul(2.0, t)))


def old_score(original, comparison, fast):
    ac, ae, ak = original
    bc, be, bk = comparison
    mean_a = patch_mean(original, fast)
    mean_b = patch_mean(comparison, fast)
    contrast_a = patch_contrast(original, fast)
    contrast_b = patch_contrast(comparison, fast)
    raw = add(mul(0.20, abs(sub(ac, bc))),
              sum_f32(mul(0.11, abs(sub(x, y))) for x, y in zip(ae, be)))
    raw = add(raw, sum_f32(mul(0.09, abs(sub(x, y))) for x, y in zip(ak, bk)))
    structural = add(
        mul(0.20, abs(sub(sub(ac, mean_a), sub(bc, mean_b)))),
        sum_f32(mul(0.11, abs(sub(sub(x, mean_a), sub(y, mean_b)))) for x, y in zip(ae, be)),
    )
    structural = add(
        structural,
        sum_f32(mul(0.09, abs(sub(sub(x, mean_a), sub(y, mean_b)))) for x, y in zip(ak, bk)),
    )
    weight = mul(0.72, smoothstep(0.012, 0.075, max(contrast_a, contrast_b)))
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


def centered_reference(original, mean_a):
    center, edges, corners = original
    return (
        sub(center, mean_a),
        tuple(sub(value, mean_a) for value in edges),
        tuple(sub(value, mean_a) for value in corners),
    )


def subpixel_offset(left, center, right):
    curvature = sub(add(left, right), mul(2.0, center))
    if min(left, right) < center or curvature < 0.002:
        return f32(0.0)
    return f32(min(0.5, max(-0.5, mul(0.5, div(sub(left, right), curvature)))))


def new_score(original, centered, comparison, fast, contrast_a):
    ac, ae, ak = original
    cc, ce, ck = centered
    bc, be, bk = comparison
    mean_b = patch_mean(comparison, fast)
    raw = add(mul(0.20, abs(sub(ac, bc))),
              sum_f32(mul(0.11, abs(sub(x, y))) for x, y in zip(ae, be)))
    raw = add(raw, sum_f32(mul(0.09, abs(sub(x, y))) for x, y in zip(ak, bk)))
    structural = add(
        mul(0.20, abs(sub(cc, sub(bc, mean_b)))),
        sum_f32(mul(0.11, abs(sub(x, sub(y, mean_b)))) for x, y in zip(ce, be)),
    )
    if fast:
        repeated_corner_term = mul(0.09, abs(sub(mean_b, patch_mean(original, fast))))
        repeated_corner_pair = add(repeated_corner_term, repeated_corner_term)
        structural = add(structural, add(repeated_corner_pair, repeated_corner_pair))
    else:
        structural = add(
            structural,
            sum_f32(mul(0.09, abs(sub(x, sub(y, mean_b)))) for x, y in zip(ck, bk)),
        )
    contrast_b = patch_contrast(comparison, fast)
    weight = mul(0.72, smoothstep(0.012, 0.075, max(contrast_a, contrast_b)))
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


rng = random.Random(0x4D3411)
checked = 0
fast_cases = 0
full_cases = 0
for case in range(8000):
    fast = (case & 1) == 0
    # Mix random patches with exact flat/tie and extreme-luma fixtures.
    if case % 97 == 0:
        level = f32((case % 11) / 10.0)
        original = (level, (level,) * 4, (level,) * 4)
    elif case % 101 == 0:
        original = (f32(0.0), (f32(1.0), f32(0.0), f32(1.0), f32(0.0)),
                    (f32(1.0), f32(0.0), f32(1.0), f32(0.0)))
    else:
        original = (f32(rng.random()),
                    tuple(f32(rng.random()) for _ in range(4)),
                    tuple(f32(rng.random()) for _ in range(4)))
    if fast:
        original = (original[0], original[1], (f32(0.0),) * 4)

    flanks = []
    for flank_index in range(4):
        if case % 89 == 0 and flank_index == 0:
            flanks.append(original)
        else:
            flank = (f32(rng.random()),
                     tuple(f32(rng.random()) for _ in range(4)),
                     tuple(f32(rng.random()) for _ in range(4)))
            if fast:
                flank = (flank[0], flank[1], (f32(0.0),) * 4)
            flanks.append(flank)

    mean_a = patch_mean(original, fast)
    contrast_a = patch_contrast(original, fast)
    centered = centered_reference(original, mean_a)
    old_scores = [old_score(original, flank, fast) for flank in flanks]
    new_scores = [new_score(original, centered, flank, fast, contrast_a) for flank in flanks]
    assert old_scores == new_scores, (
        f"binary32 score drift case={case} fast={fast}: {old_scores} != {new_scores}"
    )
    center_score = f32(rng.random() * 0.12)
    old_shift = (subpixel_offset(old_scores[0], center_score, old_scores[1]),
                 subpixel_offset(old_scores[2], center_score, old_scores[3]))
    new_shift = (subpixel_offset(new_scores[0], center_score, new_scores[1]),
                 subpixel_offset(new_scores[2], center_score, new_scores[3]))
    assert old_shift == new_shift, (
        f"binary32 offset drift case={case} fast={fast}: {old_shift} != {new_shift}"
    )
    checked += 1
    if fast:
        fast_cases += 1
    else:
        full_cases += 1

assert checked == 8000 and fast_cases == full_cases == 4000
print(
    "M4.11 subpixel centered-reference reuse smoke test passed: source guards and "
    f"{checked} binary32 four-flank fits ({fast_cases} FAST, {full_cases} full); "
    f"{checked * 4} flank scores and all fitted offsets are bit-identical, while "
    "reference mean-subtracted samples are materialized once per fit."
)
