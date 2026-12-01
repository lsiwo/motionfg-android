#!/usr/bin/env python3
"""Source and numerical guards for the isolated GLES bidirectional reconstruction pass."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/engine_reconstruct.frag").read_text(encoding="utf-8")

for token in (
    "#version 300 es",
    "uniform sampler2D frameA;",
    "uniform sampler2D frameB;",
    "uniform sampler2D forwardFlow;",
    "uniform sampler2D backwardFlow;",
    "uniform sampler2D consistencyMask;",
    "decodeMotion(value.rg, encoding, rangeValue)",
    "pixel - safePhase * forward.xy",
    "pixel + (1.0 - safePhase) * backward.xy",
    "forward.z * consistency",
    "backward.z * consistency",
    "colorA * reliabilityA + colorB * reliabilityB",
    "safePhase < 0.5 ? frameA : frameB",
    "texture(source, uv).rgb",
):
    if token not in SHADER:
        raise SystemExit(f"FAIL: reconstruction shader missing: {token}")

for forbidden in ("glReadPixels", "glFinish", "glClientWaitSync", "glWaitSync", "while ("):
    if forbidden in SHADER:
        raise SystemExit(f"FAIL: blocking/readback operation is forbidden: {forbidden}")

# Numerical contract mirrored from the shader: reliability-weighted fusion,
# single-direction fallback, and deterministic nearest-frame fallback.
def fuse(a, b, wa, wb, valid_a=True, valid_b=True, phase=0.5):
    if valid_a and valid_b and wa + wb > 0.0:
        return (a * wa + b * wb) / (wa + wb)
    if valid_a:
        return a
    if valid_b:
        return b
    return a if phase < 0.5 else b

assert abs(fuse(0.2, 0.6, 1.0, 1.0) - 0.4) < 1e-7
assert abs(fuse(0.2, 0.8, 1.0, 0.0, True, False) - 0.2) < 1e-7
assert abs(fuse(0.2, 0.8, 0.0, 1.0, False, True) - 0.8) < 1e-7
assert abs(fuse(0.2, 0.8, 0.0, 0.0, False, False, 0.75) - 0.8) < 1e-7

print("Engine bidirectional reconstruction shader source and fusion checks passed.")
