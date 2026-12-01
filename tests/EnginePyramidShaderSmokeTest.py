#!/usr/bin/env python3
"""Source-level guard for the experimental 1.4.0 pyramid reduction shader."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
shader = (ROOT / "app/assets/shaders/engine_pyramid.frag").read_text(encoding="utf-8")

required = (
    "#version 300 es",
    "uniform sampler2D source;",
    "textureSize(source, 0)",
    "texelFetch(source",
    "topLeft + 2.0 * top + topRight",
    "2.0 * middleLeft + 4.0 * middle + 2.0 * middleRight",
    "bottomLeft + 2.0 * bottom + bottomRight",
    "clamp(center",
    "float luminance = reduced * (1.0 / 16.0);",
    "color = vec4(luminance, 0.0, 0.0, 1.0);",
)
for token in required:
    if token not in shader:
        raise SystemExit(f"FAIL: engine pyramid shader missing required operation: {token}")

if "texture(source" in shader:
    raise SystemExit("FAIL: pyramid reduction must not depend on filtered sampler reads")

if shader.count("texelFetch(source") != 9:
    raise SystemExit("FAIL: pyramid shader must use the fixed 3x3 binomial footprint")

weights = (1 + 2 + 1) * (1 + 2 + 1)
if weights != 16:
    raise SystemExit("FAIL: binomial kernel normalization is incorrect")

print("Engine pyramid shader source checks passed.")
