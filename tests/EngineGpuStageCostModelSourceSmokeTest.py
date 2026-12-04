#!/usr/bin/env python3
"""Source guards for cached GPU timing-cost estimates."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuStageCostModel.java").read_text(
    encoding="utf-8"
)

if "private boolean estimateDirty = true;" not in SOURCE:
    raise SystemExit("Cost model must explicitly track cached estimate freshness")

estimate_start = SOURCE.index("Estimate estimate()")
estimate_end = SOURCE.index("private long conservativeP95(", estimate_start)
estimate = SOURCE[estimate_start:estimate_end]
if estimate.count("if (!estimateDirty) return estimate;") != 1:
    raise SystemExit("Repeated frame-boundary reads must return the cached estimate")
if estimate.index("if (!estimateDirty) return estimate;") > estimate.index("conservativeP95("):
    raise SystemExit("The cache guard must run before any P95 sort/copy work")
if estimate.index("estimateDirty = false;") > estimate.index("if (!configured)"):
    raise SystemExit("The cache must settle even while the model is unconfigured")

for method, end in (
    ("void recordGpuDurationNanos(", "void recordAggregatePipelineDurationNanos("),
    ("void recordAggregatePipelineDurationNanos(", "Estimate estimate()"),
):
    start = SOURCE.index(method)
    body = SOURCE[start:SOURCE.index(end, start)]
    if "estimateDirty = true;" not in body:
        raise SystemExit(f"New GPU timing samples must invalidate the estimate cache: {method}")

clear_start = SOURCE.index("private void clearSamples()")
clear_end = SOURCE.index("private void clearEstimate(", clear_start)
if "estimateDirty = true;" not in SOURCE[clear_start:clear_end]:
    raise SystemExit("Disjoint/context resets must invalidate the estimate cache")

if "System.arraycopy(samples, 0, sortScratch, 0, count)" not in SOURCE:
    raise SystemExit("Conservative bounded P95 calculation must remain intact")
if "HEADROOM_NUMERATOR = 5" not in SOURCE or "HEADROOM_DENOMINATOR = 4" not in SOURCE:
    raise SystemExit("Conservative 25 percent GPU timing headroom must remain intact")

print("GPU cost-model source checks passed: P95 is recomputed only after sample/configuration changes.")
