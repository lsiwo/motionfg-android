#!/usr/bin/env python3
"""Source and numerical guards for the isolated GLES bidirectional reconstruction pass."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/engine_reconstruct.frag").read_text(encoding="utf-8")
CPU_REFERENCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineBidirectionalReconstruction.java").read_text(encoding="utf-8")

for token in (
    "#version 300 es",
    "uniform sampler2D frameA;",
    "uniform sampler2D frameB;",
    "uniform sampler2D forwardFlow;",
    "uniform sampler2D backwardFlow;",
    "uniform sampler2D consistencyA;",
    "uniform sampler2D consistencyB",
    "uniform int hdr;",
    "/* COLOR_FUNCTIONS */",
    "vec3 blendWorkingColor(vec3 a, vec3 b, float weightB)",
    "fromLinearSrgb(mix(toLinearSrgb(a), toLinearSrgb(b), weightB))",
    "pqEncode(mix(pqLinear(a), pqLinear(b), weightB))",
    "blendWorkingColor(colorA, colorB, weightB)",
    "decodeMotion(value.rg, encoding, rangeValue)",
    "pixel - safePhase * forward.xy",
    "pixel - (1.0 - safePhase) * backward.xy",
    "forward.z * consistencyAValue",
    "backward.z * consistencyBValue",
    "sampleFrame(frameA, pixel)",
    "sampleFrame(frameB, pixel)",
    "(pixel - vec2(0.5 * safeTile)) / safeTile",
    "texture(source, uv).rgb",
):
    if token not in SHADER:
        raise SystemExit(f"FAIL: reconstruction shader missing: {token}")

for token in (
    "float sourceBx = x - (1.0f - phase) * bx;",
    "float sourceBy = y - (1.0f - phase) * by;",
    "float gx = clamp((x - 0.5f * tileSize) / tileSize",
    "float gy = clamp((y - 0.5f * tileSize) / tileSize",
):
    if token not in CPU_REFERENCE:
        raise SystemExit(f"FAIL: CPU reconstruction convention missing: {token}")

for forbidden in ("glReadPixels", "glFinish", "glClientWaitSync", "glWaitSync", "while ("):
    if forbidden in SHADER:
        raise SystemExit(f"FAIL: blocking/readback operation is forbidden: {forbidden}")

# Numerical contract mirrored from the shader: exact tile-center addressing,
# transfer-correct reliability fusion, single-direction fallback and nearest-frame fallback.
def srgb_to_linear(value):
    return value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4


def linear_to_srgb(value):
    value = max(0.0, min(1.0, value))
    return 12.92 * value if value <= 0.0031308 else 1.055 * value ** (1.0 / 2.4) - 0.055


def pq_linear(signal):
    t = max(0.0, min(1.0, signal)) ** (1.0 / 78.84375)
    return (max(t - 0.8359375, 0.0) / max(18.8515625 - 18.6875 * t, 0.0001)) ** (1.0 / 0.1593017578125)


def pq_encode(linear):
    t = max(0.0, min(1.0, linear)) ** 0.1593017578125
    return ((0.8359375 + 18.8515625 * t) / (1.0 + 18.6875 * t)) ** 78.84375


def blend_encoded(a, b, weight_b, hdr):
    if hdr:
        return pq_encode(pq_linear(a) * (1.0 - weight_b) + pq_linear(b) * weight_b)
    return linear_to_srgb(srgb_to_linear(a) * (1.0 - weight_b) + srgb_to_linear(b) * weight_b)


# The midpoint of black/white is 0.735356983 sRGB and is computed from
# the average decoded luminance, not from the average encoded code point.
def fuse(a, b, wa, wb, valid_a=True, valid_b=True, phase=0.5):
    if valid_a and valid_b and wa + wb > 0.0:
        return (a * wa + b * wb) / (wa + wb)
    if valid_a:
        return a
    if valid_b:
        return b
    return a if phase < 0.5 else b

# Flow grid samples are centered at tileSize * (index + 0.5).
for tile_size in (8, 16, 32, 64):
    for index in (0, 1, 7):
        center = tile_size * (index + 0.5)
        grid_position = (center - 0.5 * tile_size) / tile_size
        assert abs(grid_position - index) < 1e-7

assert abs(fuse(0.2, 0.6, 1.0, 1.0) - 0.4) < 1e-7
assert abs(fuse(0.2, 0.8, 1.0, 0.0, True, False) - 0.2) < 1e-7
assert abs(fuse(0.2, 0.8, 0.0, 1.0, False, True) - 0.8) < 1e-7
assert abs(fuse(0.2, 0.8, 0.0, 0.0, False, False, 0.75) - 0.8) < 1e-7
sdr_midpoint = blend_encoded(0.0, 1.0, 0.5, False)
pq_midpoint = blend_encoded(0.0, 1.0, 0.5, True)
assert abs(sdr_midpoint - 0.735356983) < 1e-6
assert abs(pq_midpoint - 0.926546704) < 1e-6, f"Unexpected PQ midpoint: {pq_midpoint:.9f}"
assert abs(blend_encoded(0.25, 0.25, 0.37, False) - 0.25) < 1e-7
assert abs(blend_encoded(0.25, 0.25, 0.37, True) - 0.25) < 1e-7

print("Engine bidirectional reconstruction shader source and transfer-correct fusion checks passed.")
