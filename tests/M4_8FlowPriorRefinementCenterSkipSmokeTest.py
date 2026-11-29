#!/usr/bin/env python3
"""Prove prior-refinement's already-scored center cannot win again."""
from pathlib import Path
import math
import random

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

start = FLOW.index("        vec2 base = best;\n        int radius = quality == 0 ? 1 : 2;")
end = FLOW.index("if (score <= 0.0) return clamp(best / span, -1.0, 1.0);", start)
block = FLOW[start:end]
assert "vec2 base = best;" in block
assert "int radius = quality == 0 ? 1 : 2;" in block
assert "if (x != 0 || y != 0)" in block
assert "consider(b, base + vec2(x, y) * px, px, dx, dy," in block
assert block.index("if (x != 0 || y != 0)") < block.index("consider(")
assert block.count("consider(") == 1
assert "score" in block and "strict `<` rule" in block


def score(candidate, target, px, seed):
    dx = candidate[0] - target[0]
    dy = candidate[1] - target[1]
    # Deterministic asymmetric patch-error surrogate plus the production-like
    # non-negative displacement penalty. Keep exact ties common enough to test
    # that traversal order and strict winner semantics are preserved.
    detail = abs(dx) * 0.013 + abs(dy) * 0.009 + abs(dx + dy) * 0.0017
    texture = ((round(candidate[0] * 8) * 31 + round(candidate[1] * 8) * 17 + seed) % 23) * 1e-6
    penalty = 0.00045 * math.hypot(candidate[0] / px[0], candidate[1] / px[1])
    return detail + texture + penalty


def search(base, target, px, radius, seed, skip_center):
    best = base
    best_score = score(base, target, px, seed)
    evaluated = []
    for y in range(-radius, radius + 1):
        for x in range(-radius, radius + 1):
            if skip_center and x == 0 and y == 0:
                continue
            candidate = (base[0] + x * px[0], base[1] + y * px[1])
            evaluated.append(candidate)
            candidate_score = score(candidate, target, px, seed)
            if candidate_score < best_score:
                best = candidate
                best_score = candidate_score
    return best, best_score, evaluated


rng = random.Random(0x4D3448)
checked = 0
skipped = 0
for i in range(6000):
    radius = rng.choice((1, 2))
    px = (rng.choice((1 / 64, 1 / 128, 1 / 256)),
          rng.choice((1 / 64, 1 / 128, 1 / 256)))
    base = (rng.uniform(-0.8, 0.8), rng.uniform(-0.8, 0.8))
    if i % 7 == 0:
        base = (0.0, 0.0)  # baseline winner is also a valid prior-stage base
    target = (rng.uniform(-1.0, 1.0), rng.uniform(-1.0, 1.0))
    full = search(base, target, px, radius, i % 23, False)
    optimized = search(base, target, px, radius, i % 23, True)
    assert full[:2] == optimized[:2], (
        f"winner changed: base={base}, target={target}, radius={radius}, "
        f"full={full[:2]}, optimized={optimized[:2]}"
    )
    assert len(full[2]) == (2 * radius + 1) ** 2
    assert len(optimized[2]) == len(full[2]) - 1
    assert full[2][(radius * (2 * radius + 1)) + radius] == base
    assert optimized[2] == full[2][:radius * (2 * radius + 1) + radius] + full[2][radius * (2 * radius + 1) + radius + 1:]
    checked += 1
    skipped += len(full[2]) - len(optimized[2])

assert checked == 6000
assert skipped == checked
print(
    "M4.8 prior-refinement center-skip smoke test passed: source guards and "
    f"{checked} deterministic searches; {skipped} already-scored center "
    "evaluations omitted with identical strict-score winners and neighbor order."
)
