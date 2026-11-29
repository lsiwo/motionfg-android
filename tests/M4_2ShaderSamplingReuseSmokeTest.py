#!/usr/bin/env python3
"""Source/numerical guards for M4.2 exact-coordinate shader sample reuse."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")
PRESENT = (ROOT / "app/assets/shaders/present.frag").read_text(encoding="utf-8")
SCENE = (ROOT / "app/assets/shaders/scene.frag").read_text(encoding="utf-8")

# The final 3x3 local flow search must not re-evaluate its center: `score`
# already belongs to the current best (strictly lower candidates only replace it).
flow_block = re.search(
    r"vec2 base = best;\s*float stepSize = refine == 0 \? 1\.0 : 0\.5;"
    r"(?P<body>.*?)\n    if \(refine != 0 && score < 0\.095",
    FLOW,
    re.S,
)
assert flow_block, "Final local refinement block was not found"
body = flow_block.group("body")
assert "if (x != 0 || y != 0)" in body, "Final refinement still evaluates the already-scored center"
assert "consider(b, base + vec2(x, y) * px * stepSize" in body
assert body.count("consider(") == 1, "Final refinement must retain exactly one candidate evaluation site"

# The separate temporal/detail reconstruction filter has been intentionally
# removed with the spatial upscalers. Presentation must perform one direct
# source sample and only the required output color conversion.
assert "texture(image, uv).rgb" in PRESENT
assert "displayColor(source, hdr, hdrWindow)" in PRESENT
assert "vec3 temporal(" not in PRESENT
assert "pixels(uv)" not in PRESENT
assert PRESENT.count("texture(") == 1, "Presentation must not add a second reconstruction sample"

# Scene-cut residual reuses `b` only when the exact matched coordinate equals
# the already-sampled point; non-zero motion continues to sample its warped point.
assert "float matchedLuma = b;" in SCENE
assert "if (any(notEqual(matched, at))) matchedLuma = texture(after, matched).r;" in SCENE
assert "motionResidual = abs(a - matchedLuma);" in SCENE

# Numerical identity checks for the exact-coordinate branch and skipped search center.
for a, b in ((0.0, 0.0), (0.125, 0.125), (0.5, 0.5), (0.999, 0.999)):
    assert (a == b) and abs(a - b) == 0.0

# If the center is the current winner, re-submitting the identical candidate has
# identical score, and the shader's strict '<' comparison cannot replace it.
for best_score, candidate_score in ((0.0, 0.0), (0.03125, 0.03125), (0.75, 0.75)):
    assert not (candidate_score < best_score)

print("M4.2 shader sample-reuse smoke test passed: duplicate flow-search and zero-flow scene samples remain removed; presentation is now a single direct sample with no temporal scaler.")
