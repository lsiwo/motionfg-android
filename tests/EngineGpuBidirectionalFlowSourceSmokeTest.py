#!/usr/bin/env python3
"""Source guards for identical-frame pyramid reuse in the bidirectional GPU flow stage."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuBidirectionalFlow.java").read_text(
    encoding="utf-8"
)

for token in (
    "private final int[] lumaA, lumaB;",
    "if (sourceLumaA == sourceLumaB)",
    "pyramidA.build(sourceLumaA);",
    "System.arraycopy(lumaA, 0, lumaB, 0, lumaA.length);",
    "pyramidB.build(sourceLumaB);",
    "forwardFlow.build(lumaA, lumaB, coarseSearchRadius,",
    "backwardFlow.build(lumaB, lumaA, coarseSearchRadius,",
):
    if token not in SOURCE:
        raise SystemExit(f"Bidirectional-flow source guard failed: missing {token!r}")

start = SOURCE.index("private void buildFromLuma(")
end = SOURCE.index("private void ensureOpen()", start)
build = SOURCE[start:end]
same_start = build.index("if (sourceLumaA == sourceLumaB)")
else_start = build.index("} else {", same_start)
forward_start = build.index("forwardFlow.build(")
backward_start = build.index("backwardFlow.build(")
same_path = build[same_start:else_start]
different_path = build[else_start:forward_start]

if "pyramidB.build(" in same_path:
    raise SystemExit("Identical luma handles must not trigger the second pyramid build")
if "pyramidA.build(sourceLumaA);" not in same_path or "fillLumaLevels(sourceLumaA, pyramidA, lumaA);" not in same_path:
    raise SystemExit("Identical luma handles must still build and populate the first pyramid")
if "System.arraycopy(lumaA, 0, lumaB, 0, lumaA.length);" not in same_path:
    raise SystemExit("Identical-frame flow must reuse preallocated pyramid-level handles")
if "pyramidA.build(sourceLumaA);" not in different_path or "pyramidB.build(sourceLumaB);" not in different_path:
    raise SystemExit("Distinct source textures must continue building both pyramids")
if build.count("forwardFlow.build(") != 1 or build.count("backwardFlow.build(") != 1:
    raise SystemExit("Both motion directions must continue running after pyramid selection")
if forward_start < else_start or backward_start < forward_start:
    raise SystemExit("Bidirectional flow passes must run after either pyramid path")
if "new int[" in build or "new long[" in build:
    raise SystemExit("The per-pair pyramid path must remain allocation-free")

print("Bidirectional GPU flow source checks passed: identical-frame pyramids are reused without changing the distinct-frame path.")
