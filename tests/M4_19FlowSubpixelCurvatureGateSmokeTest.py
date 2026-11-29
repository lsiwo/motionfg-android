#!/usr/bin/env python3
"""Verify the subpixel concavity gate skips curvature without changing offsets."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")
start = FLOW.index("float subpixelOffset(")
end = FLOW.index("vec2 matchMotion(", start)
source = FLOW[start:end]
assert source.index("if (min(left, right) < center) return 0.0;") < source.index("float curvature = left + right - 2.0 * center;")
assert source.index("float curvature = left + right - 2.0 * center;") < source.index("if (curvature < 0.002) return 0.0;")
assert "return clamp(0.5 * (left - right) / curvature, -0.5, 0.5);" in source
assert "min(left, right) < center ||" not in source


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def bits(value):
    return struct.pack("!f", f32(value))


def add(a, b): return f32(f32(a) + f32(b))
def sub(a, b): return f32(f32(a) - f32(b))
def mul(a, b): return f32(f32(a) * f32(b))
def div(a, b): return f32(f32(a) / f32(b))


def old_offset(left, center, right):
    curvature = sub(add(left, right), mul(2.0, center))
    if min(left, right) < center or curvature < 0.002:
        return f32(0.0), True
    value = div(mul(0.5, sub(left, right)), curvature)
    return f32(min(0.5, max(-0.5, value))), True


def new_offset(left, center, right):
    if min(left, right) < center:
        return f32(0.0), False
    curvature = sub(add(left, right), mul(2.0, center))
    if curvature < 0.002:
        return f32(0.0), True
    value = div(mul(0.5, sub(left, right)), curvature)
    return f32(min(0.5, max(-0.5, value))), True


rng = random.Random(0x4D3419)
checks = 0
skipped_curvature = 0
curvature_evaluated = 0
# Randomized finite float32 triplets across both ordinary and wider ranges.
for i in range(120000):
    scale = (0.01, 0.25, 1.0, 4.0, 32.0)[i % 5]
    left = f32((rng.random() * 2.0 - 1.0) * scale)
    center = f32((rng.random() * 2.0 - 1.0) * scale)
    right = f32((rng.random() * 2.0 - 1.0) * scale)
    old, _ = old_offset(left, center, right)
    new, evaluated = new_offset(left, center, right)
    assert bits(old) == bits(new), (
        f"offset mismatch at {i}: left={left}, center={center}, right={right}, "
        f"old={old}, new={new}"
    )
    skipped_curvature += not evaluated
    curvature_evaluated += evaluated
    checks += 1

# Target exact branch boundaries, symmetric flanks, flat fits and clamped fits.
edge_values = [
    -32.0, -4.0, -1.0, -0.0, 0.0, 1e-6, 0.001, 0.001999, 0.002,
    0.002001, 0.01, 0.075, 0.5, 1.0, 4.0, 32.0,
]
for center in edge_values:
    for left in edge_values:
        for right in edge_values:
            left, c, right = f32(left), f32(center), f32(right)
            old, _ = old_offset(left, c, right)
            new, evaluated = new_offset(left, c, right)
            assert bits(old) == bits(new), (
                f"boundary mismatch: left={left}, center={c}, right={right}"
            )
            skipped_curvature += not evaluated
            curvature_evaluated += evaluated
            checks += 1

assert checks == 120000 + len(edge_values) ** 3
assert skipped_curvature > 60000, skipped_curvature
print(
    "M4.19 subpixel curvature gate regression passed: "
    f"{checks} binary32 triplets bit-identical; "
    f"curvature skipped={skipped_curvature}, evaluated={curvature_evaluated}."
)
