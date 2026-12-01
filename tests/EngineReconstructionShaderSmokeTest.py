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
    "decodeMotion(value.rg, encoding, rangeValue)",
    "pixel - safePhase * forward.xy",
    "pixel - (1.0 - safePhase) * backward.xy",
    "forward.z * consistencyAValue",
    "backward.z * consistencyBValue",
    "colorA * reliabilityA + colorB * reliabilityB",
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

# Numerical contract mirrored from the shader: exact tile-center addressing, reliability-weighted fusion,
# single-direction fallback, and deterministic nearest-frame fallback.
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

print("Engine bidirectional reconstruction shader source and fusion checks passed.")
