#!/usr/bin/env python3
"""Source guards for GL resource teardown and EGL context-loss abandonment."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OWNER_PATHS = (
    "EngineGpuLumaPair.java",
    "EngineGpuPyramid.java",
    "EngineGpuFlow.java",
    "EngineGpuConsistency.java",
    "EngineGpuReconstruction.java",
    "EngineGlesTimerQueryAdapter.java",
)
FORBIDDEN_GLES = ("glDelete", "glBind", "glGetError", "glFinish", "glClientWait", "glEndQuery")

for filename in OWNER_PATHS:
    source = (ROOT / "app/java/dev/lsiwo/motionfg" / filename).read_text(encoding="utf-8")
    if "void abandonContext()" not in source:
        raise SystemExit(f"{filename}: missing context-loss abandonment")
    start = source.index("void abandonContext()")
    end = source.index("\n    }", start)
    body = source[start:end]
    for call in FORBIDDEN_GLES:
        if call in body:
            raise SystemExit(f"{filename}: abandonContext must not call GLES ({call})")

PAIR = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuBidirectionalFlow.java").read_text(
    encoding="utf-8"
)
PIPELINE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java").read_text(
    encoding="utf-8"
)

for token in (
    "implements AutoCloseable", "void abandonContext()",
    "backwardFlow.abandonContext()", "forwardFlow.abandonContext()",
    "pyramidB.abandonContext()", "pyramidA.abandonContext()", "lumaPair.abandonContext()",
    "backwardFlow.close()", "forwardFlow.close()", "pyramidB.close()",
    "pyramidA.close()", "lumaPair.close()",
):
    if token not in PAIR:
        raise SystemExit(f"Bidirectional-flow resource lifecycle is incomplete: {token}")

for token in (
    "implements AutoCloseable", "void abandonContext()", "close()",
    "timerQueries.abandonContext()", "reconstruction.abandonContext()",
    "consistency.abandonContext()", "bidirectionalFlow.abandonContext()",
    "closeOne(reconstruction, failure)", "closeOne(consistency, failure)",
    "closeOne(bidirectionalFlow, failure)", "closeOne(timerQueries, failure)",
):
    if token not in PIPELINE:
        raise SystemExit(f"Frame-pipeline resource lifecycle is incomplete: {token}")

pair_close_start = PAIR.index("@Override public void close()")
pair_close_end = PAIR.index("private void refreshFlowTextures()", pair_close_start)
pair_close = PAIR[pair_close_start:pair_close_end]
pair_close_order = (
    "backwardFlow.close()", "forwardFlow.close()", "pyramidB.close()",
    "pyramidA.close()", "lumaPair.close()"
)
pair_positions = [pair_close.index(token) for token in pair_close_order]
if pair_positions != sorted(pair_positions):
    raise SystemExit("Bidirectional-flow resources must close in reverse construction order")

pipeline_abandon_start = PIPELINE.index("void abandonContext()")
pipeline_close_start = PIPELINE.index("@Override public void close()", pipeline_abandon_start)
pipeline_abandon = PIPELINE[pipeline_abandon_start:pipeline_close_start]
for call in FORBIDDEN_GLES:
    if call in pipeline_abandon:
        raise SystemExit(f"Frame-pipeline context-loss path calls GLES: {call}")

pipeline_close_end = PIPELINE.index("private static RuntimeException closeOne", pipeline_close_start)
pipeline_close = PIPELINE[pipeline_close_start:pipeline_close_end]
pipeline_close_order = (
    "closeOne(reconstruction, failure)", "closeOne(consistency, failure)",
    "closeOne(bidirectionalFlow, failure)", "closeOne(timerQueries, failure)"
)
pipeline_positions = [pipeline_close.index(token) for token in pipeline_close_order]
if pipeline_positions != sorted(pipeline_positions):
    raise SystemExit("Frame-pipeline resources must close in reverse construction order")

print("GPU resource lifecycle source checks passed: reverse-order GL teardown and no-GL context-loss abandonment across all owners.")
