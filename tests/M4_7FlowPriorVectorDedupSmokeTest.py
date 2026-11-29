#!/usr/bin/env python3
"""Prove duplicate decoded prior vectors cannot change the strict-score winner."""
from pathlib import Path
import math
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

helper_start = FLOW.index("bool rememberPriorVector(")
helper_end = FLOW.index("float subpixelOffset(", helper_start)
helper = FLOW[helper_start:helper_end]
assert "bool rememberPriorVector(vec2 candidate, inout vec2 seen[10], inout int count)" in helper
assert "if (i >= count) break;" in helper
assert "if (all(equal(candidate, seen[i]))) return false;" in helper
assert "seen[count] = candidate;" in helper
assert "++count;" in helper

prior_start = FLOW.index("// Zero motion was scored before entering the prior tier.")
prior_end = FLOW.index("if (score <= 0.0) return clamp(best / span, -1.0, 1.0);", prior_start)
prior = FLOW[prior_start:prior_end]
assert "vec2 seenPrior[10];" in prior
assert "seenPrior[0] = vec2(0.0);" in prior
assert "int seenPriorCount = 1;" in prior
assert prior.count("if (rememberPriorVector(priorMotion, seenPrior, seenPriorCount))") == 2
assert "vec2 priorMotion = decodePrior(priorCoord, reverse);" in prior
assert "vec2 priorMotion = decodePrior(center + ivec2(x, y), reverse);" in prior

# The score of a prior candidate is a deterministic function of its decoded
# vector: uv+test and the magnitude penalty are identical for exact duplicates.
# Model highp arithmetic with binary32 rounding around the normalized decode.
def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def decode(code_x, code_y, span_x, span_y):
    zero = f32(128.0 / 255.0)
    slope = f32(127.0 / 255.0)
    vx = f32(f32(f32(code_x / 255.0) - zero) / slope * span_x)
    vy = f32(f32(f32(code_y / 255.0) - zero) / slope * span_y)
    return (vx, vy)


def score(vector, target, px):
    dx = vector[0] - target[0]
    dy = vector[1] - target[1]
    data_error = 0.013 * abs(dx) + 0.009 * abs(dy) + 0.0017 * abs(dx + dy)
    motion_penalty = 0.00045 * math.hypot(vector[0] / px[0], vector[1] / px[1])
    return data_error + motion_penalty


def choose(sequence, target, px):
    best_vector = (0.0, 0.0)
    best_score = score(best_vector, target, px)
    for vector in sequence:
        candidate_score = score(vector, target, px)
        if candidate_score < best_score:
            best_vector = vector
            best_score = candidate_score
    return best_vector, best_score


def unique_first(sequence):
    result = []
    seen = {(0.0, 0.0)}  # baseline already scored before prior candidates
    for vector in sequence:
        if vector in seen:
            continue
        seen.add(vector)
        result.append(vector)
    return result

rng = random.Random(0x4F4C4F57)
checked = 0
removed = 0
for _ in range(3500):
    span_x = rng.choice((32.0, 64.0, 128.0, 256.0, 512.0))
    span_y = rng.choice((32.0, 64.0, 128.0, 256.0, 512.0))
    px = (rng.choice((1 / 64, 1 / 128, 1 / 256)),
          rng.choice((1 / 64, 1 / 128, 1 / 256)))
    # Draw 1..9 source codes, then deliberately repeat some exact pairs to
    # model uniform/quantized motion fields and mirrored RG/BA prior channels.
    codebook = [(rng.randrange(256), rng.randrange(256)) for _ in range(rng.randrange(1, 10))]
    codes = [rng.choice(codebook) for _ in range(9)]
    if rng.random() < 0.15:
        codes[rng.randrange(9)] = (128, 128)  # duplicate of zero-motion baseline
    vectors = [decode(x, y, span_x, span_y) for x, y in codes]
    target = (rng.uniform(-span_x, span_x), rng.uniform(-span_y, span_y))

    exhaustive = choose(vectors, target, px)
    deduplicated = choose(unique_first(vectors), target, px)
    assert exhaustive == deduplicated, (
        f"Winner changed: vectors={vectors}, target={target}, exhaustive={exhaustive}, "
        f"dedup={deduplicated}"
    )
    unique = unique_first(vectors)
    assert len(unique) == len(set(unique))
    removed += len(vectors) - len(unique)
    checked += 1

assert checked == 3500
assert removed > 0
print(
    "M4.7 prior-vector dedup smoke test passed: source guards and "
    f"{checked} deterministic quantized-vector searches; {removed} duplicate "
    "candidate evaluations safely omitted with identical strict-score winners."
)
