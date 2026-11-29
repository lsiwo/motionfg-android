#!/usr/bin/env python3
"""Verify FAST five-tap structural corner reuse is bit-identical."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

score_start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
score_end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(", score_start)
score = FLOW[score_start:score_end]
assert "Neighborhood comparison,\n                                                        float meanA, float contrastA,\n                                                        float raw)" in score
assert "if (quality == 0 && refine != 0)" in score
assert "float repeatedCornerTerm = 0.09 * abs(meanB - meanA);" in score
assert "float repeatedCornerPair = repeatedCornerTerm + repeatedCornerTerm;" in score
assert "structural += repeatedCornerPair + repeatedCornerPair;" in score
assert "structural += dot(abs(centeredOriginal.corners - (comparison.corners - vec4(meanB)))," in score
corner_gate = score.index("if (quality == 0 && refine != 0)", score.index("float structural ="))
corner_else = score.index("} else {", corner_gate)
assert corner_gate < score.index("float repeatedCornerTerm") < corner_else < score.index("centeredOriginal.corners - (comparison.corners - vec4(meanB))")

flank_start = FLOW.index("float errorAtWithCenteredOriginal(")
flank_end = FLOW.index("// A conservative partial-error bound", flank_start)
flank = FLOW[flank_start:flank_end]
assert "float meanA, float contrastA" in flank
assert "around(image, p, dx, dy), meanA, contrastA" in flank

motion_start = FLOW.index("vec2 matchMotion(")
motion_end = FLOW.index("\nvoid main()", motion_start)
motion = FLOW[motion_start:motion_end]
subpixel_start = motion.index("vec2 at = uv + best;")
subpixel_end = motion.index("consider(b, best + shift * px * 0.5", subpixel_start)
subpixel = motion[subpixel_start:subpixel_end]
assert subpixel.count("errorAtWithCenteredOriginal(b, at") == 4
assert subpixel.count("centeredOriginal, originalMean, originalContrast") == 4

around_start = FLOW.index("Neighborhood around(")
around_end = FLOW.index("float patchMean(", around_start)
around = FLOW[around_start:around_end]
assert "quality == 0 && refine != 0 ? vec4(0.0)" in around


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


def old_fast_corner(centered_original, comparison, mean_b):
    _, _, centered_corners = centered_original
    _, _, comparison_corners = comparison
    lane_errors = []
    for source_value, comparison_value in zip(centered_corners, comparison_corners):
        comparison_centered = sub(comparison_value, mean_b)
        lane_delta = sub(source_value, comparison_centered)
        lane_errors.append(mul(abs(lane_delta), 0.09))
    return sum_f32(lane_errors)


def new_fast_corner(mean_a, mean_b):
    repeated_corner_term = mul(0.09, abs(sub(mean_b, mean_a)))
    repeated_corner_pair = add(repeated_corner_term, repeated_corner_term)
    return add(repeated_corner_pair, repeated_corner_pair)


def centered_reference(patch, mean_a):
    center, edges, corners = patch
    return (sub(center, mean_a),
            tuple(sub(value, mean_a) for value in edges),
            tuple(sub(value, mean_a) for value in corners))


def subpixel_offset(left, center, right):
    curvature = sub(add(left, right), mul(2.0, center))
    if min(left, right) < center or curvature < 0.002:
        return f32(0.0)
    return f32(min(0.5, max(-0.5, mul(0.5, div(sub(left, right), curvature)))))


rng = random.Random(0x4D3413)
fits = fast_fits = full_fits = score_count = 0
fast_corner_checks = full_corner_checks = 0
for case in range(24000):
    fast = (case & 1) == 0
    if case % 97 == 0:
        level = f32((case % 11) / 10.0)
        original = (level, (level,) * 4, (f32(0.0),) * 4)
    elif case % 101 == 0:
        original = (f32(0.0),
                    (f32(1.0), f32(0.0), f32(1.0), f32(0.0)),
                    (f32(0.0),) * 4)
    else:
        original = (f32(rng.random()),
                    tuple(f32(rng.random()) for _ in range(4)),
                    tuple(f32(rng.random()) for _ in range(4)))
    if fast:
        original = (original[0], original[1], (f32(0.0),) * 4)

    mean_a = patch_mean(original, fast)
    centered = centered_reference(original, mean_a)
    old_scores = []
    new_scores = []
    for flank in range(4):
        comparison = (f32(rng.random()),
                      tuple(f32(rng.random()) for _ in range(4)),
                      tuple(f32(rng.random()) for _ in range(4)))
        if fast:
            comparison = (comparison[0], comparison[1], (f32(0.0),) * 4)

        mean_b = patch_mean(comparison, fast)
        # The scalar corner residual is appended after the exact center+edge
        # structural prefix, matching GLSL's left-associative expression.
        structural_prefix = add(
            mul(0.20, abs(sub(centered[0], sub(comparison[0], mean_b)))),
            sum_f32(mul(0.11, abs(sub(x, sub(y, mean_b))))
                    for x, y in zip(centered[1], comparison[1])),
        )
        if fast:
            old_corner = old_fast_corner(centered, comparison, mean_b)
            new_corner = new_fast_corner(mean_a, mean_b)
            fast_corner_checks += 1
        else:
            old_corner = sum_f32(
                mul(0.09, abs(sub(x, sub(y, mean_b))))
                for x, y in zip(centered[2], comparison[2])
            )
            # The FULL path is intentionally unchanged and stays vector-based.
            new_corner = old_corner
            full_corner_checks += 1

        old_structural = add(structural_prefix, old_corner)
        new_structural = add(structural_prefix, new_corner)
        assert old_structural == new_structural, (
            f"structural corner drift case={case} flank={flank} fast={fast}: "
            f"{old_structural} != {new_structural}"
        )
        # Include a deterministic, non-negative photometric base and a
        # variable structure weight to check the final score bit-for-bit.
        raw_base = f32(rng.random() * 0.25)
        weight = f32(rng.choice((0.0, 0.18, 0.36, 0.72)))
        old_score = add(mul(sub(1.0, weight), raw_base), mul(weight, old_structural))
        new_score = add(mul(sub(1.0, weight), raw_base), mul(weight, new_structural))
        assert old_score == new_score, (
            f"final score drift case={case} flank={flank} fast={fast}: "
            f"{old_score} != {new_score}"
        )
        old_scores.append(old_score)
        new_scores.append(new_score)
        score_count += 1

    center_score = f32(rng.random() * 0.12)
    old_shift = (subpixel_offset(old_scores[0], center_score, old_scores[1]),
                 subpixel_offset(old_scores[2], center_score, old_scores[3]))
    new_shift = (subpixel_offset(new_scores[0], center_score, new_scores[1]),
                 subpixel_offset(new_scores[2], center_score, new_scores[3]))
    assert old_shift == new_shift, f"subpixel offset drift case={case}: {old_shift} != {new_shift}"
    fits += 1
    if fast:
        fast_fits += 1
    else:
        full_fits += 1

assert fits == 24000 and fast_fits == full_fits == 12000
assert score_count == 96000
assert fast_corner_checks == full_corner_checks == 48000
print(
    "M4.13 FAST five-tap corner-reuse smoke test passed: source guards and "
    f"{score_count} binary32 flank scores across {fits} fits "
    f"({fast_fits} FAST, {full_fits} full); {fast_corner_checks} FAST scalar "
    "corner reductions exactly match the four-lane expression, all final "
    "scores and fitted subpixel offsets are bit-identical, and the FULL path "
    "remains unchanged."
)
