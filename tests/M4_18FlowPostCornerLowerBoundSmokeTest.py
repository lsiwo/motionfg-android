#!/usr/bin/env python3
"""Verify the FULL-only post-corner lower-bound gate is safe and ordered."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

bounded_start = FLOW.index("float errorAtBounded(")
bounded_end = FLOW.index("void consider(", bounded_start)
bounded = FLOW[bounded_start:bounded_end]
corner_branch = bounded.index("if (!(quality == 0 && refine != 0)) {")
corner_branch_end = bounded.index("    }", corner_branch)
corner_path = bounded[corner_branch:corner_branch_end]
assert "rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));" in corner_path
assert "if (0.27 * rawPartial >= remainingBudget) return bestScore;" in corner_path
assert corner_path.index("rawPartial += dot(") < corner_path.index("if (0.27 * rawPartial")
assert bounded.index("if (0.27 * rawPartial >= remainingBudget) return bestScore;", bounded.index("comparison.edges =")) < corner_branch
assert bounded.index("if (0.27 * rawPartial >= remainingBudget) return bestScore;", corner_branch) < bounded.index("errorFromNeighborhoodWithCenteredOriginalAndRaw(", corner_branch)
assert "comparison.corners = quality == 0 && refine != 0 ? vec4(0.0)" in bounded
assert bounded.count("texture(image,") == 9, "M4.18 must not add or remove comparison fetches"
assert "return errorFromNeighborhoodWithCenteredOriginalAndRaw(" in bounded

# The extra check is deliberately inside the existing FULL-corner branch.
# FAST already completed its raw prefix at the edge tier and must not execute
# a duplicate lower-bound check.
assert corner_path.startswith("if (!(quality == 0 && refine != 0)) {")
assert "if (quality == 0 && refine != 0)" not in corner_path


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def add(a, b):
    return f32(f32(a) + f32(b))


def sub(a, b):
    return f32(f32(a) - f32(b))


def mul(a, b):
    return f32(f32(a) * f32(b))


def div(a, b):
    return f32(f32(a) / f32(b))


def dot_abs(left, right, weight):
    result = f32(0.0)
    for a, b in zip(left, right):
        result = add(result, mul(abs(sub(a, b)), weight))
    return result


def dot_values(values, weight):
    result = f32(0.0)
    for value in values:
        result = add(result, mul(value, weight))
    return result


def patch_mean(values, fast):
    edge_sum = dot_values(values[1:5], 1.0)
    if fast:
        return mul(add(values[0], edge_sum), 0.2)
    corner_sum = dot_values(values[5:9], 1.0)
    return div(add(add(values[0], edge_sum), corner_sum), 9.0)


def patch_contrast(values, fast):
    selected = values[1:5] if fast else values[1:9]
    result = f32(0.0)
    for value in selected:
        result = max(result, f32(abs(sub(value, values[0]))))
    return result


def smoothstep(edge0, edge1, value):
    t = div(sub(value, edge0), sub(edge1, edge0))
    t = min(1.0, max(0.0, t))
    return mul(mul(t, t), sub(3.0, mul(2.0, t)))


def score_reference(original, comparison, fast):
    raw = mul(0.20, abs(sub(original[0], comparison[0])))
    raw = add(raw, dot_abs(original[1:5], comparison[1:5], 0.11))
    if not fast:
        raw = add(raw, dot_abs(original[5:9], comparison[5:9], 0.09))

    mean_a = patch_mean(original, fast)
    mean_b = patch_mean(comparison, fast)
    contrast_a = patch_contrast(original, fast)
    if contrast_a >= 0.075:
        weight = f32(0.72)
    else:
        detail = max(contrast_a, patch_contrast(comparison, fast))
        if detail <= 0.012:
            return raw
        weight = mul(0.72, smoothstep(0.012, 0.075, detail))

    structural = mul(0.20, abs(sub(sub(original[0], mean_a), sub(comparison[0], mean_b))))
    centered_edges_a = [sub(value, mean_a) for value in original[1:5]]
    centered_edges_b = [sub(value, mean_b) for value in comparison[1:5]]
    structural = add(structural, dot_abs(centered_edges_a, centered_edges_b, 0.11))
    if fast:
        repeated = mul(0.09, abs(sub(mean_b, mean_a)))
        pair = add(repeated, repeated)
        structural = add(structural, add(pair, pair))
    else:
        centered_corners_a = [sub(value, mean_a) for value in original[5:9]]
        centered_corners_b = [sub(value, mean_b) for value in comparison[5:9]]
        structural = add(structural, dot_abs(centered_corners_a, centered_corners_b, 0.09))
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


def prefix_terms(original, comparison, fast):
    center = mul(0.20, abs(sub(original[0], comparison[0])))
    edges = dot_abs(original[1:5], comparison[1:5], 0.11)
    partial = add(center, edges)
    corner = f32(0.0) if fast else dot_abs(original[5:9], comparison[5:9], 0.09)
    complete = partial if fast else add(partial, corner)
    return center, partial, corner, complete


def bounded_prune(original, comparison, best_score, penalty, bounds, fast):
    remaining = sub(sub(best_score, penalty), bounds)
    if not remaining > 0.0:
        return True, "budget", f32(0.0), remaining
    center, partial, corner, complete = prefix_terms(original, comparison, fast)
    if mul(0.27, center) >= remaining:
        return True, "center", complete, remaining
    if mul(0.27, partial) >= remaining:
        return True, "edges", complete, remaining
    if not fast and mul(0.27, complete) >= remaining:
        return True, "corners", complete, remaining
    return False, "none", complete, remaining


rng = random.Random(0x4D3418)
checks = fast_checks = full_checks = 0
corner_pruned = edge_pruned = center_pruned = budget_pruned = 0
full_corner_candidates = 0
for case in range(64000):
    fast = (case % 4 == 0)
    original = [f32(rng.random()) for _ in range(9)]
    comparison = [f32(rng.random()) for _ in range(9)]
    if fast:
        original[5:9] = [f32(0.0)] * 4
        comparison[5:9] = [f32(0.0)] * 4

    _, edge_prefix, corner_term, completed_raw = prefix_terms(original, comparison, fast)
    # For half of FULL cases, deliberately put the remaining budget between
    # edge and completed-corner bounds so the new third tier is exercised.
    if not fast and case % 2 == 1 and corner_term > 0.0:
        edge_bound = mul(0.27, edge_prefix)
        full_bound = mul(0.27, completed_raw)
        if full_bound > edge_bound:
            fraction = f32(0.20 + rng.random() * 0.60)
            remaining = add(edge_bound, mul(sub(full_bound, edge_bound), fraction))
            full_corner_candidates += 1
        else:
            remaining = f32(rng.random() * 0.40)
    else:
        remaining = f32(rng.random() * max(0.0001, mul(0.27, completed_raw) * 1.25))

    penalty = f32(rng.random() * 0.01)
    bounds = f32(0.25 if case % 19 == 0 else 0.0)
    best_score = add(add(remaining, penalty), bounds)
    pruned, reason, full_raw, recomputed_remaining = bounded_prune(
        original, comparison, best_score, penalty, bounds, fast
    )
    old_total = add(add(score_reference(original, comparison, fast), bounds), penalty)
    if pruned:
        assert old_total >= best_score, (
            f"unsafe {reason} prune case={case}, fast={fast}, "
            f"old={old_total}, best={best_score}, raw={full_raw}, budget={recomputed_remaining}"
        )
        if reason == "corners":
            assert not fast
            corner_pruned += 1
        elif reason == "budget":
            budget_pruned += 1
        elif reason == "edges":
            edge_pruned += 1
        elif reason == "center":
            center_pruned += 1
    checks += 1
    if fast:
        fast_checks += 1
    else:
        full_checks += 1

assert checks == 64000 and fast_checks == 16000 and full_checks == 48000
assert corner_pruned > 5000, f"Fixture failed to exercise post-corner pruning: {corner_pruned}"
assert full_corner_candidates > corner_pruned // 2
print(
    "M4.18 post-corner lower-bound regression passed: "
    f"{checks} binary32 candidates ({fast_checks} FAST, {full_checks} FULL); "
    f"pruned after corners={corner_pruned}, edges={edge_pruned}, center={center_pruned}, "
    f"empty budget={budget_pruned}; "
    "every pruned candidate's previous complete score is >= the current winner; "
    "FAST has no duplicate post-edge check and texture fetch count is unchanged."
)
