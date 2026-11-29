#!/usr/bin/env python3
"""Verify FAST scoring skips unused corner arithmetic without changing scores."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

# Source guards: FAST zero-corner descriptors are not centered, FAST raw scoring
# omits a provably-zero corner dot, and FULL retains both original expressions.
center_start = FLOW.index("Neighborhood centerReferenceAroundMean(")
center_end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(", center_start)
center_helper = FLOW[center_start:center_end]
fast_center_start = center_helper.index("if (quality == 0 && refine != 0)")
fast_center_end = center_helper.index("    }", fast_center_start)
fast_center = center_helper[fast_center_start:fast_center_end]
assert "return Neighborhood(original.center - meanA," in fast_center
assert "original.edges - vec4(meanA), vec4(0.0)" in fast_center
assert "original.corners - vec4(meanA)" not in fast_center
assert "original.corners - vec4(meanA)" in center_helper[fast_center_end:]

score_start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
score_end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(", score_start)
score_helper = FLOW[score_start:score_end]
raw_helper_start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(")
raw_helper_end = FLOW.index("float errorFromNeighborhood(", raw_helper_start)
raw_helper = FLOW[raw_helper_start:raw_helper_end]
raw_start = raw_helper.index("float raw;")
raw_end = raw_helper.index("    return errorFromNeighborhoodWithCenteredOriginalAndRaw(", raw_start)
raw_block = raw_helper[raw_start:raw_end]
fast_raw_start = raw_block.index("if (quality == 0 && refine != 0)")
fast_raw_end = raw_block.index("    } else {", fast_raw_start)
fast_raw = raw_block[fast_raw_start:fast_raw_end]
full_raw = raw_block[fast_raw_end:]
assert "dot(abs(original.edges - comparison.edges), vec4(0.11))" in fast_raw
assert "original.corners" not in fast_raw
assert "dot(abs(original.corners - comparison.corners), vec4(0.09))" in full_raw
# M4.13 scalar structural corner path must not consume centeredOriginal.corners
# in FAST; the unchanged vector path remains under the FULL else branch.
corner_gate = score_helper.index("if (quality == 0 && refine != 0)", score_helper.index("float structural ="))
corner_else = score_helper.index("} else {", corner_gate)
corner_end = score_helper.index("return mix(raw, structural, structureWeight);", corner_else)
assert "centeredOriginal.corners" not in score_helper[corner_gate:corner_else]
assert "centeredOriginal.corners - (comparison.corners - vec4(meanB))" in score_helper[corner_else:corner_end]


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


def raw_old(original, comparison):
    ac, ae, ak = original
    bc, be, bk = comparison
    center = mul(0.20, abs(sub(ac, bc)))
    edges = sum_f32(mul(0.11, abs(sub(x, y))) for x, y in zip(ae, be))
    corners = sum_f32(mul(0.09, abs(sub(x, y))) for x, y in zip(ak, bk))
    return add(add(center, edges), corners)


def raw_new(original, comparison, fast):
    ac, ae, ak = original
    bc, be, bk = comparison
    center = mul(0.20, abs(sub(ac, bc)))
    edges = sum_f32(mul(0.11, abs(sub(x, y))) for x, y in zip(ae, be))
    if fast:
        return add(center, edges)
    corners = sum_f32(mul(0.09, abs(sub(x, y))) for x, y in zip(ak, bk))
    return add(add(center, edges), corners)


def centered_reference_old(patch, mean_a):
    center, edges, corners = patch
    return (sub(center, mean_a), tuple(sub(v, mean_a) for v in edges),
            tuple(sub(v, mean_a) for v in corners))


def centered_reference_new(patch, mean_a, fast):
    center, edges, corners = patch
    centered_corners = (f32(0.0),) * 4 if fast else tuple(sub(v, mean_a) for v in corners)
    return (sub(center, mean_a), tuple(sub(v, mean_a) for v in edges), centered_corners)


def fast_corner_old(centered, comparison, mean_b):
    _, _, centered_corners = centered
    _, _, comparison_corners = comparison
    return sum_f32(
        mul(0.09, abs(sub(source, sub(other, mean_b))))
        for source, other in zip(centered_corners, comparison_corners)
    )


def fast_corner_new(mean_a, mean_b):
    term = mul(0.09, abs(sub(mean_b, mean_a)))
    pair = add(term, term)
    return add(pair, pair)


def subpixel_offset(left, center, right):
    curvature = sub(add(left, right), mul(2.0, center))
    if min(left, right) < center or curvature < 0.002:
        return f32(0.0)
    return f32(min(0.5, max(-0.5, mul(0.5, div(sub(left, right), curvature)))))


rng = random.Random(0x4D3414)
fits = fast_fits = full_fits = 0
score_count = raw_checks = centered_checks = fast_corner_checks = full_corner_checks = 0
for case in range(32000):
    fast = (case & 1) == 0
    if case % 97 == 0:
        level = f32((case % 11) / 10.0)
        original = (level, (level,) * 4, (level,) * 4)
    elif case % 101 == 0:
        original = (f32(0.0), (f32(1.0), f32(0.0), f32(1.0), f32(0.0)),
                    (f32(1.0), f32(0.0), f32(1.0), f32(0.0)))
    else:
        original = (f32(rng.random()), tuple(f32(rng.random()) for _ in range(4)),
                    tuple(f32(rng.random()) for _ in range(4)))
    if fast:
        original = (original[0], original[1], (f32(0.0),) * 4)

    mean_a = patch_mean(original, fast)
    old_centered = centered_reference_old(original, mean_a)
    new_centered = centered_reference_new(original, mean_a, fast)
    if fast:
        assert new_centered[2] == (f32(0.0),) * 4
        assert old_centered[2] == (sub(f32(0.0), mean_a),) * 4
    else:
        assert old_centered == new_centered
    centered_checks += 1

    old_flanks = []
    new_flanks = []
    for flank in range(4):
        if case % 83 == 0 and flank == 0:
            comparison = original
        else:
            comparison = (f32(rng.random()), tuple(f32(rng.random()) for _ in range(4)),
                          tuple(f32(rng.random()) for _ in range(4)))
        if fast:
            comparison = (comparison[0], comparison[1], (f32(0.0),) * 4)

        old_raw_value = raw_old(original, comparison)
        new_raw_value = raw_new(original, comparison, fast)
        assert old_raw_value == new_raw_value, (
            f"raw drift case={case} flank={flank} fast={fast}: "
            f"{old_raw_value} != {new_raw_value}"
        )
        raw_checks += 1

        mean_b = patch_mean(comparison, fast)
        # Keep the center/edge structural prefix in the original GLSL order.
        prefix = add(
            mul(0.20, abs(sub(old_centered[0], sub(comparison[0], mean_b)))),
            sum_f32(mul(0.11, abs(sub(x, sub(y, mean_b))))
                    for x, y in zip(old_centered[1], comparison[1])),
        )
        if fast:
            old_corner = fast_corner_old(old_centered, comparison, mean_b)
            new_corner = fast_corner_new(mean_a, mean_b)
            fast_corner_checks += 1
        else:
            old_corner = sum_f32(
                mul(0.09, abs(sub(x, sub(y, mean_b))))
                for x, y in zip(old_centered[2], comparison[2])
            )
            new_corner = old_corner
            full_corner_checks += 1
        old_structural = add(prefix, old_corner)
        new_structural = add(prefix, new_corner)
        assert old_structural == new_structural

        weight = f32(rng.choice((0.0, 0.18, 0.36, 0.72)))
        old_score = add(mul(sub(1.0, weight), old_raw_value), mul(weight, old_structural))
        new_score = add(mul(sub(1.0, weight), new_raw_value), mul(weight, new_structural))
        assert old_score == new_score, (
            f"score drift case={case} flank={flank} fast={fast}: {old_score} != {new_score}"
        )
        old_flanks.append(old_score)
        new_flanks.append(new_score)
        score_count += 1

    center = f32(rng.random() * 0.12)
    old_offset = (subpixel_offset(old_flanks[0], center, old_flanks[1]),
                  subpixel_offset(old_flanks[2], center, old_flanks[3]))
    new_offset = (subpixel_offset(new_flanks[0], center, new_flanks[1]),
                  subpixel_offset(new_flanks[2], center, new_flanks[3]))
    assert old_offset == new_offset
    fits += 1
    if fast:
        fast_fits += 1
    else:
        full_fits += 1

assert fits == 32000 and fast_fits == full_fits == 16000
assert score_count == raw_checks == 128000
assert centered_checks == fits
assert fast_corner_checks == full_corner_checks == 64000
print(
    "M4.14 FAST unused-corner arithmetic smoke test passed: source guards and "
    f"{raw_checks} raw-score comparisons, {score_count} final binary32 flank "
    f"scores across {fits} fits ({fast_fits} FAST, {full_fits} FULL); FAST "
    "raw scores and complete errors match bit-for-bit, FULL descriptors and "
    "scoring remain unchanged, and all fitted subpixel offsets are identical."
)
