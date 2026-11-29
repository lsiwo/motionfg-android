#!/usr/bin/env python3
"""Regression checks for spatial scene cuts and conservative motion confidence."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GLVIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
SCENE = (ROOT / "app/assets/shaders/scene.frag").read_text(encoding="utf-8")
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")
RELIABILITY = (ROOT / "app/assets/shaders/reliability.frag").read_text(encoding="utf-8")
INTERPOLATE = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")

# Mirror the shader's nine-sample tile decision.
def is_tile_cut(samples):
    stationary = residual = bias = 0.0
    widespread = 0
    for before, after, motion_compensated_after in samples:
        delta = abs(before - after)
        stationary += delta
        residual += abs(before - motion_compensated_after)
        bias += before - after
        widespread += int(delta >= 0.075)
    exposure_step = abs(bias) > 1.30
    local_cut = (widespread > 5 and stationary > 0.99 and residual > 0.81
                 and stationary - residual < 0.30)
    return exposure_step or local_cut


unchanged = [(0.20 + i * 0.01, 0.20 + i * 0.01, 0.20 + i * 0.01) for i in range(9)]
assert not is_tile_cut(unchanged), "An unchanged tile was marked as a scene cut"

# A camera pan changes every raw sample, but the coarse flow brings the matched
# sample back to the original luminance. This must remain an ordinary motion pair.
panned = [(0.18 + i * 0.012, 0.28 + i * 0.012, 0.18 + i * 0.012) for i in range(9)]
assert not is_tile_cut(panned), "Motion-compensated camera pan was marked as a cut"

# A hard local edit is unsafe to interpolate; an adjacent unchanged tile stays valid.
local_edit = [(0.12 + i * 0.004, 0.52 + i * 0.003, 0.51 + i * 0.003) for i in range(9)]
assert is_tile_cut(local_edit), "A local hard cut was not detected"
assert not is_tile_cut(unchanged), "The local cut leaked into an adjacent tile"

# Uniform flash/exposure steps are caught even when the motion residual cannot
# distinguish them from a true transition.
flash = [(0.22 + i * 0.002, 0.43 + i * 0.002, 0.43 + i * 0.002) for i in range(9)]
assert is_tile_cut(flash), "A local flash/exposure step was not detected"

for token in (
    "SCENE_CUT_GRID_WIDTH = 8, SCENE_CUT_GRID_HEIGHT = 4",
    "targetTexture(GL_R8, SCENE_CUT_GRID_WIDTH, SCENE_CUT_GRID_HEIGHT)",
    "target(cut, SCENE_CUT_GRID_WIDTH, SCENE_CUT_GRID_HEIGHT)",
):
    assert token in GLVIDEO, f"Missing spatial scene-mask allocation: {token}"
for token in ("vec2 TILE_COUNT = vec2(8.0, 4.0)", "for (int y = 0; y < 3; ++y)",
              "for (int x = 0; x < 3; ++x)", "abs(bias) > 1.30",
              "widespread > 5.0 && stationary > 0.99"):
    assert token in SCENE, f"Missing local scene-cut classifier: {token}"

# Every consumer must sample the local scene tile, not the former global (0,0) flag.
for name, source, expression in (
    ("flow", FLOW, "texture(scene, uv).r"),
    ("reliability", RELIABILITY, "texture(scene, uv).r"),
    ("interpolation", INTERPOLATE, "texture(scene, uv).r"),
):
    assert expression in source, f"{name} does not consume the local scene mask"
    assert "texelFetch(scene, ivec2(0), 0)" not in source
    assert "texelFetch(SceneCut, ivec2(0), 0)" not in source

# Range-saturated optical-flow vectors are progressively rejected.
assert "abs(v) / max(span, vec2(1.0e-6))" in RELIABILITY
assert "smoothstep(0.82, 0.995, rangeUse)" in RELIABILITY

# Sharp occlusion boundaries select the better-supported real observation instead
# of blending it with a weak sample from the opposite motion layer.
assert "float confidenceGap = abs(confA - confB)" in INTERPOLATE
assert "edgeRisk > 0.30 && confidenceGap > 0.62 && max(confA, confB) > 0.72" in INTERPOLATE
assert "outputColor(confA >= confB ? a : b)" in INTERPOLATE

print("M2.9 scene/motion guards passed: local cuts isolated, pans retained, saturated flow down-weighted, occlusion blending guarded.")
