#!/usr/bin/env python3
"""Source and numerical guards for exact-minimum exits in optical-flow search."""
from pathlib import Path
import random

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")
GUARD = "if (score <= 0.0) return clamp(best / span, -1.0, 1.0);"

# The early exit is valid only because every component of the matching error
# and the displacement penalty is non-negative.
assert "0.20 * abs(original.center - comparison.center)" in FLOW
assert "dot(abs(original.edges - comparison.edges), vec4(0.11))" in FLOW
assert "dot(abs(original.corners - comparison.corners), vec4(0.09))" in FLOW
assert "return mix(raw, structural, structureWeight);" in FLOW
assert "return (any(lessThan(p, vec2(0.0))) || any(greaterThan(p, vec2(1.0)))) ? 0.25 : 0.0;" in FLOW
assert "float penalty = 0.00045 * length(test / px);" in FLOW
assert "float dataError = errorAtBounded(image, uv + test, dx, dy, original,\n                                     centeredOriginal, meanA, contrastA, score, penalty);" in FLOW
assert "float e = dataError + penalty;" in FLOW
assert "if (e < score)" in FLOW, "Winner rule changed; exact-zero proof assumes strict improvement"
assert FLOW.count(GUARD) == 6, "Each complete search tier must have one exact-minimum exit"


def require_guard(after: str, before: str, label: str, *, start_at: int = 0) -> None:
    start = FLOW.index(after, start_at)
    end = FLOW.index(before, start)
    body = FLOW[start:end]
    assert "consider(" in body, f"{label}: expected candidate evaluation"
    assert GUARD in body, f"{label}: missing exact-minimum early exit after candidate tier"


# The guards are placed after each full search tier, rather than adding a branch
# to every candidate evaluation in the hottest nested loops.
require_guard(
    "consider(b, vec2(x, y) * px * 2.0",
    "// The coarse pyramid",
    "coarse grid",
)
require_guard(
    "consider(b, edgeBase + vec2(x, y) * px * 8.0",
    "// Re-evaluate the winner after the sparse outer ring.",
    "extended coarse ring",
)
fast_ring_start = FLOW.index("if (quality == 0 && score > 0.018 && coarseDisplacement >= ringThreshold)")
require_guard(
    "consider(b, vec2(x, y) * px * 8.0",
    "\n        }\n    } else {",
    "fast coarse fallback ring",
    start_at=fast_ring_start,
)
prior_start = FLOW.index("ivec2 size = textureSize(prior, 0);")
require_guard(
    "consider(b, priorMotion, px, dx, dy, original, centeredOriginal,",
    "vec2 base = best;",
    "prior neighborhood",
    start_at=prior_start,
)
prior_refine_start = FLOW.index("int radius = quality == 0 ? 1 : 2;", prior_start)
require_guard(
    "consider(b, base + vec2(x, y) * px,",
    "\n    }\n    vec2 base = best;",
    "prior-guided local refinement",
    start_at=prior_refine_start,
)
final_start = FLOW.index("float stepSize = refine == 0 ? 1.0 : 0.5;")
require_guard(
    "consider(b, base + vec2(x, y) * px * stepSize",
    "float detail =",
    "final local refinement",
    start_at=final_start,
)

# Numerical equivalence: scores are non-negative and a zero score is a global
# minimum. A strict '<' update cannot replace the first zero with later samples.
rng = random.Random(0x4D43)
for _ in range(1000):
    baseline = 0.0031 + rng.random() * 0.9  # above the existing baseline cutoff
    candidates = [rng.random() for _ in range(rng.randint(1, 90))]
    if rng.random() < 0.65:
        candidates.insert(rng.randrange(len(candidates) + 1), 0.0)

    def scan(values, early_exit):
        best = baseline
        winner = -1
        evaluated = 0
        for index, value in enumerate(values):
            assert value >= 0.0
            evaluated += 1
            if value < best:
                best = value
                winner = index
            if early_exit and best <= 0.0:
                break
        return best, winner, evaluated

    exhaustive = scan(candidates, False)
    optimized = scan(candidates, True)
    assert optimized[:2] == exhaustive[:2], "Early exit changed the strict-'< winner"
    assert optimized[2] <= exhaustive[2]

print("M4.3 flow exact-match early-exit smoke test passed: non-negative error proof, six tier guards, and 1000 exhaustive-equivalence cases.")
