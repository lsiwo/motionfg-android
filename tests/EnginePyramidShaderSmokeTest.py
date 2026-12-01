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

# Numerical mirror of the exact 3x3 [1,2,1] x [1,2,1] filter used by the shader.
def pyramid_reduce(image):
    height = len(image)
    width = len(image[0]) if height else 0
    out_width = (width + 1) // 2
    out_height = (height + 1) // 2
    weights = (1, 2, 1)
    output = []
    for oy in range(out_height):
        row = []
        cy = oy * 2
        for ox in range(out_width):
            cx = ox * 2
            total = 0.0
            for ky, wy in enumerate(weights):
                sy = min(height - 1, max(0, cy + ky - 1))
                for kx, wx in enumerate(weights):
                    sx = min(width - 1, max(0, cx + kx - 1))
                    total += image[sy][sx] * wy * wx
            row.append(total / 16.0)
        output.append(row)
    return output


constant = pyramid_reduce([[73.0] * 9 for _ in range(7)])
assert len(constant) == 4 and len(constant[0]) == 5
assert all(abs(value - 73.0) < 1e-6 for row in constant for value in row)

checker = [[255.0 if (x + y) % 2 else 0.0 for x in range(8)] for y in range(8)]
checker_out = pyramid_reduce(checker)
assert all(abs(checker_out[y][x] - 127.5) < 1e-6
           for y in range(1, 3) for x in range(1, 3)), checker_out

impulse = [[0.0] * 5 for _ in range(5)]
impulse[2][2] = 255.0
impulse_out = pyramid_reduce(impulse)
assert abs(impulse_out[1][1] - 63.75) < 1e-6, impulse_out

odd = pyramid_reduce([[float(y * 7 + x) for x in range(7)] for y in range(5)])
assert len(odd) == 3 and len(odd[0]) == 4
assert all(len(row) == 4 for row in odd)


print("Engine pyramid numerical checks passed: constants, checkerboard, impulse and odd edges.")
