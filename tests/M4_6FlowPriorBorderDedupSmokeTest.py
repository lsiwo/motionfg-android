#!/usr/bin/env python3
"""Verify prior-flow border aliases are skipped without changing unique sample order."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

helper_start = FLOW.index("vec2 decodePrior(")
helper_end = FLOW.index("float subpixelOffset(", helper_start)
helper = FLOW[helper_start:helper_end]
assert "vec2 decodePrior(ivec2 validXY, bool reverse)" in helper
assert "texelFetch(prior, validXY, 0)" in helper
assert "clamp(" not in helper, "Prior address must be clamped exactly once by the caller"

prior_start = FLOW.index("ivec2 size = textureSize(prior, 0);")
prior_end = FLOW.index("vec2 base = best;", prior_start)
prior = FLOW[prior_start:prior_end]
assert "bool priorWindowTouchesBorder = any(lessThanEqual(center, ivec2(0)))" in prior
assert "|| any(greaterThanEqual(center, size - 1));" in prior
assert "if (priorWindowTouchesBorder)" in prior
assert "} else {" in prior
assert "Interior addresses cannot alias after clamping" in prior
assert "Decoded-vector de-duplication below still" in prior
assert "vec2 priorMotion = decodePrior(center + ivec2(x, y), reverse);" in prior
assert "if (rememberPriorVector(priorMotion, seenPrior, seenPriorCount))" in prior
assert "consider(b, priorMotion, px, dx, dy, original, centeredOriginal," in prior
assert "bool duplicateY = (y == 0 && (center.y <= 0 || center.y >= size.y))" in prior
assert "|| (y == 1 && center.y >= size.y - 1);" in prior
assert "bool duplicateX = (x == 0 && (center.x <= 0 || center.x >= size.x))" in prior
assert "|| (x == 1 && center.x >= size.x - 1);" in prior
assert prior.index("if (duplicateY) continue;") < prior.index("for (int x = -1; x <= 1; ++x)")
assert prior.index("if (duplicateX) continue;") < prior.index("ivec2 priorCoord = clamp(")
assert "vec2 priorMotion = decodePrior(priorCoord, reverse);" in prior
assert prior.count("if (rememberPriorVector(priorMotion, seenPrior, seenPriorCount))") == 2


def clamp(v, size):
    return min(max(v, 0), size - 1)


def old_sequence(width, height, cx, cy):
    return [
        (clamp(cx + x, width), clamp(cy + y, height))
        for y in (-1, 0, 1)
        for x in (-1, 0, 1)
    ]


def new_sequence(width, height, cx, cy):
    result = []
    for y in (-1, 0, 1):
        duplicate_y = (y == 0 and (cy <= 0 or cy >= height)) or (
            y == 1 and cy >= height - 1
        )
        if duplicate_y:
            continue
        for x in (-1, 0, 1):
            duplicate_x = (x == 0 and (cx <= 0 or cx >= width)) or (
                x == 1 and cx >= width - 1
            )
            if duplicate_x:
                continue
            result.append((clamp(cx + x, width), clamp(cy + y, height)))
    return result


checked = 0
removed = 0
for width in range(1, 9):
    for height in range(1, 9):
        # uv is in [0,1]; center can equal size at the upper boundary due to
        # integer conversion, so include that edge case as well.
        for cy in range(0, height + 1):
            for cx in range(0, width + 1):
                old = old_sequence(width, height, cx, cy)
                new = new_sequence(width, height, cx, cy)
                first_occurrences = list(dict.fromkeys(old))
                assert new == first_occurrences, (
                    f"Unique address order changed: size={width}x{height}, "
                    f"center=({cx},{cy}), old={old}, new={new}"
                )
                assert len(new) == len(set(new)), "A clamped prior texel was still duplicated"
                checked += 1
                removed += len(old) - len(new)

assert checked == sum((w + 1) * (h + 1) for w in range(1, 9) for h in range(1, 9))
assert removed > 0
print(
    "M4.6 prior-border dedup smoke test passed: source guards and "
    f"{checked} texture-size/coordinate cases; {removed} duplicate clamped samples removed "
    "without changing first-occurrence order."
)
