#!/usr/bin/env python3
"""Validate the RGBA8 fallback motion-vector codec and its shader plumbing."""
from pathlib import Path
import math

ROOT = Path(__file__).resolve().parents[1]
K = 1.5
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")
SCENE = (ROOT / "app/assets/shaders/scene.frag").read_text(encoding="utf-8")
RELIABILITY = (ROOT / "app/assets/shaders/reliability.frag").read_text(encoding="utf-8")
INTERPOLATE = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")
GLVIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")

for shader, name in ((FLOW, "flow"), (SCENE, "scene"),
                     (RELIABILITY, "reliability"), (INTERPOLATE, "interpolate")):
    assert "uniform int compactFlow;" in shader, f"{name} shader lacks codec selector"
    assert "FLOW_COMPACTION = 1.5" in shader, f"{name} shader codec constants diverged"
assert "vec4 encodeFlow(vec4 motion)" in FLOW
assert "vec4 decodeFlow(vec4 encoded)" in FLOW
assert "vec2 sampleSceneFlow(vec2 p)" in SCENE
assert "decodeSceneFlow(texelFetch(coarseMotion" in SCENE
assert "vec4 decodeMotionTexel(vec4 encoded)" in RELIABILITY
assert "decodeMotionTexel(texelFetch(motion" in RELIABILITY
assert "vec4 sampleFlow(vec2 at)" in INTERPOLATE
assert "if (compactFlow == 0 || quality == 0) return decodeFlow(texture(motion, at));" in INTERPOLATE
assert "decodeFlow(texelFetch(motion" in INTERPOLATE
assert "private int compactFlowEncoding() { return halfFlow ? 0 : 1; }" in GLVIDEO
for token in (
    'flow.integer(flowCompactFlowLocation, compactFlowEncoding());',
    'scene.integer(sceneCompactFlowLocation, compactFlowEncoding());',
    'validateMotion.integer(validateCompactFlowLocation, compactFlowEncoding());',
    'warp.integer(warpCompactFlowLocation, compactFlowEncoding());',
):
    assert token in GLVIDEO, f"Missing flow codec wiring: {token}"


def encode(x):
    return math.copysign(abs(x) * (1.0 + K) / (1.0 + K * abs(x)), x)


def decode(x):
    magnitude = min(1.0, abs(x))
    return math.copysign(magnitude / max(1.0e-6, 1.0 + K - K * magnitude), x)


def quantized_round_trip(x, compact):
    encoded = encode(x) if compact else x
    code = max(1, min(255, int(math.floor(128.0 + 127.0 * encoded + 0.5))))
    decoded_code = (code - 128.0) / 127.0
    return decode(decoded_code) if compact else decoded_code

# The reversible transform is monotonic, symmetric, and exact before storage quantization.
last = -1.0
for i in range(2001):
    x = -1.0 + 2.0 * i / 2000.0
    y = encode(x)
    assert -1.0 <= y <= 1.0
    assert y >= last - 1e-12
    assert abs(decode(y) - x) < 1e-12
    last = y
for x in (-1.0, -0.75, -0.25, 0.0, 0.25, 0.75, 1.0):
    assert abs(quantized_round_trip(x, True)) <= 1.0
    assert abs(quantized_round_trip(-x, True) + quantized_round_trip(x, True)) < 1e-12

# Small/medium displacement is the common case for adjacent game frames. The
# codec improves average quantization error in this range while retaining endpoints.
for limit, max_ratio in ((0.1, 0.65), (0.25, 0.75), (0.4, 0.82), (0.6, 0.92)):
    compact_error = linear_error = 0.0
    samples = 20001
    for i in range(samples):
        x = -limit + 2.0 * limit * i / (samples - 1)
        compact_error += abs(quantized_round_trip(x, True) - x)
        linear_error += abs(quantized_round_trip(x, False) - x)
    ratio = compact_error / linear_error
    assert ratio < max_ratio, f"codec did not improve range ±{limit:.2f}: ratio={ratio:.4f}"

# Motion texture encoding must be selected once per estimate and decoded by all consumers.
assert "private int compactFlowEncoding() { return halfFlow ? 0 : 1; }" in GLVIDEO
print("Motion-vector fallback codec passed: monotonic inverse mapping and lower 8-bit quantization error through 60% of the search span.")
