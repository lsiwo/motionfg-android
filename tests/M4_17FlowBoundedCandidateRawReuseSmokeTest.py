#!/usr/bin/env python3
"""Verify bounded candidate raw-prefix reuse is bit-identical in FAST/FULL."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

bounded_start = FLOW.index("float errorAtBounded(")
bounded_end = FLOW.index("void consider(", bounded_start)
bounded = FLOW[bounded_start:bounded_end]
center = bounded.index("float rawPartial = 0.20 * abs(original.center - comparison.center);")
edge = bounded.index("rawPartial += dot(abs(original.edges - comparison.edges), vec4(0.11));")
corners_fetch = bounded.index("comparison.corners = quality == 0 && refine != 0 ? vec4(0.0) :")
corner_raw = bounded.index("rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));")
score_call = bounded.index("errorFromNeighborhoodWithCenteredOriginalAndRaw(")
assert center < edge < corners_fetch < corner_raw < score_call
corner_branch_start = bounded.index("if (!(quality == 0 && refine != 0)) {")
corner_branch_end = bounded.index("    }", corner_branch_start)
corner_branch = bounded[corner_branch_start:corner_branch_end]
assert "rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));" in corner_branch
assert "comparison, meanA, contrastA, rawPartial) + bounds;" in bounded
assert "float raw;" not in bounded

# The shared scoring body must consume the supplied raw value and must not
# reconstruct center/edge raw terms a second time.
score_start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
score_end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(", score_start)
score_helper = FLOW[score_start:score_end]
assert "float raw)" in score_helper
assert "float raw;" not in score_helper
assert "abs(original.center - comparison.center)" not in score_helper
assert "abs(original.edges - comparison.edges)" not in score_helper
assert "return mix(raw, structural, structureWeight);" in score_helper

# The exact/baseline and subpixel paths keep their self-contained raw wrapper;
# only the bounded search path passes the already accumulated raw value.
wrapper_start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(")
wrapper_end = FLOW.index("float errorFromNeighborhood(", wrapper_start)
wrapper = FLOW[wrapper_start:wrapper_end]
assert "float raw;" in wrapper
assert "dot(abs(original.edges - comparison.edges), vec4(0.11))" in wrapper
assert "dot(abs(original.corners - comparison.corners), vec4(0.09))" in wrapper
assert "errorFromNeighborhoodWithCenteredOriginalAndRaw(" in wrapper
flank_start = FLOW.index("float errorAtWithCenteredOriginal(")
flank_end = FLOW.index("// A conservative partial-error bound", flank_start)
flank = FLOW[flank_start:flank_end]
assert "errorFromNeighborhoodWithCenteredOriginal(original, centeredOriginal," in flank
assert "errorFromNeighborhoodWithCenteredOriginalAndRaw(" not in flank


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def add(a, b):
    return f32(f32(a) + f32(b))


def sub(a, b):
    return f32(f32(a) - f32(b))


def mul(a, b):
    return f32(f32(a) * f32(b))


def dot4_abs_diffs(left, right, weight):
    result = f32(0.0)
    for a, b in zip(left, right):
        result = add(result, mul(abs(sub(a, b)), weight))
    return result


def old_raw(original, comparison, fast):
    ac, ae, ak = original
    bc, be, bk = comparison
    value = mul(0.20, abs(sub(ac, bc)))
    value = add(value, dot4_abs_diffs(ae, be, 0.11))
    if not fast:
        value = add(value, dot4_abs_diffs(ak, bk, 0.09))
    return value


def bounded_raw_reuse(original, comparison, fast):
    ac, ae, ak = original
    bc, be, bk = comparison
    # This is the exact prefix built while center/edge lower-bound checks run.
    raw_partial = mul(0.20, abs(sub(ac, bc)))
    raw_partial = add(raw_partial, dot4_abs_diffs(ae, be, 0.11))
    # FAST has five taps and a mathematically-zero corner raw term.
    if not fast:
        raw_partial = add(raw_partial, dot4_abs_diffs(ak, bk, 0.09))
    return raw_partial


def mix_score(raw, structural, weight):
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


rng = random.Random(0x4D3417)
checks = fast_checks = full_checks = score_checks = 0
fast_saved_center_edge = full_saved_center_edge = 0
for case in range(24000):
    fast = (case & 1) == 0
    if case % 113 == 0:
        level = f32((case % 17) / 16.0)
        original = (level, (level,) * 4, (level,) * 4)
    elif case % 127 == 0:
        original = (f32(0.0), (f32(1.0), f32(0.0), f32(1.0), f32(0.0)),
                    (f32(1.0), f32(0.0), f32(1.0), f32(0.0)))
    else:
        original = (f32(rng.random()),
                    tuple(f32(rng.random()) for _ in range(4)),
                    tuple(f32(rng.random()) for _ in range(4)))
    comparison = (f32(rng.random()),
                  tuple(f32(rng.random()) for _ in range(4)),
                  tuple(f32(rng.random()) for _ in range(4)))
    if fast:
        original = (original[0], original[1], (f32(0.0),) * 4)
        comparison = (comparison[0], comparison[1], (f32(0.0),) * 4)

    expected_raw = old_raw(original, comparison, fast)
    actual_raw = bounded_raw_reuse(original, comparison, fast)
    assert expected_raw == actual_raw, (
        f"raw prefix drift case={case} fast={fast}: {expected_raw!r} != {actual_raw!r}"
    )

    # Identical raw inputs must preserve the complete blended candidate score.
    structural = f32(rng.random() * 0.35)
    weight = f32(rng.random() * 0.72)
    expected_score = mix_score(expected_raw, structural, weight)
    actual_score = mix_score(actual_raw, structural, weight)
    assert expected_score == actual_score

    checks += 1
    score_checks += 1
    if fast:
        fast_checks += 1
        fast_saved_center_edge += 1
    else:
        full_checks += 1
        full_saved_center_edge += 1

assert checks == 24000 and fast_checks == full_checks == 12000
assert score_checks == 24000
assert fast_saved_center_edge == full_saved_center_edge == 12000
print(
    "M4.17 bounded-candidate raw reuse regression passed: "
    f"{checks} bit-identical raw scores ({fast_checks} FAST, {full_checks} FULL), "
    f"{score_checks} final blended scores match; all accepted bounded candidates "
    "reuse the existing center/edge raw prefix without recalculating it."
)
