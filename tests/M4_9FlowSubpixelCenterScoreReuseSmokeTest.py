#!/usr/bin/env python3
"""Verify subpixel fitting reuses the exact unpenalized score of the winner."""
from pathlib import Path
import math
import random
import re
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

helper_start = FLOW.index("void consider(")
helper_end = FLOW.index("vec2 decodePrior(", helper_start)
helper = FLOW[helper_start:helper_end]
assert "inout float bestDataError" in helper
assert "float dataError = errorAtBounded(image, uv + test, dx, dy, original,\n                                     centeredOriginal, meanA, contrastA, score, penalty);" in helper
assert "float e = dataError + penalty;" in helper
assert "if (e < score)" in helper
assert "bestDataError = dataError;" in helper

motion_start = FLOW.index("vec2 matchMotion(")
motion_end = FLOW.index("\nvoid main()", motion_start)
motion = FLOW[motion_start:motion_end]
assert "float score = errorAtWithCenteredOriginal(b, uv, dx, dy, original,\n                                               centeredOriginal, originalMean, originalContrast);" in motion
assert "float bestDataError = score;" in motion
assert "float center = bestDataError;" in motion
assert "float center = errorAt(b, at" not in motion

calls = re.findall(r"consider\(b,.*?;", motion, flags=re.DOTALL)
assert len(calls) == 8, f"Expected all 8 candidate call sites, found {len(calls)}"
assert all("bestDataError" in call for call in calls), "A candidate tier does not update the cached exact score"

# The x/y parabola still needs four distinct flank evaluations; only the already
# evaluated center neighborhood is removed.
for token in (
    "errorAtWithCenteredOriginal(b, at - halfX, dx, dy, original,",
    "errorAtWithCenteredOriginal(b, at + halfX, dx, dy, original,",
    "errorAtWithCenteredOriginal(b, at - halfY, dx, dy, original,",
    "errorAtWithCenteredOriginal(b, at + halfY, dx, dy, original,",
):
    assert token in motion, f"Missing subpixel flank evaluation: {token}"
assert motion.count("errorAtWithCenteredOriginal(b, at") == 4, "Subpixel fitting must keep exactly four flank scores"


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def data_error(candidate, target, seed):
    # Deterministic smooth-ish surrogate, rounded at each major operation to
    # model GLSL highp float storage and preserve nontrivial exact ties.
    dx = f32(candidate[0] - target[0])
    dy = f32(candidate[1] - target[1])
    a = f32(f32(abs(dx) * f32(0.14)) + f32(abs(dy) * f32(0.11)))
    b = f32(abs(f32(dx + dy)) * f32(0.0017))
    noise = f32(((round(candidate[0] * 64) * 17 + round(candidate[1] * 64) * 29 + seed) % 31) * 1.0e-6)
    return f32(f32(a + b) + noise)


def penalty(candidate, px):
    nx = f32(candidate[0] / px[0])
    ny = f32(candidate[1] / px[1])
    return f32(f32(0.00045) * f32(math.hypot(nx, ny)))


def scan(candidates, target, px, seed):
    best = (0.0, 0.0)
    score = data_error(best, target, seed)
    cached_data_error = score
    for candidate in candidates:
        p = penalty(candidate, px)
        # Some candidates model conservative lower-bound rejection. Returning
        # the current score cannot win once a nonnegative motion penalty is added.
        raw = data_error(candidate, target, seed)
        partial_lower_bound = f32(raw * f32(0.27))
        if partial_lower_bound >= score - p:
            measured = score
        else:
            measured = raw
        candidate_score = f32(measured + p)
        if candidate_score < score:
            best = candidate
            score = candidate_score
            cached_data_error = measured
    return best, score, cached_data_error


rng = random.Random(0x4D3449)
checked = 0
updates = 0
for case in range(12000):
    px = (rng.choice((1 / 64, 1 / 128, 1 / 256)), rng.choice((1 / 64, 1 / 128, 1 / 256)))
    target = (rng.uniform(-0.14, 0.14), rng.uniform(-0.14, 0.14))
    candidates = []
    for index in range(rng.randrange(8, 50)):
        # Use a deterministic lattice around the likely winner, then sprinkle
        # non-lattice subpixel vectors to exercise exact winner bookkeeping.
        if index % 3:
            candidate = (f32(rng.randint(-12, 12) * px[0] * 0.5),
                         f32(rng.randint(-12, 12) * px[1] * 0.5))
        else:
            candidate = (f32(rng.uniform(-0.18, 0.18)), f32(rng.uniform(-0.18, 0.18)))
        candidates.append(candidate)
    if case % 11 == 0:
        candidates.insert(3, candidates[0])  # repeated sample / strict tie

    best, score, cached = scan(candidates, target, px, case % 31)
    direct_center = data_error(best, target, case % 31)
    assert cached == direct_center, (
        f"cached center mismatch: case={case}, best={best}, cached={cached}, direct={direct_center}"
    )
    # The cached score is data-only: subtracting motion penalty from the
    # penalized accumulated score is deliberately not used (float cancellation).
    assert math.isfinite(score) and score >= cached
    checked += 1
    updates += int(best != (0.0, 0.0))

assert checked == 12000
assert updates > 1000
print(
    "M4.9 subpixel-center score reuse smoke test passed: source guards and "
    f"{checked} deterministic winner-score traces ({updates} moved winners); "
    "cached unpenalized center exactly matches direct winner evaluation."
)
