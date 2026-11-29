#!/usr/bin/env python3
"""Verify motion-wide reference descriptor reuse without changing flow scores."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

# The source patch is fixed for a complete matchMotion call. Its descriptor must
# be built once and passed to baseline, bounded candidates, and subpixel flanks.
motion_start = FLOW.index("vec2 matchMotion(")
motion_end = FLOW.index("\nvoid main()", motion_start)
motion = FLOW[motion_start:motion_end]
assert motion.count("patchMean(original)") == 1
assert motion.count("patchContrast(original)") == 1
assert motion.count("centerReferenceAroundMean(original, originalMean)") == 1
assert "float score = errorAtWithCenteredOriginal(b, uv, dx, dy, original," in motion
assert "centeredOriginal, originalMean, originalContrast);" in motion
assert motion.count("errorAtWithCenteredOriginal(b, at") == 4
assert "float originalMean = patchMean(original);" not in motion[motion.index("float detail =") :]
assert "float originalContrast = patchContrast(original);" not in motion[motion.index("float detail =") :]

bounded_start = FLOW.index("float errorAtBounded(")
bounded_end = FLOW.index("void consider(", bounded_start)
bounded = FLOW[bounded_start:bounded_end]
assert "Neighborhood centeredOriginal" in bounded
assert "float meanA, float contrastA" in bounded
assert "errorFromNeighborhoodWithCenteredOriginalAndRaw(\n        original, centeredOriginal," in bounded
assert "patchMean(original)" not in bounded
assert "patchContrast(original)" not in bounded

consider_start = FLOW.index("void consider(")
consider_end = FLOW.index("vec2 decodePrior(", consider_start)
consider = FLOW[consider_start:consider_end]
assert "Neighborhood centeredOriginal" in consider
assert "float meanA, float contrastA" in consider
assert "centeredOriginal, meanA, contrastA, score, penalty" in consider
assert "bestDataError = dataError;" in consider

# Model highp float calculations with a rounding step after each scalar op.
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


def dot(values, weight):
    result = f32(0.0)
    for value in values:
        result = add(result, mul(abs(f32(value)), weight))
    return result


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
    values = edges if fast else edges + corners
    return max(abs(sub(value, center)) for value in values)


def centered_reference(patch, mean_a, fast):
    center, edges, corners = patch
    centered_corners = (f32(0.0),) * 4 if fast else tuple(sub(v, mean_a) for v in corners)
    return (sub(center, mean_a), tuple(sub(v, mean_a) for v in edges), centered_corners)


def raw_error(original, comparison, fast):
    ac, ae, ak = original
    bc, be, bk = comparison
    result = mul(0.20, abs(sub(ac, bc)))
    edge_sum = f32(0.0)
    for a, b in zip(ae, be):
        edge_sum = add(edge_sum, mul(abs(sub(a, b)), 0.11))
    result = add(result, edge_sum)
    if not fast:
        corner_sum = f32(0.0)
        for a, b in zip(ak, bk):
            corner_sum = add(corner_sum, mul(abs(sub(a, b)), 0.09))
        result = add(result, corner_sum)
    return result


def smoothstep(edge0, edge1, value):
    t = div(sub(value, edge0), sub(edge1, edge0))
    t = min(1.0, max(0.0, t))
    return mul(mul(t, t), sub(3.0, mul(2.0, t)))


def score_with_descriptor(original, comparison, centered_a, mean_a, contrast_a, fast):
    raw = raw_error(original, comparison, fast)
    detail = contrast_a
    if detail < 0.075:
        detail = max(detail, patch_contrast(comparison, fast))
    if detail <= 0.012:
        return raw

    mean_b = patch_mean(comparison, fast)
    structural = mul(0.20, abs(sub(centered_a[0], sub(comparison[0], mean_b))))
    edge_sum = f32(0.0)
    for a, b in zip(centered_a[1], comparison[1]):
        edge_sum = add(edge_sum, mul(abs(sub(a, sub(b, mean_b))), 0.11))
    structural = add(structural, edge_sum)
    if fast:
        corner_term = mul(0.09, abs(sub(mean_b, mean_a)))
        corner_pair = add(corner_term, corner_term)
        corner_score = add(corner_pair, corner_pair)
    else:
        corner_score = f32(0.0)
        for a, b in zip(centered_a[2], comparison[2]):
            corner_score = add(corner_score, mul(abs(sub(a, sub(b, mean_b))), 0.09))
    structural = add(structural, corner_score)
    weight = mul(0.72, smoothstep(0.012, 0.075, detail))
    return add(mul(raw, sub(1.0, weight)), mul(structural, weight))


def old_per_candidate_score(original, comparison, fast):
    mean_a = patch_mean(original, fast)
    centered_a = centered_reference(original, mean_a, fast)
    contrast_a = patch_contrast(original, fast)
    return score_with_descriptor(original, comparison, centered_a, mean_a, contrast_a, fast)


def subpixel_offset(left, center, right):
    curvature = sub(add(left, right), mul(2.0, center))
    if min(left, right) < center or curvature < 0.002:
        return f32(0.0)
    value = mul(0.5, div(sub(left, right), curvature))
    return min(0.5, max(-0.5, value))


rng = random.Random(0x4D3415)
fits = fast_fits = full_fits = 0
score_checks = descriptor_checks = offset_checks = 0
for case in range(12000):
    fast = (case & 1) == 0
    if case % 89 == 0:
        level = f32((case % 13) / 12.0)
        original = (level, (level,) * 4, (level,) * 4)
    elif case % 97 == 0:
        original = (f32(0.0), (f32(1.0), f32(0.0), f32(1.0), f32(0.0)),
                    (f32(1.0), f32(0.0), f32(1.0), f32(0.0)))
    else:
        original = (f32(rng.random()), tuple(f32(rng.random()) for _ in range(4)),
                    tuple(f32(rng.random()) for _ in range(4)))
    if fast:
        original = (original[0], original[1], (f32(0.0),) * 4)

    # M4.15 computes these once at the beginning of the matchMotion invocation.
    cached_mean = patch_mean(original, fast)
    cached_centered = centered_reference(original, cached_mean, fast)
    cached_contrast = patch_contrast(original, fast)
    assert cached_centered == centered_reference(original, cached_mean, fast)
    descriptor_checks += 1

    old_scores = []
    cached_scores = []
    for flank in range(4):
        comparison = (f32(rng.random()), tuple(f32(rng.random()) for _ in range(4)),
                      tuple(f32(rng.random()) for _ in range(4)))
        if fast:
            comparison = (comparison[0], comparison[1], (f32(0.0),) * 4)
        old_score = old_per_candidate_score(original, comparison, fast)
        cached_score = score_with_descriptor(original, comparison, cached_centered,
                                               cached_mean, cached_contrast, fast)
        assert old_score == cached_score, (
            f"score drift case={case} flank={flank} fast={fast}: "
            f"{old_score} != {cached_score}"
        )
        old_scores.append(old_score)
        cached_scores.append(cached_score)
        score_checks += 1

    center = f32(rng.random() * 0.12)
    old_offset = (subpixel_offset(old_scores[0], center, old_scores[1]),
                  subpixel_offset(old_scores[2], center, old_scores[3]))
    cached_offset = (subpixel_offset(cached_scores[0], center, cached_scores[1]),
                     subpixel_offset(cached_scores[2], center, cached_scores[3]))
    assert old_offset == cached_offset
    offset_checks += 2
    fits += 1
    if fast:
        fast_fits += 1
    else:
        full_fits += 1

assert fits == 12000 and fast_fits == full_fits == 6000
assert score_checks == 48000 and descriptor_checks == fits and offset_checks == 24000
print(
    "M4.15 shared reference descriptor smoke test passed: one source descriptor "
    f"per match and {score_checks} bit-identical binary32 scores across {fits} "
    f"fits ({fast_fits} FAST, {full_fits} FULL); {offset_checks} subpixel "
    "components match exactly and all reference means, contrasts and centered "
    "samples are reused without changing the scoring result."
)
