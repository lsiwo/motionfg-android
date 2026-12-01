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
    "uniform int tileSize;",
    "uniform int searchRadius;",
    "uniform int patchRadius;",
    "uniform int levelScale;",
    "uniform int maxBaseDisplacement;",
    "uniform ivec2 flowGridSize;",
    "textureSize(previousLuma, 0)",
    "textureSize(currentLuma, 0)",
    "vec2(max(flowGridSize, ivec2(1)))",
    "texelFetch(previousLuma",
    "texelFetch(currentLuma",
    "texelFetch(coarseFlow",
    "for (int candidateY = -8; candidateY <= 8; ++candidateY)",
    "for (int candidateX = -8; candidateX <= 8; ++candidateX)",
    "for (int py = -2; py <= 2; ++py)",
    "for (int px = -2; px <= 2; ++px)",
    "coarseVector * 2.0",
    "flowConfidence = vec4(vec2(bestOffset), confidence, bestCost);",
    "float uniqueness = secondCost < 1.0e5",
)
for token in required:
    if token not in SOURCE:
        raise SystemExit(f"FAIL: engine flow shader is missing: {token}")

for token in ("imageSizeNotAvailable", "glReadPixels", "glFinish",
              "glClientWaitSync", "glWaitSync", "while ("):
    if token in SOURCE:
        raise SystemExit(f"FAIL: invalid or blocking operation in flow shader: {token}")

if "clamp(searchRadius, 0, 8)" not in SOURCE:
    raise SystemExit("FAIL: candidate search radius must be hard-bounded to eight")
if "clamp(patchRadius, 0, 2)" not in SOURCE:
    raise SystemExit("FAIL: patch radius must be hard-bounded to two")
if "smoothstep(0.0002, 0.008, variance)" not in SOURCE:
    raise SystemExit("FAIL: low-texture ambiguity must reduce confidence")

print("Engine flow shader source checks passed.")


def clamp(value, low, high):
    return min(high, max(low, value))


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

print("Engine flow numerical checks passed: translation, prior refinement, flat ambiguity, bounds and edges.")
