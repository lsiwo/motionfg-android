#!/usr/bin/env python3
"""Source and float32 numerical guards for conservative flow candidate pruning."""
from pathlib import Path
import math
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

assert "structureWeight = 0.72;" in FLOW
assert "structureWeight = 0.72 * smoothstep(0.012, 0.075, detail);" in FLOW
assert "return mix(raw, structural, structureWeight);" in FLOW
assert "float remainingBudget = bestScore - motionPenalty - bounds;" in FLOW
assert "if (!(remainingBudget > 0.0)) return bestScore;" in FLOW
assert "0.27 * rawPartial >= remainingBudget" in FLOW
assert FLOW.count("0.27 * rawPartial >= remainingBudget") == 3, "Expected center, edge and FULL-corner lower-bound checks"
assert "0.27 to leave headroom for float rounding" in FLOW

bounded_start = FLOW.index("float errorAtBounded(")
bounded_end = FLOW.index("void consider(", bounded_start)
bounded = FLOW[bounded_start:bounded_end]
center_fetch = bounded.index("comparison.center = texture(image, p).r;")
center_guard = bounded.index("0.27 * rawPartial >= remainingBudget", center_fetch)
edge_fetch = bounded.index("comparison.edges = vec4(", center_guard)
edge_guard = bounded.index("0.27 * rawPartial >= remainingBudget", edge_fetch)
corner_fetch = bounded.index("comparison.corners =", edge_guard)
corner_guard = bounded.index("0.27 * rawPartial >= remainingBudget", corner_fetch)
score_call = bounded.index("errorFromNeighborhoodWithCenteredOriginalAndRaw(", corner_guard)
assert center_fetch < center_guard < edge_fetch < edge_guard < corner_fetch < corner_guard < score_call
assert "rawPartial += dot(abs(original.edges - comparison.edges), vec4(0.11));" in bounded
assert "comparison.corners = quality == 0 && refine != 0 ? vec4(0.0)" in bounded
assert "rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));" in bounded
corner_block_start = bounded.index("if (!(quality == 0 && refine != 0)) {")
corner_block_end = bounded.index("    }", corner_block_start)
corner_block = bounded[corner_block_start:corner_block_end]
assert "rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));" in corner_block
assert "if (0.27 * rawPartial >= remainingBudget) return bestScore;" in corner_block
assert corner_block.index("rawPartial += dot(") < corner_block.index("if (0.27 * rawPartial")
assert "return errorFromNeighborhoodWithCenteredOriginalAndRaw(" in bounded
assert "comparison, meanA, contrastA, rawPartial) + bounds;" in bounded

consider_start = FLOW.index("void consider(")
consider_end = FLOW.index("vec2 decodePrior(", consider_start)
consider = FLOW[consider_start:consider_end]
assert "float dataError = errorAtBounded(image, uv + test, dx, dy, original,\n                                     centeredOriginal, meanA, contrastA, score, penalty);" in consider
assert "float e = dataError + penalty;" in consider
assert "bestDataError = dataError;" in consider
assert "if (e < score)" in consider, "Strict winner comparison must remain unchanged"
assert "errorAt(image" not in consider

# The exact path used by zero-motion and subpixel probes remains unbounded.
exact_start = FLOW.index("float errorAt(sampler2D")
exact_end = FLOW.index("// A conservative partial-error bound", exact_start)
exact = FLOW[exact_start:exact_end]
assert "around(image, p, dx, dy)" in exact
assert "errorFromNeighborhood(original, around(image, p, dx, dy)) + outsidePenalty(p)" in exact

# Model shader highp float using IEEE-754 binary32 rounding after operations.
def f32(value: float) -> float:
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]

def add(a: float, b: float) -> float:
    return f32(f32(a) + f32(b))

def mul(a: float, b: float) -> float:
    return f32(f32(a) * f32(b))

def sub(a: float, b: float) -> float:
    return f32(f32(a) - f32(b))

def absolute(a: float) -> float:
    return f32(abs(f32(a)))

def dot4(values, weight: float) -> float:
    # Emulate a simple ordered four-term dot accumulation.
    result = f32(0.0)
    for value in values:
        result = add(result, mul(value, weight))
    return result

def mean_patch(values, fast_refine: bool) -> float:
    indices = range(5) if fast_refine else range(9)
    total = f32(0.0)
    for index in indices:
        total = add(total, values[index])
    return mul(total, f32(1.0 / (5.0 if fast_refine else 9.0)))

def contrast_patch(values, fast_refine: bool) -> float:
    center = values[0]
    values_to_check = values[1:5] if fast_refine else values[1:]
    return max(absolute(sub(value, center)) for value in values_to_check)

def smoothstep(edge0: float, edge1: float, value: float) -> float:
    t = f32((value - edge0) / (edge1 - edge0))
    t = min(1.0, max(0.0, t))
    return mul(mul(t, t), sub(3.0, mul(2.0, t)))

def full_error(original, comparison, fast_refine: bool, outside: bool) -> float:
    raw = mul(0.20, absolute(sub(original[0], comparison[0])))
    raw = add(raw, dot4([absolute(sub(a, b)) for a, b in zip(original[1:5], comparison[1:5])], 0.11))
    raw = add(raw, dot4([absolute(sub(a, b)) for a, b in zip(original[5:9], comparison[5:9])], 0.09))
    mean_a = mean_patch(original, fast_refine)
    mean_b = mean_patch(comparison, fast_refine)
    structural = mul(0.20, absolute(sub(sub(original[0], mean_a), sub(comparison[0], mean_b))))
    structural = add(structural, dot4([
        absolute(sub(sub(a, mean_a), sub(b, mean_b)))
        for a, b in zip(original[1:5], comparison[1:5])], 0.11))
    structural = add(structural, dot4([
        absolute(sub(sub(a, mean_a), sub(b, mean_b)))
        for a, b in zip(original[5:9], comparison[5:9])], 0.09))
    detail = max(contrast_patch(original, fast_refine), contrast_patch(comparison, fast_refine))
    weight = mul(0.72, smoothstep(0.012, 0.075, detail))
    mixed = add(mul(raw, sub(1.0, weight)), mul(structural, weight))
    return add(mixed, 0.25 if outside else 0.0)

def lower_bound_prunes(original, comparison, best_score, motion_penalty, outside, fast_refine):
    bounds = 0.25 if outside else 0.0
    remaining = sub(sub(best_score, motion_penalty), bounds)
    if not remaining > 0.0:
        return True, "budget"
    raw_partial = mul(0.20, absolute(sub(original[0], comparison[0])))
    if mul(0.27, raw_partial) >= remaining:
        return True, "center"
    raw_partial = add(raw_partial, dot4([
        absolute(sub(a, b)) for a, b in zip(original[1:5], comparison[1:5])], 0.11))
    if mul(0.27, raw_partial) >= remaining:
        return True, "edges"
    if not fast_refine:
        raw_partial = add(raw_partial, dot4([
            absolute(sub(a, b)) for a, b in zip(original[5:9], comparison[5:9])], 0.09))
        if mul(0.27, raw_partial) >= remaining:
            return True, "corners"
    return False, "none"

rng = random.Random(0x4D44)
pruned_count = {"budget": 0, "center": 0, "edges": 0, "corners": 0}
for _ in range(1200):
    fast_refine = bool(rng.getrandbits(1))
    original = [f32(rng.random()) for _ in range(9)]
    baseline = f32(0.008 + rng.random() * 0.34)
    exhaustive_best = baseline
    bounded_best = baseline
    exhaustive_winner = -1
    bounded_winner = -1
    candidates = []
    for index in range(rng.randint(12, 48)):
        if rng.random() < 0.18:
            # Near matches exercise candidates whose full score can win.
            comparison = [f32(min(1.0, max(0.0, v + rng.uniform(-0.035, 0.035)))) for v in original]
        else:
            comparison = [f32(rng.random()) for _ in range(9)]
        motion_penalty = f32(rng.random() * 0.012)
        outside = rng.random() < 0.08
        candidates.append((comparison, motion_penalty, outside))

    for index, (comparison, motion_penalty, outside) in enumerate(candidates):
        actual = add(full_error(original, comparison, fast_refine, outside), motion_penalty)
        if actual < exhaustive_best:
            exhaustive_best = actual
            exhaustive_winner = index
        pruned, reason = lower_bound_prunes(
            original, comparison, bounded_best, motion_penalty, outside, fast_refine
        )
        if pruned:
            pruned_count[reason] += 1
            assert actual >= bounded_best, (
                f"Unsafe {reason} prune: candidate={actual}, best={bounded_best}"
            )
            continue
        if actual < bounded_best:
            bounded_best = actual
            bounded_winner = index

    assert bounded_best == exhaustive_best, "Pruning changed the best score"
    assert bounded_winner == exhaustive_winner, "Pruning changed the strict-< winner"

assert sum(pruned_count.values()) > 100, "Numerical fixture did not exercise meaningful pruning"
print(
    "M4.4 flow lower-bound pruning smoke test passed: source guards, binary32 conservative-bound "
    f"checks, 1200 exhaustive-equivalence searches; pruned={pruned_count}."
)
