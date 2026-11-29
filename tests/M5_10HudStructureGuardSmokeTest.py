#!/usr/bin/env python3
"""Regression checks for temporal and structural screen-space HUD protection."""
from pathlib import Path
import math

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")

required = (
    "bool screenSpaceHudGuard(vec2 at, float sourceMotionPx, float warpedMismatch,",
    "warpedMismatch < 0.055 || confidence < 0.30",
    "if (centerDelta <= 0.012)",
    "sourceMotionPx < 0.50",
    "vec2 downLeftAt = clamp(at - dx - dy",
    "vec2 upRightAt = clamp(at + dx + dy",
    "stable += 1.0 - step(0.028, difference(downLeftA, downLeftB))",
    "stable += 1.0 - step(0.028, difference(upRightA, upRightB))",
    "float magnitudeAgreement = max(lengthA, lengthB) > 0.0001",
    "edgeAgreement >= 0.88 && magnitudeAgreement >= 0.35",
    "if (stable >= 6.0 || persistentTranslucentEdge)",
    "preserved = phase < 0.5 ? centerA : centerB",
)
for token in required:
    if token not in SHADER:
        raise SystemExit(f"Missing HUD structure rule: {token}")

forecast = SHADER[SHADER.index("vec3 forecast()"):SHADER.index("void main()")]
main = SHADER[SHADER.index("void main()") :]
assert "screenSpaceHudGuard(uv, sourceMotionPx, delta, trust, preservedHud)" in forecast
assert "screenSpaceHudGuard(uv, sourceMotionPx, mismatch, weakest, preservedHud)" in main
assert forecast.index("float delta = difference(latest, moved)") < forecast.index("screenSpaceHudGuard")
assert main.index("float mismatch = difference(a, b)") < main.index("screenSpaceHudGuard")

# CPU mirror of the shader decision. Each row is:
# motion px, warped mismatch, confidence, same-UV delta, stable 8-neighbour count,
# edge A, edge B, Sobel gradient coherence, gradient-magnitude ratio.
def classify(motion, mismatch, confidence, center_delta, stable_neighbors,
             edge_a=0.0, edge_b=0.0, coherence=-1.0, magnitude_ratio=0.0):
    if mismatch < 0.055 or confidence < 0.30:
        return "flow"
    if center_delta <= 0.012:
        return "blend_same_uv" if motion >= 0.50 else "flow"
    translucent_edge = (
        motion >= 0.50
        and min(edge_a, edge_b) >= 0.035
        and coherence >= 0.88
        and magnitude_ratio >= 0.35
    )
    if stable_neighbors >= 6 or translucent_edge:
        return "nearest_same_uv"
    return "flow"

cases = [
    ((5.0, 0.18, 0.86, 0.003, 2), "blend_same_uv", "opaque fixed HUD over moving scene"),
    ((0.1, 0.30, 0.90, 0.003, 8), "flow", "unchanged pixel with no motion needs no guard"),
    ((0.1, 0.30, 0.90, 0.34, 7), "nearest_same_uv", "animated HUD digits in a stationary scene"),
    ((4.0, 0.18, 0.82, 0.22, 2, 0.11, 0.10, 0.95, 0.78),
     "nearest_same_uv", "semi-transparent HUD edge over moving background"),
    ((4.0, 0.18, 0.82, 0.22, 2, 0.11, 0.10, 0.94, 0.18),
     "flow", "moving scene edge with unstable magnitude"),
    ((4.0, 0.18, 0.82, 0.22, 3, 0.11, 0.10, 0.77, 0.80),
     "flow", "moving object without stable local support"),
    ((4.0, 0.18, 0.20, 0.22, 8), "flow", "unreliable motion confidence"),
    ((4.0, 0.03, 0.90, 0.22, 8), "flow", "no meaningful warp conflict"),
]
for values, expected, label in cases:
    actual = classify(*values)
    if actual != expected:
        raise SystemExit(f"{label}: {actual} != {expected}")

# Check the project does not bring the old scaler/sharpening stack into runtime.
for forbidden in ("fsr_easu", "fsr_rcas", "gsr2_upscale", "Gsr2Temporal"):
    for path in (ROOT / "app").rglob("*"):
        if path.is_file() and forbidden.lower() in path.name.lower():
            raise SystemExit(f"Obsolete upscaler artifact remains: {path.relative_to(ROOT)}")

print("M5.10 HUD structure guard passed: 8-neighbour temporal support, Sobel edge coherence, animated HUD without scene motion, and conservative moving-edge fallbacks.")
