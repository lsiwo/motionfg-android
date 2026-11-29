#!/usr/bin/env python3
"""Verify saturated structural weights skip smoothstep with identical binary32 scores."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")
start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(", start)
helper = FLOW[start:end]

# The upper-edge branch must assign the exact saturated factor and bypass the
# sole smoothstep call; lower-contrast patches still use comparison contrast.
saturated = helper.index("if (contrastA >= 0.075)")
constant = helper.index("structureWeight = 0.72;")
else_branch = helper.index("float detail = max(contrastA, patchContrast(comparison));")
low_gate = helper.index("if (detail <= 0.012) return raw;")
interpolation = helper.index("structureWeight = 0.72 * smoothstep(0.012, 0.075, detail);")
mean = helper.index("float meanB = patchMean(comparison);")
structural = helper.index("float structural =")
assert saturated < constant < else_branch < low_gate < interpolation < mean < structural
assert helper.count("smoothstep(0.012, 0.075, detail)") == 1
assert helper.count("patchContrast(comparison)") == 1
assert helper.count("patchMean(comparison)") == 1
assert "return mix(raw, structural, structureWeight);" in helper


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def as_u32(value):
    return struct.unpack("!I", struct.pack("!f", f32(value)))[0]


def from_u32(bits):
    return struct.unpack("!f", struct.pack("!I", bits))[0]


def adjacent(value, delta):
    bits = as_u32(value)
    return from_u32(bits + delta)


def add(a, b):
    return f32(f32(a) + f32(b))


def sub(a, b):
    return f32(f32(a) - f32(b))


def mul(a, b):
    return f32(f32(a) * f32(b))


def div(a, b):
    return f32(f32(a) / f32(b))


def smoothstep(edge0, edge1, value):
    t = div(sub(value, edge0), sub(edge1, edge0))
    t = f32(min(1.0, max(0.0, t)))
    return mul(mul(t, t), sub(3.0, mul(2.0, t)))


def old_score(raw, structural, contrast_a, contrast_b):
    detail = max(f32(contrast_a), f32(contrast_b))
    weight = mul(0.72, smoothstep(0.012, 0.075, detail))
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


def optimized_score(raw, structural, contrast_a, contrast_b, counters):
    contrast_a = f32(contrast_a)
    if contrast_a >= f32(0.075):
        weight = f32(0.72)
        counters["smoothstep_skips"] += 1
    else:
        detail = max(contrast_a, f32(contrast_b))
        if detail <= f32(0.012):
            counters["zero_weight_returns"] += 1
            return f32(raw)
        weight = mul(0.72, smoothstep(0.012, 0.075, detail))
        counters["smoothstep_calls"] += 1
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


rng = random.Random(0x4D3416)
thresholds = [
    f32(0.0), f32(0.012), adjacent(0.012, -1), adjacent(0.012, 1),
    f32(0.075), adjacent(0.075, -1), adjacent(0.075, 1), f32(0.2),
    f32(0.5), f32(1.0),
]
counters = {"smoothstep_skips": 0, "smoothstep_calls": 0, "zero_weight_returns": 0}
checks = 0

# Systematically cover exact and adjacent binary32 values at both smoothstep
# boundaries, then stress the entire [0,1] contrast range with random scores.
for i in range(64000):
    if i % 4 == 0:
        contrast_a = thresholds[(i // 4) % len(thresholds)]
    else:
        contrast_a = f32(rng.random())
    if i % 5 == 0:
        contrast_b = thresholds[(i // 5 + 3) % len(thresholds)]
    else:
        contrast_b = f32(rng.random())
    raw = f32(rng.random() * 0.4)
    structural = f32(rng.random() * 0.4)

    expected = old_score(raw, structural, contrast_a, contrast_b)
    actual = optimized_score(raw, structural, contrast_a, contrast_b, counters)
    assert expected == actual, (
        f"binary32 score drift #{i}: A={contrast_a!r} B={contrast_b!r} "
        f"expected={expected!r} actual={actual!r}"
    )
    checks += 1

assert checks == 64000
assert counters["smoothstep_skips"] > 0
assert counters["smoothstep_calls"] > 0
assert counters["zero_weight_returns"] > 0
print(
    "M4.16 saturated structural-weight regression passed: "
    f"{checks} binary32 score comparisons are bit-identical; "
    f"{counters['smoothstep_skips']} exact saturated weights bypass smoothstep, "
    f"{counters['smoothstep_calls']} lower-contrast cases retain smoothstep, "
    f"and {counters['zero_weight_returns']} zero-weight cases return raw."
)
