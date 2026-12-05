#!/usr/bin/env python3
"""Static/numerical guardrails for Motion FG's conservative interpolation path."""
from pathlib import Path

root = Path(__file__).resolve().parents[1]
interp = (root / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")
reliability = (root / "app/assets/shaders/reliability.frag").read_text(encoding="utf-8")
present = (root / "app/assets/shaders/present.frag").read_text(encoding="utf-8")
engine = (root / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")

required = [
    ("float support = wa + wb;", interp),
    ("if (support < 0.22)", interp),
    ("float mismatchLimit = mix(0.22, 0.13, edgeRisk);", interp),
    ("float weakLimit = mix(0.105, 0.065, edgeRisk);", interp),
    ("spread > 1.75 ? bestFlow : filtered", interp),
    ("smoothstep(0.22, 0.62, support)", interp),
    ("smoothstep(0.024, 0.125, error)", reliability),
    ("texture(image, uv).rgb", present),
    ("displayColor(source, hdr, hdrWindow)", present),
    ("gpu.output(previous, current, phase, outputWidth, outputHeight, staged, false,", engine),
    ("FrameDeadlinePolicy.nextPresentationDeadline(", engine),
    ("now, effectiveTargetFps()", engine),
    ("presentationDeadlineNs, maxSourceAgeNs", engine),
    ("sourceOnlyFallback", engine),
]
for needle, source in required:
    if needle not in source:
        raise SystemExit(f"Missing anti-artifact guard: {needle}")

if "presentStartedNs + frameBudgetNs" in engine:
    raise SystemExit("Generation deadline must not restart at GPU submission time")

# At phase 0.5, verify the intended conservative branch: low confidence or a
# large mismatch selects a single source rather than blending two silhouettes.
def use_single_source(conf_a, conf_b, mismatch, edge_risk):
    mismatch_limit = 0.22 + (0.13 - 0.22) * edge_risk
    weak_limit = 0.105 + (0.065 - 0.105) * edge_risk
    return mismatch > mismatch_limit or (mismatch > weak_limit and min(conf_a, conf_b) < 0.54)

cases = [
    (0.2, 0.9, 0.15, 0.9, True),   # occlusion / weak forward-backward match at edge
    (0.9, 0.9, 0.18, 1.0, True),   # edge mismatch rejected earlier
    (0.9, 0.9, 0.24, 0.0, True),   # large color disagreement in flat region
    (0.85, 0.82, 0.08, 0.0, False),
    (0.5, 0.5, 0.10, 0.0, False),
]
for a, b, delta, edge, expected in cases:
    actual = use_single_source(a, b, delta, edge)
    if actual != expected:
        raise SystemExit(f"Bad conservative interpolation decision for {(a, b, delta, edge)}")

# A two-layer motion boundary must not be represented by the arithmetic mean
# when the edge-aware selector finds one clearly better correspondence.
def edge_aware_flow(candidates):
    # candidate = (dx, photometric_error, confidence, spatial_weight)
    ranked = [(err + (1.0 - conf) * 0.12 + (1.0 - spatial) * 0.012, dx)
              for dx, err, conf, spatial in candidates]
    best_cost, best_dx = min(ranked)
    weights = [spatial * math.exp(-err * 20.0) * (0.04 + 0.96 * conf)
               for _, err, conf, spatial in candidates]
    total = sum(weights)
    average = sum(c[0] * w for c, w in zip(candidates, weights)) / total
    return best_dx if abs(average - best_dx) > 1.75 else average

import math
flow = edge_aware_flow([(-12.0, 0.01, 0.95, 0.5), (18.0, 0.22, 0.20, 0.5)])
if abs(flow + 12.0) > 0.25:
    raise SystemExit(f"Motion-boundary selector blended foreground/background flow: {flow}")

print("Artifact guard smoke test passed: occlusion boundaries reject weak blends and mixed motion layers.")
