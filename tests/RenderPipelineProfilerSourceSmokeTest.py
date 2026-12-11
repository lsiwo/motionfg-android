#!/usr/bin/env python3
"""Source guards for low-overhead M3.3 render-pipeline diagnostics."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
PROFILER = (ROOT / "app/java/dev/lsiwo/motionfg/RenderPipelineProfiler.java").read_text(encoding="utf-8")

for token in (
    "private final RenderPipelineProfiler pipelineProfiler = new RenderPipelineProfiler()",
    "RenderPipelineProfiler.CAPTURE_LATCH",
    "RenderPipelineProfiler.PROBE_SUBMIT",
    "RenderPipelineProfiler.CAPTURE_SUBMIT",
    "RenderPipelineProfiler.LUMA_PREFETCH",
    "RenderPipelineProfiler.FLOW_ESTIMATE",
    "RenderPipelineProfiler.FLOW_COARSE_SUBMIT",
    "RenderPipelineProfiler.SCENE_CUT_SUBMIT",
    "RenderPipelineProfiler.FLOW_FINE_SUBMIT",
    "RenderPipelineProfiler.MOTION_VALIDATE_SUBMIT",
    "RenderPipelineProfiler.RENDER_SUBMIT",
    "RenderPipelineProfiler.STAGE_COPY_SUBMIT",
    "RenderPipelineProfiler.SWAP_CALL",
    "RenderPipelineProfiler.FENCE_POLL",
    "RenderPipelineProfiler.DRAW_TICK",
    "RenderPipelineProfiler.SCHEDULER_LATENESS",
    "RenderPipelineProfiler.GPU_COMPLETION",
    "RenderPipelineProfiler.VSYNC_DISPATCH",
    "RenderPipelineProfiler.VSYNC_PERIOD",
    "RenderPipelineProfiler.PRESENT_INTERVAL",
    "Pipeline profile (5s, CPU call times except gpuComplete):",
    "pipelineProfiler.recordPressure(missedDeadlines, replacedSourceFrames)",
):
    if token not in ENGINE:
        raise SystemExit(f"Render pipeline instrumentation guard failed: missing {token!r}")

for token in (
    "long takeEstimateStageNs(int stage)",
    "estimateStageNs[0] = System.nanoTime() - stageStartedNs",
    "estimateStageNs[1] = System.nanoTime() - stageStartedNs",
    "estimateStageNs[2] = System.nanoTime() - stageStartedNs",
    "estimateStageNs[3] = System.nanoTime() - stageStartedNs",
):
    if token not in VIDEO:
        raise SystemExit(f"Per-pass motion timing guard failed: missing {token!r}")

for token in (
    "int pendingRenderFenceCount()",
    "renderFences[0] != 0L ? 1 : 0",
    "renderFences[1] != 0L ? 1 : 0",
):
    if token not in VIDEO:
        raise SystemExit(f"Pending render queue telemetry guard failed: missing {token!r}")

for token in (
    "static final int GPU_COMPLETION = 11",
    "static final int VSYNC_DISPATCH = 17",
    "static final int VSYNC_PERIOD = 18",
    "static final int PRESENT_INTERVAL = 19",
    "static final int FLOW_COARSE_SUBMIT = 12",
    "static final int SCENE_CUT_SUBMIT = 13",
    "static final int FLOW_FINE_SUBMIT = 14",
    "static final int MOTION_VALIDATE_SUBMIT = 15",
    '"flowCoarse", "sceneCut", "flowFine", "motionValidate"',
    "void recordNs(int stage, long durationNs)",
    "void recordMillis(int stage, float durationMs)",
    "void recordPressure(long missed, long replaced)",
    "void recordPendingFences(int pending)",
    "String drainSummary()",
    "private static final long[] BUCKET_LIMITS_NS",
    "private final long[][] histogram",
    "private static long saturatingAdd(long a, long b)",
):
    if token not in PROFILER:
        raise SystemExit(f"Profiler implementation guard failed: missing {token!r}")
if "synchronized" in PROFILER or "android." in PROFILER:
    raise SystemExit("Profiler must remain single-thread-owned, pure Java and independent of Android/GL APIs")
if "GpuBudgetController" in PROFILER or "setAdaptiveTier" in PROFILER:
    raise SystemExit("Diagnostic profiler must not change adaptive quality policy")

present_start = ENGINE.index("private boolean present(")
present_end = ENGINE.index("private void presentLatest()", present_start)
present = ENGINE[present_start:present_end]
if present.index("pipelineProfiler.recordNs(RenderPipelineProfiler.RENDER_SUBMIT") > present.index("long swapStartedNs"):
    raise SystemExit("Render submission timing must exclude the separate swap call")
if present.index("pipelineProfiler.recordNs(RenderPipelineProfiler.SWAP_CALL") > present.index("gpu.frameDrawn(outputKind, pipelineProfiler)"):
    raise SystemExit("Swap call timing must be recorded before GPU fence insertion")

report_start = ENGINE.index("private void reportPipelineHeartbeat()")
report_end = ENGINE.index("private void updateAdaptiveMotionDensity(", report_start)
report = ENGINE[report_start:report_end]
if "Log.i(TAG" not in report or "drainSummary()" not in report or "5_000L" not in report:
    raise SystemExit("Diagnostics must be emitted by a bounded fixed-cadence heartbeat")
if "Pipeline heartbeat (5s):" not in report or "Pipeline profile (5s, CPU call times except gpuComplete):" not in report:
    raise SystemExit("The profiler must distinguish idle heartbeat from measured profile windows")
if "handler.postDelayed(pipelineProfileHeartbeat, 5_000L)" not in ENGINE:
    raise SystemExit("Profiler heartbeat is not scheduled")
draw_start = ENGINE.index("private void drawTick(")
draw_end = ENGINE.index("private void reportPipelineHeartbeat()", draw_start)
if "reportPipelineHeartbeat" in ENGINE[draw_start:draw_end]:
    raise SystemExit("Profiler heartbeat must not be invoked per rendered frame")

print("Render pipeline profiler source guard passed: four motion passes measured separately as CPU submission times, swap split, GPU completion separation, fixed-cadence heartbeat and bounded summaries.")

assert "RenderPipelineProfiler.GPU_PENDING_AGE" in ENGINE
assert "static final int GPU_PENDING_AGE = 20" in PROFILER
assert '"gpuPendingAge"' in PROFILER
age_body = VIDEO.split("long oldestPendingRenderFenceAgeNs(long nowNs)", 1)[1].split("private void rebuildMotionAnalysis()", 1)[0]
for token in ("renderFences[0] != 0L ? renderFenceSubmittedNs[0] : 0L", "renderFences[1] != 0L ? renderFenceSubmittedNs[1] : 0L"):
    assert token in age_body
for forbidden in ("glClientWaitSync(", "glFinish(", "glFenceSync(", "pollRenderFence("):
    assert forbidden not in age_body
shared_poll = ENGINE.split("private void pollGpuCompletion(boolean resumeWhenReady)", 1)[1].split("private boolean present(", 1)[0]
assert shared_poll.index("gpu.pollCompletedRenderFrames(pipelineProfiler);") < shared_poll.index("gpu.oldestPendingRenderFenceAgeNs(System.nanoTime())")

assert "pipelineProfiler.recordFrameSubmission(outputKind);" in present
assert present.index("if (!swapped)") < present.index("pipelineProfiler.recordFrameSwap(outputKind);")
assert "if (stageDirty) pipelineProfiler.recordStageReplacement();" in present
assert "stagedOutputKind = outputKind;" in present
latest = ENGINE.split("private void presentLatest()", 1)[1].split("private void recordPresentedInterval()", 1)[0]
assert latest.index("int outputKind = stagedOutputKind;") < latest.index("gpu.copyStage();")
assert latest.index("if (swapped)") < latest.index("pipelineProfiler.recordFrameSwap(outputKind);")
assert "if (stageDirty) pipelineProfiler.recordStageDiscard();" in ENGINE
assert "lastOutputKind = RenderPipelineProfiler.FRAME_EXPERIMENTAL;" in VIDEO
assert "lastOutputKind = RenderPipelineProfiler.FRAME_FALLBACK;" in VIDEO
assert "RenderPipelineProfiler.FRAME_LEGACY" in VIDEO

assert present.index("pipelineProfiler.recordFrameSwap(outputKind);") < present.index("gpu.frameDrawn(outputKind, pipelineProfiler);")
assert latest.index("if (!gpu.renderAvailable())") < latest.index("stageDirty = false;") < latest.index("gpu.copyStage();")
assert "renderFenceKinds[renderFenceIndex] = outputKind;" in VIDEO
assert "profiler.recordFrameGpuCompletion(renderFenceKinds[index], trustworthyCompletionSample);" in VIDEO
assert "profiler.recordFrameGpuCompletion(outputKind, false);" in VIDEO
assert "renderFenceKinds[i] = -1;" in VIDEO
