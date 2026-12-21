#!/usr/bin/env python3
"""Source guards for grouping complete bidirectional GPU stages under timer queries."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PAIR = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuBidirectionalFlow.java").read_text(encoding="utf-8")
FLOW = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFlow.java").read_text(encoding="utf-8")
PYRAMID = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuPyramid.java").read_text(encoding="utf-8")
CONSISTENCY = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuConsistency.java").read_text(encoding="utf-8")
RECONSTRUCTION = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuReconstruction.java").read_text(encoding="utf-8")

for token in (
    "EngineGpuPyramid pyramidA", "EngineGpuPyramid pyramidB",
    "EngineGpuLumaPair lumaPair",
    "EngineGpuFlow forwardFlow", "EngineGpuFlow backwardFlow",
    "EngineGpuFrameMemoryPlan memoryPlan",
    "EngineGpuStageCostModel.BIDIRECTIONAL_FLOW",
    "lumaPair.build(frameA, frameB)",
    "pyramidA.build(sourceLumaA)", "pyramidB.build(sourceLumaB)",
    "forwardFlow.build(lumaA, lumaB", "backwardFlow.build(lumaB, lumaA",
    "finally", "if (measured) timerQueries.end()",
    "private final int[] lumaA, lumaB;",
    "private final int[] forwardTextures, backwardTextures;",
    "int[] forwardFlowTextures()",
    "int[] backwardFlowTextures()",
    "int forwardFlowEncoding()",
    "int backwardFlowEncoding()",
    "refreshFlowTextures();",
    "new int[flowPlan.levelCount()]",
    "levelScale != (1 << i)",
    "isConfiguredFor(flowPlan)", "isConfiguredFor(pyramidPlan)",
):
    if token not in PAIR:
        raise SystemExit(f"Bidirectional-flow measurement guard failed: missing {token!r}")

pair_start = PAIR.index("void buildFromColor(")
pair_end = PAIR.index("EngineGpuFlow forwardFlow()", pair_start)
pair_body = PAIR[pair_start:pair_end]
if pair_body.index("timerQueries.begin(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW)") > pair_body.index("lumaPair.build(frameA, frameB)"):
    raise SystemExit("Bidirectional-flow timer must include full-resolution luma extraction")
if pair_body.index("lumaPair.build(frameA, frameB)") > pair_body.index("pyramidA.build"):
    raise SystemExit("Luma extraction must precede both source pyramids")
if pair_body.index("forwardFlow.build") > pair_body.index("backwardFlow.build"):
    raise SystemExit("Both flow directions must be built inside the same measured stage")

for source, method, stage in (
    (CONSISTENCY, "void buildLevelZeroMeasured(", "EngineGpuStageCostModel.CONSISTENCY"),
    (RECONSTRUCTION, "int buildMeasured(", "EngineGpuStageCostModel.RECONSTRUCTION"),
):
    if method not in source or stage not in source:
        raise SystemExit(f"Missing measured GPU stage wrapper: {stage}")
    start = source.index(method)
    body = source[start:]
    if "timerQueries.begin(" + stage + ")" not in body or "finally" not in body:
        raise SystemExit(f"Measured GPU stage is not exception-safe: {stage}")
    if "if (measured) timerQueries.end()" not in body:
        raise SystemExit(f"Measured GPU stage does not close its query: {stage}")

for source, token in (
    (FLOW, "boolean isConfiguredFor(EngineFlowPlan expectedPlan)"),
    (PYRAMID, "boolean isConfiguredFor(EnginePyramidPlan expectedPlan)"),
):
    if token not in source:
        raise SystemExit(f"GPU owner plan identity guard is missing: {token}")

for source, method, end_marker in (
    (PAIR, "void buildFromColor(", "private void buildFromLuma("),
    (CONSISTENCY, "void buildLevelZeroMeasured(", "private void drawMask("),
    (RECONSTRUCTION, "int buildMeasured(", "int outputTexture()"),
):
    start = source.index(method)
    end = source.index(end_marker, start)
    body = source[start:end]
    for allocation in ("new int[", "new long[", "new float["):
        if allocation in body:
            raise SystemExit(f"Per-frame GPU stage wrapper allocates an array: {method}")

print("GPU stage timing source checks passed: both flow directions and both luma pyramids are grouped; consistency and reconstruction are measured separately with exception-safe query closure.")

assert "timerQueries.begin(EngineGpuStageCostModel.PREPARED_RECONSTRUCTION)" in RECONSTRUCTION
pipeline = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java").read_text(encoding="utf-8")
assert "context.mode != GlContext.SDR, timerQueries, reuse)" in pipeline
live = pipeline.split("Result buildRealtime(", 1)[1].split("private int runMeasuredStages(", 1)[0]
assert "scheduler.planMeasured(" in live and "scheduler.planPreparedMeasured(" not in live
diagnostic = pipeline.split("Result buildPreparedForDiagnostic(", 1)[1].split("boolean diagnosticPreparedTimersSupported()", 1)[0]
assert "scheduler.planPreparedMeasured(" in diagnostic
assert "precedingGpuDebtBoundNanos" in diagnostic
assert diagnostic.index("preparedFrameA != frameIdA") < diagnostic.index("scheduler.planPreparedMeasured(") < diagnostic.index("runMeasuredStages(")
print("Retained-pair measurement guard: independent query stage; live admission remains conservative.")
