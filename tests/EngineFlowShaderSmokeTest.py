#!/usr/bin/env python3
"""Source and numerical checks for the experimental MotionFG 1.4.0 flow shader."""
from pathlib import Path
import random

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/assets/shaders/engine_flow.frag").read_text(encoding="utf-8")

required = (
    "#version 300 es",
    "uniform sampler2D previousLuma;",
    "uniform sampler2D currentLuma;",
    "uniform sampler2D coarseFlow;",
    "uniform int hasPrior;",
    "uniform int flowEncoding;",
    "uniform int tileSize;",
    "uniform int searchRadius;",
    "uniform int patchRadius;",
    "uniform int levelScale;",
    "uniform int maxBaseDisplacement;",
    "uniform vec2 flowGridSize;",
    "textureSize(previousLuma, 0)",
    "textureSize(currentLuma, 0)",
    "any(notEqual(previousSize, currentSize))",
    "never manufacture motion by",
    "max(flowGridSize, vec2(1.0))",
    "texelFetch(previousLuma",
    "texelFetch(currentLuma",
    "texelFetch(coarseFlow",
    "ivec2 candidateLo = max(ivec2(-safeSearchRadius), ivec2(-displacementLimit) - predicted);",
    "ivec2 candidateHi = min(ivec2(safeSearchRadius), ivec2(displacementLimit) - predicted);",
    "for (int candidateY = candidateLo.y; candidateY <= candidateHi.y; ++candidateY)",
    "for (int candidateX = candidateLo.x; candidateX <= candidateHi.x; ++candidateX)",
    "for (int py = -2; py <= 2; ++py)",
    "for (int px = -2; px <= 2; ++px)",
    "coarseVector * 2.0",
    "flowConfidence = vec4(outputMotion, confidence, clamp(bestCost, 0.0, 1.0));",
    "(coarseVector * 255.0 - 128.0) / 127.0",
    "outputMotion / encodeRange * 127.0 + 128.0",
    "vec2(128.0 / 255.0)",
    "float uniqueness = secondCost < 1.0e5",
    "float parabolicSubpixel(float minusCost, float centerCost, float plusCost)",
    "return clamp(0.5 * (minusCost - plusCost) / curvature, -0.5, 0.5)",
    "if (confidence >= 0.15 && matchingMode != 2)",
    "localX > -safeSearchRadius && localX < safeSearchRadius",
    "localY > -safeSearchRadius && localY < safeSearchRadius",
    "refinedOffset.x += parabolicSubpixel(minusCostX, bestCost, plusCostX)",
    "refinedOffset.y += parabolicSubpixel(minusCostY, bestCost, plusCostY)",
)
for token in required:
    if token not in SOURCE:
        raise SystemExit(f"FAIL: engine flow shader is missing: {token}")

for token in ("imageSizeNotAvailable", "glReadPixels", "glFinish",
              "glClientWaitSync", "glWaitSync", "while ("):
    if token in SOURCE:
        raise SystemExit(f"FAIL: invalid or blocking operation in flow shader: {token}")

if "clamp(searchRadius, 1, 8)" not in SOURCE:
    raise SystemExit("FAIL: candidate search radius must be hard-bounded to [1, 8]")
if "clamp(patchRadius, 1, 2)" not in SOURCE:
    raise SystemExit("FAIL: patch radius must be hard-bounded to [1, 2]")
if "smoothstep(0.0002, 0.008, variance)" not in SOURCE:
    raise SystemExit("FAIL: low-texture ambiguity must reduce confidence")

print("Engine flow shader source checks passed.")


def clamp(value, low, high):
    return min(high, max(low, value))


def parabolic_subpixel(minus_cost, center_cost, plus_cost):
    curvature = minus_cost - 2.0 * center_cost + plus_cost
    if curvature <= 1.0e-5:
        return 0.0
    return clamp(0.5 * (minus_cost - plus_cost) / curvature, -0.5, 0.5)


for expected in (-0.45, -0.25, 0.20, 0.45):
    # Three samples from a parabola whose minimum is at the expected offset.
    minus = (1.0 + expected) ** 2 + 0.07
    center = expected ** 2 + 0.07
    plus = (1.0 - expected) ** 2 + 0.07
    assert abs(parabolic_subpixel(minus, center, plus) - expected) < 1.0e-7
assert parabolic_subpixel(1.0, 1.0, 1.0) == 0.0
assert parabolic_subpixel(0.0, 1.0, 0.0) == 0.0  # concave cost curve fails closed


def translated_pair(width, height, dx, dy, seed=7014):
    rng = random.Random(seed)
    previous = [[rng.randrange(256) / 255.0 for _ in range(width)]
                for _ in range(height)]
    current = []
    for y in range(height):
        row = []
        for x in range(width):
            sx = clamp(x - dx, 0, width - 1)
            sy = clamp(y - dy, 0, height - 1)
            row.append(previous[sy][sx])
        current.append(row)
    return previous, current


def patch_match(previous, current, center, radius, search_radius,
                displacement_limit, prior=(0, 0)):
    height = len(previous)
    width = len(previous[0])
    best = float("inf")
    second = float("inf")
    best_offset = tuple(prior)
    for oy in range(-search_radius, search_radius + 1):
        for ox in range(-search_radius, search_radius + 1):
            dx = prior[0] + ox
            dy = prior[1] + oy
            if abs(dx) > displacement_limit or abs(dy) > displacement_limit:
                continue
            cost = 0.0
            count = 0
            for py in range(-radius, radius + 1):
                for px in range(-radius, radius + 1):
                    ax = clamp(center[0] + px, 0, width - 1)
                    ay = clamp(center[1] + py, 0, height - 1)
                    bx = clamp(center[0] + dx + px, 0, width - 1)
                    by = clamp(center[1] + dy + py, 0, height - 1)
                    cost += abs(previous[ay][ax] - current[by][bx])
                    count += 1
            cost /= count
            if cost < best:
                second, best = best, cost
                best_offset = (dx, dy)
            elif cost < second:
                second = cost

    values = []
    for py in range(-radius, radius + 1):
        for px in range(-radius, radius + 1):
            x = clamp(center[0] + px, 0, width - 1)
            y = clamp(center[1] + py, 0, height - 1)
            values.append(previous[y][x])
    mean = sum(values) / len(values)
    variance = sum(v * v for v in values) / len(values) - mean * mean
    texture = clamp((variance - 0.0002) / (0.008 - 0.0002), 0.0, 1.0)
    uniqueness = 0.0 if second == float("inf") else clamp(
        (second - best) / max(second, 0.02), 0.0, 1.0)
    confidence = texture * uniqueness * (1.0 - clamp(
        (best - 0.04) / (0.22 - 0.04), 0.0, 1.0))
    return best_offset, best, confidence


previous, current = translated_pair(64, 48, 3, -2)
offset, error, confidence = patch_match(
    previous, current, (30, 24), radius=2, search_radius=4,
    displacement_limit=8)
assert offset == (3, -2), (offset, error, confidence)
assert error < 1e-8, error
assert confidence > 0.5, confidence

# A coarser vector of (1.5, -1) becomes the fine-level prior (3, -2).
offset_prior, error_prior, _ = patch_match(
    previous, current, (30, 24), radius=2, search_radius=1,
    displacement_limit=8, prior=(3, -2))
assert offset_prior == (3, -2), (offset_prior, error_prior)

flat = [[0.5] * 24 for _ in range(24)]
flat_offset, flat_error, flat_confidence = patch_match(
    flat, flat, (12, 12), radius=2, search_radius=3,
    displacement_limit=8)
assert flat_error == 0.0
assert flat_confidence == 0.0, flat_confidence

# Even when the true shift is larger, the configured displacement limit wins.
bounded_a, bounded_b = translated_pair(64, 48, 5, 0, seed=7015)
bounded_offset, _, _ = patch_match(
    bounded_a, bounded_b, (30, 24), radius=2, search_radius=8,
    displacement_limit=2)
assert abs(bounded_offset[0]) <= 2 and abs(bounded_offset[1]) <= 2

# Edge-clamped patches must remain finite and never address outside the image.
edge_offset, edge_error, _ = patch_match(
    previous, current, (0, 0), radius=2, search_radius=2,
    displacement_limit=4)
assert all(abs(v) <= 4 for v in edge_offset)
assert edge_error >= 0.0 and edge_error < float("inf")

def encode_rgba8_axis(value, displacement_limit):
    span = max(1, displacement_limit)
    bounded = clamp(value, -span, span)
    encoded_byte = round((bounded / span * 127.0) + 128.0)
    return encoded_byte / 255.0


def decode_rgba8_axis(sample, displacement_limit):
    span = max(1, displacement_limit)
    encoded_byte = sample * 255.0
    return (encoded_byte - 128.0) / 127.0 * span


for span in (1, 2, 4, 8, 16, 32, 64):
    # Neutral motion has an exact zero representation in the fallback format.
    assert decode_rgba8_axis(encode_rgba8_axis(0, span), span) == 0.0
    for value in range(-span, span + 1):
        restored = decode_rgba8_axis(encode_rgba8_axis(value, span), span)
        assert abs(restored - value) <= span / 127.0 + 1e-6
        assert -span - 1e-6 <= restored <= span + 1e-6

print("Engine flow numerical checks passed: integer translation, subpixel parabolas, prior refinement, flat ambiguity, bounds, edges and RGBA8 signed-flow encoding.")


# M1.4.5: exact top-two SAD pruning preserves the exhaustive search result.
for token in (
    "int radius, float cutoff)",
    "float expectedSamples = float((radius * 2 + 1) * (radius * 2 + 1));",
    "error > cutoff * expectedSamples",
    "currentSize, safePatchRadius, secondCost);",
    "safePatchRadius, 1.0e6)",
):
    if token not in SOURCE:
        raise SystemExit(f"FAIL: exact bounded SAD pruning is missing: {token}")

def patch_match_pruned(previous, current, center, radius, search_radius,
                       displacement_limit, prior=(0, 0)):
    height, width = len(previous), len(previous[0])
    best, second = float("inf"), float("inf")
    best_offset = tuple(prior)
    taps = 0
    sample_count = (radius * 2 + 1) ** 2
    for oy in range(-search_radius, search_radius + 1):
        for ox in range(-search_radius, search_radius + 1):
            dx, dy = prior[0] + ox, prior[1] + oy
            if abs(dx) > displacement_limit or abs(dy) > displacement_limit:
                continue
            error, abandoned = 0.0, False
            for py in range(-radius, radius + 1):
                if abandoned:
                    break
                for px in range(-radius, radius + 1):
                    ax, ay = clamp(center[0] + px, 0, width - 1), clamp(center[1] + py, 0, height - 1)
                    bx, by = clamp(center[0] + dx + px, 0, width - 1), clamp(center[1] + dy + py, 0, height - 1)
                    error += abs(previous[ay][ax] - current[by][bx])
                    taps += 2
                    if second < 1.0e5 and error > second * sample_count:
                        abandoned = True
                        break
            if abandoned:
                continue
            cost = error / sample_count
            if cost < best:
                second, best = best, cost
                best_offset = (dx, dy)
            elif cost < second:
                second = cost
    values = [previous[clamp(center[1]+py, 0, height-1)][clamp(center[0]+px, 0, width-1)]
              for py in range(-radius, radius+1) for px in range(-radius, radius+1)]
    mean = sum(values) / len(values)
    variance = sum(v*v for v in values) / len(values) - mean*mean
    texture = clamp((variance - 0.0002) / (0.008 - 0.0002), 0.0, 1.0)
    uniqueness = 0.0 if second == float("inf") else clamp((second-best)/max(second,0.02),0.0,1.0)
    confidence = texture * uniqueness * (1.0 - clamp((best-0.04)/(0.22-0.04),0.0,1.0))
    full_taps = (2*search_radius+1)**2 * sample_count * 2
    return best_offset, best, confidence, taps, full_taps

pruned = patch_match_pruned(previous, current, (30,24), radius=2,
                            search_radius=4, displacement_limit=8)
exhaustive = patch_match(previous, current, (30,24), radius=2,
                         search_radius=4, displacement_limit=8)
assert pruned[:3] == exhaustive, (pruned[:3], exhaustive)
assert pruned[3] < pruned[4], (pruned[3], pruned[4])
print("Engine flow exact SAD pruning passed: the best/second-best result is unchanged with fewer candidate texture fetches.")


# MotionFG 2.0: independent host numerical checks for the new correlation cost.
# This is not a GPU execution or driver certification.
import math

for token in (
    "uniform int matchingMode;",
    "float patchCorrelation(",
    "any(lessThan(target + lo, ivec2(0)))",
    "any(greaterThanEqual(target + hi, currentSize))",
    "if (va < varianceFloor || vb < varianceFloor) return 1.0e6;",
    "covariance * inversesqrt(va * vb)",
    "return 0.5 * (1.0 - correlation);",
    "return patchSad(center, offset, previousSize, currentSize, radius, cutoff);",
    "float cost = matchingCost(center, candidate, previousSize,",
    "minusCost >= 1.0e5 || plusCost >= 1.0e5",
):
    assert token in SOURCE, token

def correlation_cost(a, b, center, offset, radius):
    w, h = len(a[0]), len(a)
    cx, cy = center
    dx, dy = offset
    lo_x, hi_x = max(-radius, -cx), min(radius, w - 1 - cx)
    lo_y, hi_y = max(-radius, -cy), min(radius, h - 1 - cy)
    if (cx + dx + lo_x < 0 or cx + dx + hi_x >= w
            or cy + dy + lo_y < 0 or cy + dy + hi_y >= h):
        return 1e6
    pairs = [(a[cy+y][cx+x], b[cy+y+dy][cx+x+dx])
             for y in range(lo_y, hi_y+1) for x in range(lo_x, hi_x+1)]
    n = len(pairs)
    if n < 4:
        return 1e6
    sa = sum(x for x, y in pairs)
    sb = sum(y for x, y in pairs)
    va = max(0, n*sum(x*x for x, y in pairs)-sa*sa)
    vb = max(0, n*sum(y*y for x, y in pairs)-sb*sb)
    if min(va, vb) < 4/65025*n*n:
        return 1e6
    cov = n*sum(x*y for x, y in pairs)-sa*sb
    return .5*(1-clamp(cov/math.sqrt(va*vb), -1, 1))

a, b = translated_pair(64, 48, 3, -2, seed=2020)
b = [[0.55*x+0.38 for x in row] for row in b]
scores = [(correlation_cost(a, b, (30,24), (dx,dy), 2), dx*dx+dy*dy, dx, dy)
          for dy in range(-4,5) for dx in range(-4,5)]
assert min(scores)[2:] == (3,-2)
assert min(scores)[0] < 1e-8
assert correlation_cost(a, b, (0,0), (-1,0), 2) == 1e6
assert correlation_cost(flat, flat, (12,12), (0,0), 2) == 1e6
assert correlation_cost(a, a, (30,24), (0,0), 2) < 1e-8
print("MotionFG 2.0 correlation shader numerical contract passed: translation, gain/offset, flat rejection, border rejection and static match.")


# MotionFG 2.0: exact ordered intersection of search and displacement bounds.
# Exhaust every valid scalar prior, limit and radius; the 2D loop is the
# Cartesian product with Y as its outer axis, so axis equality preserves ties.
axis_checks = 0
for limit in range(65):
    for prior in range(-limit, limit + 1):
        for radius in range(1, 9):
            original = [d for d in range(-8, 9)
                        if abs(d) <= radius and abs(prior + d) <= limit]
            clipped = list(range(max(-radius, -limit - prior),
                                 min(radius, limit - prior) + 1))
            assert original == clipped and 1 <= len(clipped) <= 17
            axis_checks += 1
assert axis_checks == 33800
for limit, prior, radius in [(0, (0, 0), 8), (2, (2, -2), 8),
                             (64, (-64, 64), 1), (32, (0, 0), 2),
                             (64, (17, -19), 8)]:
    original = [(prior[0]+x, prior[1]+y)
                for y in range(-8, 9) for x in range(-8, 9)
                if abs(x) <= radius and abs(y) <= radius
                and abs(prior[0]+x) <= limit and abs(prior[1]+y) <= limit]
    clipped = [(prior[0]+x, prior[1]+y)
               for y in range(max(-radius, -limit-prior[1]), min(radius, limit-prior[1])+1)
               for x in range(max(-radius, -limit-prior[0]), min(radius, limit-prior[0])+1)]
    assert original == clipped
print(f"Exact ordered search bounds: {axis_checks} scalar cases and 5 two-dimensional cases passed.")
