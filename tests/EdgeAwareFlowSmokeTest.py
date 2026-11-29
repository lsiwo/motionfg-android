#!/usr/bin/env python3
"""Numerical regression for edge-aware motion vector upsampling."""
from pathlib import Path
import math

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/GenerationModePolicy.java").read_text(encoding="utf-8")

for token in (
    "vec4 decodeFlow(vec4 encoded)",
    "vec4 flowAt(vec2 at, bool edgeAware)",
    "float mismatch = difference(texture(before, pA).rgb, texture(after, pB).rgb)",
    "float trust = min(confidenceA, confidenceB)",
    "spread > 1.75 ? bestFlow : filtered",
):
    if token not in SHADER:
        raise SystemExit(f"Missing edge-aware flow guard: {token}")

# Mirror the four-neighbour candidate score used by the shader. A high-confidence
# foreground vector must win over a spatially adjacent background vector even
# when the latter is geometrically closer to the query point.
def choose(candidates):
    ranked = []
    weighted = []
    for dx, dy, error, confidence, spatial in candidates:
        cost = error + (1.0 - confidence) * 0.12 + (1.0 - spatial) * 0.012
        weight = spatial * math.exp(-error * 20.0) * (0.04 + 0.96 * confidence)
        ranked.append((cost, dx, dy))
        weighted.append((dx, dy, weight))
    total = sum(v[2] for v in weighted)
    avg = (sum(v[0] * v[2] for v in weighted) / total,
           sum(v[1] * v[2] for v in weighted) / total)
    best = min(ranked)
    spread = max(math.hypot(avg[0] - best[1], avg[1] - best[2]), 0.0)
    return (best[1], best[2]) if spread > 1.75 else avg

foreground = (-10.0, 0.0, 0.015, 0.96, 0.48)
background = (16.0, 0.0, 0.21, 0.18, 0.52)
selected = choose([foreground, background])
if abs(selected[0] - foreground[0]) > 0.25:
    raise SystemExit(f"Foreground/background vector blending regression: {selected}")

# A coherent field should remain smoothly averaged rather than snapping to a cell.
coherent = choose([(-4.0, 1.0, 0.025, 0.9, 0.5), (-3.2, 1.1, 0.028, 0.88, 0.5)])
if not (-4.0 < coherent[0] < -3.2):
    raise SystemExit(f"Coherent motion lost smooth interpolation: {coherent}")

# The default FAST grid must be denser than RC8's 27-pixel grid.
if "case 0: return 16" not in POLICY:
    raise SystemExit("FAST grid was not densified")
print("Edge-aware flow smoke test passed: mixed layers separate; coherent flow stays smooth.")
