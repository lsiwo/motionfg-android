#!/usr/bin/env python3
"""CPU sanity check for the adaptive patch metric used by flow/reliability shaders."""
from math import sqrt

WEIGHTS = (0.20,) + (0.11,) * 4 + (0.09,) * 4


def smoothstep(edge0, edge1, value):
    x = max(0.0, min(1.0, (value - edge0) / (edge1 - edge0)))
    return x * x * (3.0 - 2.0 * x)


def metric(a, b, adaptive_weight=0.72):
    mean_a = sum(a) / len(a)
    mean_b = sum(b) / len(b)
    raw = sum(w * abs(x - y) for w, x, y in zip(WEIGHTS, a, b))
    structural = sum(w * abs((x - mean_a) - (y - mean_b))
                     for w, x, y in zip(WEIGHTS, a, b))
    detail_a = max(abs(x - a[0]) for x in a[1:])
    detail_b = max(abs(x - b[0]) for x in b[1:])
    blend = adaptive_weight * smoothstep(0.012, 0.075, max(detail_a, detail_b))
    return raw * (1.0 - blend) + structural * blend, raw, structural


pattern = (0.15, 0.22, 0.30, 0.21, 0.72, 0.26, 0.18, 0.33, 0.24)
brightened = tuple(min(1.0, x + 0.18) for x in pattern)
robust, raw, structure = metric(pattern, brightened)
assert raw > 0.15, f"Expected a large raw photometric delta, got {raw:.4f}"
assert structure < 1e-6, f"Mean-compensated structure should match, got {structure:.6f}"
assert robust < raw * 0.35, f"Adaptive metric did not suppress uniform brightness shift: {robust:.4f} vs {raw:.4f}"

rearranged = (0.15, 0.72, 0.30, 0.21, 0.22, 0.26, 0.18, 0.33, 0.24)
wrong, _, wrong_structure = metric(pattern, rearranged)
assert wrong_structure > 0.02, "Structural metric should penalize a rearranged patch"
assert wrong > robust, "A structurally wrong patch must score worse than an exposure-shifted match"

# The production grid change should provide the intended density increase at 720p.
old_count = (1280 + 15) // 16 * ((720 + 15) // 16)
new_count = (1280 + 5) // 6 * ((720 + 5) // 6)
ratio = new_count / old_count
assert ratio >= 7.0, f"Native base density should substantially exceed the historical 16px grid: {ratio:.3f}x"
print(f"Photometric metric smoke test passed; Native vector samples: {old_count} -> {new_count} ({ratio:.2f}x).")
