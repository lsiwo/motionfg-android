#!/usr/bin/env python3
"""Source guards for the opt-in deadline-gated GPU frame coordinator."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PIPELINE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java").read_text(
    encoding="utf-8"
)
PAIR = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuBidirectionalFlow.java").read_text(
    encoding="utf-8"
)
CONSISTENCY = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuConsistency.java").read_text(
    encoding="utf-8"
)
RECONSTRUCTION = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuReconstruction.java").read_text(
    encoding="utf-8"
)
TIMER = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGlesTimerQueryAdapter.java").read_text(
    encoding="utf-8"
)
COSTS = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuStageCostModel.java").read_text(
    encoding="utf-8"
)
SCHEDULER = (ROOT / "app/java/dev/lsiwo/motionfg/EngineDeadlineScheduler.java").read_text(
    encoding="utf-8"
)

for token in (
    "private final EngineGpuBidirectionalFlow bidirectionalFlow",
    "private final EngineGpuConsistency consistency",
    "private final EngineGpuReconstruction reconstruction",
    "private final EngineGlesTimerQueryAdapter timerQueries",
    "private final EngineGpuStageCostModel costModel",
    "private final EngineDeadlineScheduler scheduler",
    "private final Result result = new Result()",
    "implements AutoCloseable",
    "void abandonContext()",
    "timerQueries.abandonContext()",
    "reconstruction.abandonContext()",
    "consistency.abandonContext()",
    "bidirectionalFlow.abandonContext()",
    "closeOne(reconstruction, failure)",
    "closeOne(consistency, failure)",
    "closeOne(bidirectionalFlow, failure)",
    "closeOne(timerQueries, failure)",
    "bidirectionalFlow.usesTimerQueries(timerQueries)",
    "timerQueries.usesCostModel(costModel)",
    "bidirectionalFlow.usesMemoryPlan(memoryPlan)",
    "memoryPlan.consistencyPlan.flowPlan != memoryPlan.flowPlan",
    "consistency.isConfiguredFor(memoryPlan.flowPlan)",
    "reconstruction.isConfiguredFor(memoryPlan.pyramidPlan.sourceWidth",
    "boolean calibratePairAndDiscardSynthetic(",
    "private int pollCompletedTimingsAhead()",
    "private int pollCompletedTimingsForRealtime()",
    "void finishTimingPollCycle()",
    "if (timerQueries.isSupported())",
    "pollAggregateWarmupFence()",
    "android.opengl.GLES30.glFenceSync(",
    "android.opengl.GLES30.glFlush()",
    "aggregateWarmupFence",
    "private void deleteAggregateWarmupFence(String operation)",
    "GlContext.checkGlError(android.opengl.GLES30.glGetError()",
    "costModel.recordAggregatePipelineDurationNanos(",

    "Result buildRealtime(",
    "scheduler.planMeasured(",
    "if (!decision.syntheticAllowed()) return result",
    "runMeasuredStages(",
    "long completedAtNanos = System.nanoTime()",
    "completedAtNanos >= presentationDeadlineNanos",
    "completedAtNanos - sourceTimestampNanos > maxSourceAgeNanos",
    "EngineDeadlineScheduler.Reason.DEADLINE_EXPIRED",
    "EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD",
    "EngineDeadlineScheduler.Reason.IDENTICAL_SOURCE_FRAMES",
    "coarseSearchRadius < 1",
    "refineSearchRadius < 1",
    "patchRadius < 1",
    "Flow search radii must be [1, 8] and patch radius [1, 2]",
    "flowRangeAtFullResolution = Math.max(1, maxBaseDisplacement)",
    "bidirectionalFlow.buildFromColor(frameA, frameB",
    "bidirectionalFlow.forwardFlowTextures()",
    "bidirectionalFlow.backwardFlowTextures()",
    "consistency.textureAt(0)",
    "consistency.reverseTextureAt(0)",
    "reconstruction.usesHalfFloatOutput()",
):
    if token not in PIPELINE:
        raise SystemExit(f"Frame-pipeline coordinator guard failed: missing {token!r}")

warm_start = PIPELINE.index("boolean calibratePairAndDiscardSynthetic(")
warm_end = PIPELINE.index("Result buildRealtime(", warm_start)
warm = PIPELINE[warm_start:warm_end]
if warm.index("pollCompletedTimingsAhead()") > warm.index("runMeasuredStages("):
    raise SystemExit("Calibration must reuse a completed-query poll before submitting the next source pair")
if "timerQueries.poll()" in warm or "pollAggregateWarmupFence()" in warm:
    raise SystemExit("Calibration must not poll the same query/fence set a second time")
if "runMeasuredStages(" not in warm or "syntheticOutputReady" in warm:
    raise SystemExit("Calibration must execute measured stages but must not publish synthetic output")
if "pollCompletedTimingsAhead()" not in PIPELINE[PIPELINE.index("boolean timingReady()"):warm_start]:
    raise SystemExit("Timing readiness must share the once-per-tick completion poll with calibration")
poll_start = PIPELINE.index("private void pollAggregateWarmupFence()")
poll_end = PIPELINE.index("boolean calibratePairAndDiscardSynthetic(", poll_start)
poller = PIPELINE[poll_start:poll_end]
if "glClientWaitSync(aggregateWarmupFence, 0, 0L)" not in poller:
    raise SystemExit("Aggregate warm-up fence must use a zero-timeout, non-blocking poll")
wait = poller.index("glClientWaitSync(aggregateWarmupFence, 0, 0L)")
wait_error = poller.index("GlContext.checkGlError(android.opengl.GLES30.glGetError()")
timeout_branch = poller.index("if (waitResult == android.opengl.GLES30.GL_TIMEOUT_EXPIRED)")
if not (wait < wait_error < timeout_branch):
    raise SystemExit("Aggregate fence poll must surface EGL loss before branching on a timeout or attempting deletion")
delete_start = PIPELINE.index("private void deleteAggregateWarmupFence(String operation)")
delete_end = PIPELINE.index("boolean calibratePairAndDiscardSynthetic(", delete_start)
delete_helper = PIPELINE[delete_start:delete_end]
if "glDeleteSync(fence)" not in delete_helper or "GlContext.checkGlError(android.opengl.GLES30.glGetError(), operation)" not in delete_helper:
    raise SystemExit("Aggregate fence deletion must check GL errors immediately after deleting the sync")
if "GL_TIMEOUT_EXPIRED" not in poller or "MAX_SAMPLE_NANOS" not in poller:
    raise SystemExit("Aggregate warm-up fence must reject a stalled calibration sample")
if "costModel.recordAggregatePipelineDurationNanos(" not in poller:
    raise SystemExit("Completed aggregate fence must feed the measured duration to the cost model")
close_start = PIPELINE.index("@Override public void close()")
close_end = PIPELINE.index("\n    }", close_start)
close_body = PIPELINE[close_start:close_end]
fence_delete = close_body.index("deleteAggregateWarmupFence(\"aggregate GPU warm-up fence cleanup\")")
fence_catch = close_body.index("catch (RuntimeException fenceCleanupFailure)", fence_delete)
resource_close = close_body.index("failure = closeOne(reconstruction, failure)", fence_catch)
if not (fence_delete < fence_catch < resource_close):
    raise SystemExit("Non-context fence cleanup errors must be recorded while remaining GPU owners are still closed")
if "failure = fenceCleanupFailure;" not in close_body or "context.isContextLost() || GlContext.isCurrentContextLost()" not in close_body:
    raise SystemExit("Fence cleanup must aggregate ordinary GL errors but abandon immediately on EGL loss")

live_start = PIPELINE.index("Result buildRealtime(")
live_end = PIPELINE.index("private int runMeasuredStages(", live_start)
live = PIPELINE[live_start:live_end]
ordered = (
    "pollCompletedTimingsForRealtime()",
    "costModel.estimate()",
    "scheduler.planMeasured(",
    "if (!decision.syntheticAllowed()) return result",
    "runMeasuredStages(",
)
positions = [live.index(token) for token in ordered]
if positions != sorted(positions):
    raise SystemExit("Realtime path must poll, estimate, gate, then submit GPU work")
for forbidden in ("glClientWaitSync(", "glFinish(", "glFenceSync("):
    if forbidden in live:
        raise SystemExit(f"Realtime generation must never block or fence-wait: {forbidden}")


run_start = live.index("int output = runMeasuredStages(")
completion_time = live.index("long completedAtNanos = System.nanoTime()", run_start)
deadline_check = live.index("completedAtNanos >= presentationDeadlineNanos", completion_time)
age_check = live.index("completedAtNanos - sourceTimestampNanos > maxSourceAgeNanos", deadline_check)
ready_publish = live.index("result.ready(output, reconstruction.usesHalfFloatOutput())", age_check)
if not (run_start < completion_time < deadline_check < age_check < ready_publish):
    raise SystemExit("Synthetic output must be withheld after a deadline miss or stale source frame")

if "if (frameA == frameB)" not in live or "EngineDeadlineScheduler.Reason.IDENTICAL_SOURCE_FRAMES" not in live:
    raise SystemExit("An identical input texture must take the explicit source-frame fallback path")
if live.index("if (frameA == frameB)") > live.index("costModel.estimate()"):
    raise SystemExit("Identical inputs must be rejected before cost planning and expensive GPU submission")
if live.index("if (frameA == frameB)") > live.index("runMeasuredStages("):
    raise SystemExit("Identical inputs must return before any flow/consistency/reconstruction pass")
if "if (frameA == frameB)" not in warm or "EngineDeadlineScheduler.Reason.IDENTICAL_SOURCE_FRAMES" not in warm:
    raise SystemExit("Warm-up must skip calibration when both frame handles are identical")
if warm.index("pollCompletedTimingsAhead()") > warm.index("if (frameA == frameB)") or warm.index("if (frameA == frameB)") > warm.index("runMeasuredStages("):
    raise SystemExit("Warm-up must harvest prior measurements, then skip duplicate source handles before GPU work")
ahead_start = PIPELINE.index("private int pollCompletedTimingsAhead()")
realtime_poll_start = PIPELINE.index("private int pollCompletedTimingsForRealtime()", ahead_start)
ahead = PIPELINE[ahead_start:realtime_poll_start]
realtime_poll_end = PIPELINE.index("boolean timingReady()", realtime_poll_start)
realtime_poll = PIPELINE[realtime_poll_start:realtime_poll_end]
for token in (
    "if (completionPollPending) return 0;",
    "completionPollPending = true;",
    "completedQueriesPendingRealtime = completed;",
    "if (!timerQueries.isSupported()) pollAggregateWarmupFence();",
):
    if token not in ahead:
        raise SystemExit(f"Pre-realtime completion poll contract is incomplete: {token}")
for token in (
    "if (!completionPollPending)",
    "completionPollPending = false;",
    "completedQueriesPendingRealtime = 0;",
    "return completed;",
):
    if token not in realtime_poll:
        raise SystemExit(f"Realtime completion poll reuse contract is incomplete: {token}")

stage_start = PIPELINE.index("private int runMeasuredStages(")
stage_end = PIPELINE.index("private static void validateFrameInputs(", stage_start)
stages = PIPELINE[stage_start:stage_end]
for token in (
    "bidirectionalFlow.buildFromColor(frameA, frameB",
    "consistency.buildMeasured(",
    "reconstruction.buildMeasured(",
    "context.mode != GlContext.SDR",
    "forwardFlowTextures()",
    "backwardFlowTextures()",
    "forwardFlowEncoding()",
    "backwardFlowEncoding()",
):
    if token not in stages:
        raise SystemExit(f"Measured stage chain is incomplete: missing {token!r}")
if not (stages.index("bidirectionalFlow.buildFromColor(") < stages.index("consistency.buildMeasured(")
        < stages.index("reconstruction.buildMeasured(")):
    raise SystemExit("GPU stages must execute flow -> consistency -> reconstruction")

for source, token in (
    (PAIR, "boolean usesTimerQueries(EngineGlesTimerQueryAdapter expected)"),
    (PAIR, "int[] forwardFlowTextures()"),
    (PAIR, "boolean usesMemoryPlan(EngineGpuFrameMemoryPlan expectedPlan)"),
    (PAIR, "int[] backwardFlowTextures()"),
    (CONSISTENCY, "boolean isConfiguredFor(EngineFlowPlan expectedPlan)"),
    (RECONSTRUCTION, "boolean isConfiguredFor(int expectedWidth, int expectedHeight, int expectedTileSize)"),
    (TIMER, "boolean usesCostModel(EngineGpuStageCostModel expectedModel)"),
    (TIMER, "int poll()"),
    (COSTS, "boolean ready()"),
    (SCHEDULER, "Decision planMeasured("),
):
    if token not in source:
        raise SystemExit(f"Coordinator contract accessor is missing: {token}")

for body, name in ((warm, "calibrationPairAndDiscardSynthetic"),
                   (live, "buildRealtime"), (stages, "runMeasuredStages")):
    for allocation in ("new int[", "new long[", "new float[", "new StringBuilder("):
        if allocation in body:
            raise SystemExit(f"Per-frame pipeline method allocates: {name} ({allocation})")

finish_start = PIPELINE.index("void finishTimingPollCycle()")
finish_end = PIPELINE.index("boolean timingReady()", finish_start)
finish = PIPELINE[finish_start:finish_end]
if "completionPollPending = false;" not in finish or "completedQueriesPendingRealtime = 0;" not in finish:
    raise SystemExit("End-of-tick cleanup must reset the pending poll marker and carried query count")

timing_start = PIPELINE.index("boolean timingReady()")
timing_end = PIPELINE.index("private void pollAggregateWarmupFence()", timing_start)
timing = PIPELINE[timing_start:timing_end]
if "pollCompletedTimingsAhead();" not in timing or "timerQueries.poll()" in timing:
    raise SystemExit("Readiness must delegate to the shared pre-realtime poll helper")
if "timerQueries.poll()" in live:
    raise SystemExit("Realtime must not poll again when the same frame already polled during readiness/calibration")

print("GPU frame-pipeline source checks passed: explicit non-presenting warm-up, deadline gate, safe resource identity, no duplicate same-tick timer/fence polls, ordered GPU stages and reusable buffers.")
