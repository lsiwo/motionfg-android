#!/usr/bin/env python3
"""Verify adaptive structural-error gating preserves exact binary32 scores."""
from pathlib import Path
import random
import struct

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

start = FLOW.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
end = FLOW.index("float errorFromNeighborhoodWithCenteredOriginal(", start)
helper = FLOW[start:end]
raw_at = helper.index("float raw)")
weight_declaration_at = helper.index("float structureWeight;")
saturated_gate_at = helper.index("if (contrastA >= 0.075)")
comparison_gate_at = helper.index("float detail = max(contrastA, patchContrast(comparison));")
low_detail_gate_at = helper.index("if (detail <= 0.012) return raw;")
mean_at = helper.index("float meanB = patchMean(comparison);")
structural_at = helper.index("float structural =")
weight_at = helper.index("structureWeight = 0.72 * smoothstep(0.012, 0.075, detail);")
assert raw_at < weight_declaration_at < saturated_gate_at < comparison_gate_at < low_detail_gate_at < weight_at < mean_at < structural_at
assert "structureWeight = 0.72;" in helper
assert "if (contrastA >= 0.075)" in helper
assert "float detail = max(contrastA, patchContrast(comparison));" in helper
assert "if (detail <= 0.012) return raw;" in helper
assert "return mix(raw, structural, structureWeight);" in helper
assert helper.count("patchContrast(comparison)") == 1
assert helper.count("patchMean(comparison)") == 1
assert helper.count("smoothstep(0.012, 0.075, detail)") == 1


def f32(value):
    return struct.unpack("!f", struct.pack("!f", float(value)))[0]


def add(a, b): return f32(f32(a) + f32(b))
def sub(a, b): return f32(f32(a) - f32(b))
def mul(a, b): return f32(f32(a) * f32(b))
def div(a, b): return f32(f32(a) / f32(b))


def sum_f32(values):
    result = f32(0.0)
    for value in values:
        result = add(result, value)
    return result


def patch_mean(patch, fast):
    center, edges, corners = patch
    edge_sum = sum_f32(edges)
    if fast:
        return mul(add(center, edge_sum), 0.2)
    return div(add(add(center, edge_sum), sum_f32(corners)), 9.0)


def patch_contrast(patch, fast):
    center, edges, corners = patch
    values = [abs(sub(value, center)) for value in edges]
    if not fast:
        values.extend(abs(sub(value, center)) for value in corners)
    return max(values)


def smoothstep(edge0, edge1, value):
    t = div(sub(value, edge0), sub(edge1, edge0))
    t = f32(min(1.0, max(0.0, t)))
    return mul(mul(t, t), sub(3.0, mul(2.0, t)))


def raw_error(original, comparison):
    ac, ae, ak = original
    bc, be, bk = comparison
    result = add(mul(0.20, abs(sub(ac, bc))),
                 sum_f32(mul(0.11, abs(sub(x, y))) for x, y in zip(ae, be)))
    return add(result, sum_f32(mul(0.09, abs(sub(x, y))) for x, y in zip(ak, bk)))


def old_score(original, comparison, fast, contrast_a):
    ac, ae, ak = original
    bc, be, bk = comparison
    mean_a = patch_mean(original, fast)
    mean_b = patch_mean(comparison, fast)
    raw = raw_error(original, comparison)
    structural = add(
        mul(0.20, abs(sub(sub(ac, mean_a), sub(bc, mean_b)))),
        sum_f32(mul(0.11, abs(sub(sub(x, mean_a), sub(y, mean_b)))) for x, y in zip(ae, be)),
    )
    structural = add(
        structural,
        sum_f32(mul(0.09, abs(sub(sub(x, mean_a), sub(y, mean_b)))) for x, y in zip(ak, bk)),
    )
    contrast_b = patch_contrast(comparison, fast)
    detail = max(contrast_a, contrast_b)
    weight = mul(0.72, smoothstep(0.012, 0.075, detail))
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


def centered_reference(original, mean_a):
    center, edges, corners = original
    return (
        sub(center, mean_a),
        tuple(sub(value, mean_a) for value in edges),
        tuple(sub(value, mean_a) for value in corners),
    )


def new_score(original, centered, comparison, fast, contrast_a, counters):
    raw = raw_error(original, comparison)
    detail = contrast_a
    if contrast_a >= f32(0.075):
        weight = f32(0.72)
        counters["saturated_source"] += 1
        counters["smoothstep_skipped"] += 1
    else:
        detail = max(contrast_a, patch_contrast(comparison, fast))
        counters["comparison_contrast"] += 1
        if detail <= f32(0.012):
            counters["raw_only"] += 1
            return raw
        weight = mul(0.72, smoothstep(0.012, 0.075, detail))
        counters["smoothstep"] += 1

    bc, be, bk = comparison
    cc, ce, ck = centered
    mean_b = patch_mean(comparison, fast)
    structural = add(
        mul(0.20, abs(sub(cc, sub(bc, mean_b)))),
        sum_f32(mul(0.11, abs(sub(x, sub(y, mean_b)))) for x, y in zip(ce, be)),
    )
    if fast:
        repeated_corner_term = mul(0.09, abs(sub(mean_b, patch_mean(original, fast))))
        repeated_corner_pair = add(repeated_corner_term, repeated_corner_term)
        structural = add(structural, add(repeated_corner_pair, repeated_corner_pair))
    else:
        structural = add(
            structural,
            sum_f32(mul(0.09, abs(sub(x, sub(y, mean_b)))) for x, y in zip(ck, bk)),
        )
    counters["structural"] += 1
    return add(mul(sub(1.0, weight), raw), mul(weight, structural))


def subpixel_offset(left, center, right):
    curvature = sub(add(left, right), mul(2.0, center))
    if min(left, right) < center or curvature < 0.002:
        return f32(0.0)
    return f32(min(0.5, max(-0.5, mul(0.5, div(sub(left, right), curvature)))))


rng = random.Random(0x4D3412)
counters = {"comparison_contrast": 0, "saturated_source": 0, "raw_only": 0, "structural": 0,
            "smoothstep": 0, "smoothstep_skipped": 0}
score_count = fits = fast_fits = full_fits = 0

# Include exact and adjacent representable values around both smoothstep gates.
thresholds = [f32(0.0), f32(0.012), f32(0.0120001), f32(0.0749999),
              f32(0.075), f32(0.0750001), f32(0.25), f32(0.9)]
for case in range(24000):
    fast = (case & 1) == 0
    if case % 97 == 0:
        level = f32((case % 11) / 10.0)
        original = (level, (level,) * 4, (level,) * 4)
    elif case % 101 == 0:
        original = (f32(0.0), (f32(1.0), f32(0.0), f32(1.0), f32(0.0)),
                    (f32(1.0), f32(0.0), f32(1.0), f32(0.0)))
    elif case % 17 == 0:
        base = f32(rng.random())
        delta = thresholds[(case // 17) % len(thresholds)]
        other = f32(min(1.0, add(base, delta)))
        original = (base, (other, base, base, base), (base,) * 4)
    else:
        original = (f32(rng.random()),
                    tuple(f32(rng.random()) for _ in range(4)),
                    tuple(f32(rng.random()) for _ in range(4)))

    # In FAST refinement the shader intentionally stores no diagonal taps.
    if fast:
        original = (original[0], original[1], (f32(0.0),) * 4)

    mean_a = patch_mean(original, fast)
    contrast_a = patch_contrast(original, fast)
    centered = centered_reference(original, mean_a)
    old_flanks = []
    new_flanks = []
    for flank_index in range(4):
        if case % 89 == 0 and flank_index == 0:
            comparison = original
        elif case % 13 == 0:
            level = f32(rng.random())
            comparison = (level, (level,) * 4, (level,) * 4)
        else:
            comparison = (f32(rng.random()),
                          tuple(f32(rng.random()) for _ in range(4)),
                          tuple(f32(rng.random()) for _ in range(4)))
        if fast:
            comparison = (comparison[0], comparison[1], (f32(0.0),) * 4)
        old_value = old_score(original, comparison, fast, contrast_a)
        new_value = new_score(original, centered, comparison, fast, contrast_a, counters)
        assert old_value == new_value, (
            f"binary32 score drift case={case} flank={flank_index} fast={fast}: "
            f"{old_value} != {new_value}"
        )
        old_flanks.append(old_value)
        new_flanks.append(new_value)
        score_count += 1

    center = f32(rng.random() * 0.12)
    old_offset = (subpixel_offset(old_flanks[0], center, old_flanks[1]),
                  subpixel_offset(old_flanks[2], center, old_flanks[3]))
    new_offset = (subpixel_offset(new_flanks[0], center, new_flanks[1]),
                  subpixel_offset(new_flanks[2], center, new_flanks[3]))
    assert old_offset == new_offset, f"subpixel offset drift case={case}: {old_offset} != {new_offset}"
    fits += 1
    if fast:
        fast_fits += 1
    else:
        full_fits += 1

assert fits == 24000 and fast_fits == full_fits == 12000
assert score_count == 96000
assert counters["comparison_contrast"] > 0
assert counters["saturated_source"] > 0
assert counters["raw_only"] > 0
assert counters["structural"] > 0
assert counters["smoothstep"] > 0 and counters["smoothstep_skipped"] == counters["saturated_source"]
print(
    "M4.12 adaptive structure-gating smoke test passed: source guards and "
    f"{score_count} binary32 flank scores across {fits} fits "
    f"({fast_fits} FAST, {full_fits} full); all scores and subpixel offsets "
    "are bit-identical. Model branch counts: "
    f"{counters['saturated_source']} saturated-source contrast skips, "
    f"{counters['raw_only']} zero-weight structural skips, "
    f"{counters['structural']} structural evaluations, "
    f"{counters['smoothstep_skipped']} saturated smoothstep skips."
)
