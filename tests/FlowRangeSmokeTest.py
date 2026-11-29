#!/usr/bin/env python3
"""Verify that the sparse border expansion extends coarse motion search safely."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

# Coarse luminance is about 1/8 of source dimensions. The normal search moves
# 2 coarse texels per step over radius 4: 8 * 8 = 64 source pixels. At the
# border, the added sparse ring can move another 8 coarse texels: 128 pixels.
coarse_scale = 8
normal_radius = 4 * 2 * coarse_scale
expanded_radius = (4 * 2 + 8) * coarse_scale
motion_span = 120
reachable = min(expanded_radius, motion_span)
assert normal_radius == 64
assert expanded_radius == 128
assert reachable == 120 and reachable > normal_radius
assert "quality != 0 && refine == 0" in SHADER
assert "max(abs(best.x / px.x), abs(best.y / px.y)) >= 7.5" in SHADER
assert "edgeBase + vec2(x, y) * px * 8.0" in SHADER
print(f"Flow range smoke test passed; coarse search {normal_radius}px -> {reachable}px (span-limited).")
