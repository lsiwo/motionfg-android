#!/usr/bin/env python3
"""Numerical/source regression for quality-mode 3x3 edge-aware flow reconstruction."""
from math import exp, hypot
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")
VERIFY = (ROOT / "verify.sh").read_text(encoding="utf-8")

for token in (
    "void considerFlowCandidate(vec2 at, vec4 candidate, float spatial",
    "vec4 flowAt(vec2 at, bool edgeAware, bool expandedSupport)",
    "if (edge < 0.035 && quality == 1 && expandedSupport)",
    "if (edge < 0.035 && quality == 1 && expandedSupport)",
    "at + vec2(-diagonal.x, diagonal.y)",
    "vec4 flowAt(vec2 at, bool edgeAware)",
    "int extraX = fraction.x < 0.5 ? -1 : 2;",
    "int extraY = fraction.y < 0.5 ? -1 : 2;",
    "for (int y = 0; y < 3; ++y)",
    "for (int x = 0; x < 3; ++x)",
    "spatial = exp(-1.10 * dot(offset, offset));",
    "float mismatch = difference(texture(before, pA).rgb, texture(after, pB).rgb);",
    "float trust = min(confidenceA, confidenceB);",
    "return spread > 1.75 ? bestFlow : filtered;",
):
    assert token in SHADER, f"Missing quality spatial-flow feature: {token}"
assert "// FAST keeps the low-cost bilinear 2x2 candidate support." in SHADER
assert 'python3 "$project/tests/SpatialFlowReconstructionSmokeTest.py"' in VERIFY


def evaluate(candidates, gx, gy, expanded):
    """Mirror shader scoring; tuples are (x,y,vx,vy,mismatch,trust)."""
    total = 0.0
    sum_x = sum_y = 0.0
    ranked = []
    for x, y, vx, vy, mismatch, trust in candidates:
        if expanded:
            spatial = exp(-1.10 * ((x - gx) ** 2 + (y - gy) ** 2))
        else:
            fx, fy = gx - int(gx), gy - int(gy)
            spatial = (1.0 - fx if x == int(gx) else fx) * (1.0 - fy if y == int(gy) else fy)
        cost = mismatch + (1.0 - trust) * 0.12 + (1.0 - spatial) * 0.012
        weight = spatial * exp(-mismatch * 20.0) * (0.04 + 0.96 * trust)
        total += weight
        sum_x += vx * weight
        sum_y += vy * weight
        ranked.append((cost, vx, vy))
    assert total > 1e-4
    best = min(ranked)
    avg_x, avg_y = sum_x / total, sum_y / total
    spread = hypot(avg_x - best[1], avg_y - best[2])
    return (best[1], best[2]) if spread > 1.75 else (avg_x, avg_y)


# Thin foreground support sits just outside the central bilinear cell. The 2x2
# path sees only the background; the quality 3x3 ring can recover the foreground.
central_background = [
    (0, 0, 8.0, 0.0, 0.075, 0.30),
    (1, 0, 8.0, 0.0, 0.075, 0.30),
    (0, 1, 8.0, 0.0, 0.075, 0.30),
    (1, 1, 8.0, 0.0, 0.075, 0.30),
]
foreground_ring = (2, 2, -8.0, 0.0, 0.005, 0.98)
fast = evaluate(central_background, 0.85, 0.85, expanded=False)
quality = evaluate(central_background + [foreground_ring], 0.85, 0.85, expanded=True)
assert fast[0] > 7.0, f"FAST should keep its central-cell background sample: {fast}"
assert quality[0] < -7.0, f"QUALITY 3x3 ring failed to recover the foreground layer: {quality}"

# QUALITY gets a diagonal-only edge probe when the cardinal ring is inconclusive.
# FAST and endpoint refinement intentionally keep the cheaper detector.
def needs_expanded_edge_search(cardinal_strength, diagonal_strength, quality_entry):
    edge = cardinal_strength
    if edge < 0.035 and quality_entry:
        edge = max(edge, diagonal_strength)
    return edge >= 0.035

assert not needs_expanded_edge_search(0.02, 0.09, False)
assert needs_expanded_edge_search(0.02, 0.09, True)
assert needs_expanded_edge_search(0.08, 0.01, False)

# A coherent flow field must remain a weighted interpolation rather than snap
# to one arbitrary grid vector.
coherent = [
    (x, y, -4.0 + 0.35 * x, 1.0 + 0.12 * y, 0.020 + 0.002 * (x + y), 0.92)
    for y in (0, 1, 2) for x in (0, 1, 2)
]
smoothed = evaluate(coherent, 0.40, 0.60, expanded=True)
assert -4.0 < smoothed[0] < -3.3, f"Coherent field lost spatial continuity: {smoothed}"
assert 1.0 < smoothed[1] < 1.24, f"Coherent vertical flow lost continuity: {smoothed}"

# A low-confidence endpoint must not contaminate a well-supported warped sample.
# The resolve should smoothly preserve temporal weighting in coherent regions,
# then prefer the reliable direction around disocclusions.
def smoothstep(edge0, edge1, value):
    t = max(0.0, min(1.0, (value - edge0) / (edge1 - edge0)))
    return t * t * (3.0 - 2.0 * t)


def occlusion_resolved_weight(phase, confidence_a, confidence_b):
    wa = (1.0 - phase) * confidence_a
    wb = phase * confidence_b
    support = wa + wb
    weight_b = wb / support
    gap = abs(confidence_a - confidence_b)
    weakest = min(confidence_a, confidence_b)
    resolve = smoothstep(0.16, 0.48, gap) * (1.0 - smoothstep(0.16, 0.44, weakest))
    temporal_side = 1.0 if wb >= wa else 0.0
    reliable_side = 1.0 if confidence_b >= confidence_a else 0.0
    preferred = temporal_side * (1.0 - resolve) + reliable_side * resolve
    temporal_bias = 0.0
    bias = max(temporal_bias, resolve)
    return weight_b * (1.0 - bias) + preferred * bias


balanced = occlusion_resolved_weight(0.25, 0.90, 0.88)
assert 0.20 < balanced < 0.30, f"Balanced motion must retain temporal phase weighting: {balanced}"
one_sided_a = occlusion_resolved_weight(0.75, 0.92, 0.08)
one_sided_b = occlusion_resolved_weight(0.25, 0.07, 0.93)
assert one_sided_a < 0.08, f"Disocclusion must reject unreliable B sample: {one_sided_a}"
assert one_sided_b > 0.92, f"Disocclusion must prefer reliable B sample: {one_sided_b}"
assert "float occlusionResolve = smoothstep(0.16, 0.48, confidenceGap)" in SHADER
assert "float reliableSide = step(confA, confB);" in SHADER
assert "weightB = mix(weightB, preferredSide, bias);" in SHADER

print("Spatial flow reconstruction smoke test passed: edge-aware flow, coherent motion and one-sided disocclusion resolve.")

# Pressure handling may disable an optional pass; it never forces SR on.
_engine = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
_video = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
assert _engine.index("gpu.setSpatialSrPressure(gpuBudget.tier(), thermalBudget.tier());") < _engine.index("int selected = gpu != null ? gpu.setAdaptiveTier(combined)")
assert "if(srPressure==EngineSrGpuMemoryPlan.PressureMode.SOURCE_ONLY)releaseSpatialSr();" in _video
assert "else if(srPressure==EngineSrGpuMemoryPlan.PressureMode.SPATIAL_ONLY)releaseTemporalSr();" in _video
assert "if(srPressure!=EngineSrGpuMemoryPlan.PressureMode.TEMPORAL_ALLOWED" in _video
