#!/usr/bin/env python3
"""Prove the sparse coarse-flow expansion skips only already-scored lattice points."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FLOW = (ROOT / "app/assets/shaders/flow.frag").read_text(encoding="utf-8")

ring_start = FLOW.index("vec2 edgeBase = best;")
ring_end = FLOW.index("if (score <= 0.0) return clamp(best / span, -1.0, 1.0);", ring_start)
ring = FLOW[ring_start:ring_end]
assert "vec2 edgeBaseGrid = edgeBase / (px * 2.0);" in ring
assert "vec2 candidateGrid = edgeBaseGrid + vec2(x, y) * 4.0;" in ring
assert "max(abs(candidateGrid.x), abs(candidateGrid.y))" in ring
assert "> float(radius) + 0.25" in ring
assert "consider(b, edgeBase + vec2(x, y) * px * 8.0" in ring
assert ring.index("if (max(abs(candidateGrid.x)") < ring.index("consider(b, edgeBase +")
assert "same 2-pixel coarse lattice" in ring

# Search geometry: the regular coarse tier has radius 4 and spacing 2*px.
# Therefore a best vector that triggers the expanded ring lies on the perimeter
# of [-4,4]^2 in coarse-grid units. Each ring offset advances by four grid cells.
radius = 4
regular = {(x, y) for y in range(-radius, radius + 1)
                    for x in range(-radius, radius + 1)}
# The baseline at (0, 0) is also already scored, even though the regular loops skip it.
assert (0, 0) in regular
checked_ring_candidates = 0
skipped_duplicates = 0
visited_outside = set()
for by in range(-radius, radius + 1):
    for bx in range(-radius, radius + 1):
        if max(abs(bx), abs(by)) != radius:
            continue
        edge_base = (bx, by)
        this_ring = set()
        for oy in (-1, 0, 1):
            for ox in (-1, 0, 1):
                if ox == 0 and oy == 0:
                    continue
                candidate = (bx + ox * 4, by + oy * 4)
                checked_ring_candidates += 1
                already_scored = max(abs(candidate[0]), abs(candidate[1])) <= radius
                if already_scored:
                    skipped_duplicates += 1
                    assert candidate in regular, (edge_base, candidate)
                    continue
                assert candidate not in regular, (edge_base, candidate)
                assert candidate not in this_ring, (edge_base, candidate)
                this_ring.add(candidate)
        assert len(this_ring) <= 8
        visited_outside.update(this_ring)

assert checked_ring_candidates > 100
assert skipped_duplicates > 100, f"Expected duplicate filtering to matter, got {skipped_duplicates}"
assert visited_outside, "The expansion must still visit genuinely new positions"
print(
    "M4.5 coarse-ring dedup smoke test passed: integral coarse-grid geometry, "
    f"{checked_ring_candidates} perimeter probes, {skipped_duplicates} already-scored "
    f"positions filtered, {len(visited_outside)} unique outward positions retained."
)
