#!/usr/bin/env python3
"""CPU sanity checks for gamma-correct frame blending and production shader wiring."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")
ENGINE_SHADER = (ROOT / "app/assets/shaders/engine_reconstruct.frag").read_text(encoding="utf-8")


def srgb_to_linear(value: float) -> float:
    return value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4


def linear_to_srgb(value: float) -> float:
    value = max(0.0, min(1.0, value))
    return 12.92 * value if value <= 0.0031308 else 1.055 * value ** (1.0 / 2.4) - 0.055


# The midpoint between black and white must be 0.5 in linear light,
# which is about 0.735 in display-referred sRGB (not 0.5).
midpoint = linear_to_srgb((srgb_to_linear(0.0) + srgb_to_linear(1.0)) * 0.5)
assert abs(midpoint - 0.735356983) < 1e-6, f"Unexpected sRGB midpoint: {midpoint:.9f}"
assert "fromLinearSrgb(mix(toLinearSrgb(a), toLinearSrgb(b), t))" in SHADER, \
    "Production SDR interpolation is not wired to linear-light blending"
assert "pqEncode(mix(pqLinear(a), pqLinear(b), t))" in SHADER, \
    "HDR interpolation must remain linearized in PQ space"
assert "fromLinearSrgb(mix(workingColor(a), workingColor(b), weightB))" in ENGINE_SHADER, \
    "Experimental SDR reconstruction must blend in linear light"
assert "pqEncode(mix(workingColor(a), workingColor(b), weightB))" in ENGINE_SHADER, \
    "Experimental HDR reconstruction must blend in linear-light PQ space"
print(f"Interpolation color smoke test passed; SDR black/white midpoint = {midpoint:.6f} sRGB.")
