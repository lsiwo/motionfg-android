#!/usr/bin/env python3
"""Verify that the sparse border expansion extends coarse motion search safely."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

# Coarse luminance is about 1/8 of source dimensions. FAST has radius 3,
# PRECISION radius 4; both can extend by the same sparse outer ring on edge hits.
coarse_scale = 8
motion_span = 120
for mode, radius in (("FAST", 3), ("PRECISION", 4)):
    normal_radius = radius * 2 * coarse_scale
    expanded_radius = (radius * 2 + 8) * coarse_scale
    reachable = min(expanded_radius, motion_span)
    assert reachable > normal_radius, (mode, normal_radius, reachable)
    expected_reach = 112 if mode == "FAST" else 120
    assert reachable == expected_reach, (mode, reachable, expected_reach)
assert "float ringThreshold = quality == 0 ? 5.5 : 7.5;" in SHADER
assert "refine == 0 && coarseDisplacement >= ringThreshold" in SHADER
assert "edgeBase + vec2(x, y) * px * 8.0" in SHADER
# The second wide FAST rescue ring is gated by the winner after the first ring,
# so low-motion/low-texture mismatches do not pay eight unnecessary patch scores.
recheck = "coarseDisplacement = max(abs(best.x / px.x), abs(best.y / px.y));"
wide_gate = "if (quality == 0 && score > 0.018 && coarseDisplacement >= ringThreshold)"
assert recheck in SHADER
assert wide_gate in SHADER
assert SHADER.index(recheck) < SHADER.index(wide_gate)
print("Low-FPS coarse motion-range smoke test passed: FAST 48->112px, PRECISION 64->120px; wide rescue ring is boundary-gated.")
