#!/usr/bin/env python3
"""A repeated mode selection must reuse preallocated grids, not rebuild them."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
source = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
start = source.index("void setProcessingMode(int nextQuality, CaptureProfile nextProfile, boolean rebuildNow)")
opening = source.index("{", start)
depth = 0
for i in range(opening, len(source)):
    if source[i] == "{": depth += 1
    elif source[i] == "}":
        depth -= 1
        if depth == 0:
            body = source[opening + 1:i]
            break
else:
    raise SystemExit("Unterminated setProcessingMode")

same = body.index("if (quality == normalizedQuality && processingProfile == normalizedProfile)")
reset = body.index("activateMotionGrid(minPreparedAdaptiveTier())", same)
return_at = body.index("return;", reset)
rebuild = body.index("rebuildMotionAnalysis();")
if not (same < reset < return_at) or "rebuildMotionAnalysis()" not in body:
    raise SystemExit("Same-mode reselection must reuse the prepared floor; deferred rebuild remains explicit")
if "releaseMotionGrids()" in body[:return_at] or "deleteTextures(" in body[:return_at]:
    raise SystemExit("Same-mode reselection must not delete preallocated motion textures")
print("Processing-mode no-reallocation guard passed: same-mode reset only selects the prepared device-safe baseline tier.")
