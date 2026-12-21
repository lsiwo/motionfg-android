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
QUALITY = (ROOT / "app/java/dev/lsiwo/motionfg/EngineQualityPolicy.java").read_text(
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
    "if (!decision.syntheticAllowed()) { clearPreparedPair(); return result; }",
    "runMeasuredStages(",
    "long completedAtNanos = System.nanoTime()",
    "completedAtNanos >= presentationDeadlineNanos",
    "completedAtNanos - sourceTimestampNanos > maxSourceAgeNanos",
    "EngineDeadlineScheduler.Reason.DEADLINE_EXPIRED",
    "EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD",
    "EngineQualityPolicy.validate(quality)",
    "quality.coarseSearchRadius",
    "quality.refineSearchRadius",
    "quality.patchRadius",
    "quality.maxBaseDisplacement",
    "quality.alpha",
    "quality.beta",
    "quality.minimumConfidence",
    "flowRangeAtFullResolution = Math.max(1, quality.maxBaseDisplacement)",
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
if warm.index("timerQueries.poll()") > warm.index("runMeasuredStages("):
    raise SystemExit("Calibration must harvest completed queries before submitting the next source pair")
if "runMeasuredStages(" not in warm or "syntheticOutputReady" in warm:
    raise SystemExit("Calibration must execute measured stages but must not publish synthetic output")
if not (warm.index("timerQueries.poll()") < warm.index("if (!timerQueries.hasPendingSamples())")
        < warm.index("runMeasuredStages(")):
    raise SystemExit("Timer-query warm-up must defer a new full GPU pass while a prior sample is pending")
if "pollAggregateWarmupFence()" not in warm:
    raise SystemExit("Unsupported timer-query drivers must harvest an asynchronous warm-up fence")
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
    "timerQueries.poll()",
    "costModel.estimate()",
    "scheduler.planMeasured(",
    "if (!decision.syntheticAllowed()) { clearPreparedPair(); return result; }",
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

stage_start = PIPELINE.index("private int runMeasuredStages(")
stage_end = PIPELINE.index("private static void validateFrameInputs(", stage_start)
stages = PIPELINE[stage_start:stage_end]
for token in (
    "bidirectionalFlow.buildFromColor(frameA, frameB",
    "consistency.buildLevelZeroMeasured(",
    "reconstruction.buildMeasured(",
    "context.mode != GlContext.SDR",
    "forwardFlowTextures()",
    "backwardFlowTextures()",
    "forwardFlowEncoding()",
    "backwardFlowEncoding()",
):
    if token not in stages:
        raise SystemExit(f"Measured stage chain is incomplete: missing {token!r}")
if not (stages.index("bidirectionalFlow.buildFromColor(") < stages.index("consistency.buildLevelZeroMeasured(")
        < stages.index("reconstruction.buildMeasured(")):
    raise SystemExit("GPU stages must execute flow -> consistency -> reconstruction")

for source, token in (
    (QUALITY, "MAX_BASE_DISPLACEMENT = 64"),
    (QUALITY, '"native-max", 5, 16, MAX_BASE_DISPLACEMENT'),
    (QUALITY, "MAX_SEARCH_RADIUS, 4, MAX_PATCH_RADIUS"),
    (QUALITY, '"performance-bounded", 3, 32, 32, 4, 2, 1'),
    (QUALITY, "static Settings validate(Settings settings)"),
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

print("GPU frame-pipeline source checks passed: explicit non-presenting warm-up, measured-cost deadline gate before realtime passes, verified owner identity, flow/consistency/reconstruction order and reusable texture/result arrays.")


# Cached analysis must never be keyed by reusable texture names alone.
for token in (
    "frameIdA > 0L && frameIdB > 0L",
    "frameIdA != frameIdB && frameA != frameB",
    "preparedQuality == quality && preparedMode == context.mode",
    "preparedTextureA == frameA && preparedTextureB == frameB",
    "preparedFrameA == frameIdA && preparedFrameB == frameIdB",
    "clearPreparedPair();\n        if (!reuse)",
    "preparedQuality = quality;",
):
    assert token in stages, token
assert stages.index("clearPreparedPair();") < stages.index("bidirectionalFlow.buildFromColor(")
new_analysis = stages.split("if (!reuse) {", 1)[1].split("\n        }", 1)[0]
assert "consistency.buildLevelZeroMeasured(" in new_analysis
assert PIPELINE.count("consistency.buildLevelZeroMeasured(") == 1
assert "consistency.build(" not in PIPELINE
assert stages.index("reconstruction.buildMeasured(") < stages.index("preparedQuality = quality;")
assert "frameA, frameB, 0L, 0L, quality, phase" in live
assert "clearPreparedPair(); // calibration always measures the complete chain" in warm
assert "clearPreparedPair();" in close_body
video = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
assert "colors[prior], colors[slot], frameIds[prior], frameIds[slot]," in video
release = video.split("private void releaseSizeResources()", 1)[1].split("private void clearGlErrors()", 1)[0]
assert release.index("releaseExperimentalPipeline();") < release.index("sequence = 0;")
profile_rebuild = video.split("private boolean configureExperimentalPipeline()", 1)[1].split(
    "private void releaseExperimentalPipeline()", 1)[0]
assert profile_rebuild.index("releaseExperimentalPipeline();") < profile_rebuild.index(
    "EngineQualityPolicy.forProfile(processingProfile)") < profile_rebuild.index(
    "EngineGpuFramePipelineFactory.create(")
abandon = PIPELINE.split("void abandonContext()", 1)[1].split("@Override public void close()", 1)[0]
assert abandon.index("clearPreparedPair();") < abandon.index("consistency.abandonContext();")
print("Prepared pair source guard passed: live L0-only consistency, policy/context invalidation, full-cost admission and reuse.")

assert live.index("timerQueries.poll()") < live.index("long admissionNowNanos = Math.max(nowNanos, System.nanoTime());") < live.index("scheduler.planMeasured(")
assert "admissionNowNanos, presentationDeadlineNanos, sourceTimestampNanos, maxSourceAgeNanos," in live
assert "presentationDeadlineNanos - completedAtNanos < presentationReserveNanos" in live
assert "precedingGpuDebtBoundNanos < 0L" in SCHEDULER
assert "remaining -= precedingGpuDebtBoundNanos;" in SCHEDULER
assert "scheduler.planPreparedMeasured(" not in live

# Reduced admission remains limited to the isolated diagnostic.
assert "buildPreparedForDiagnostic(" not in video
diagnostic = PIPELINE.split("Result buildPreparedForDiagnostic(", 1)[1].split("boolean diagnosticPreparedTimersSupported()", 1)[0]
assert "!timerQueries.isSupported()" in diagnostic
assert "preparedFrameA != frameIdA || preparedFrameB != frameIdB" in diagnostic
assert "if (!decision.syntheticAllowed()) return result;" in diagnostic
assert "precedingGpuDebtBoundNanos" in diagnostic
for forbidden in ("glFinish(", "glClientWaitSync(", "glFenceSync("):
    assert forbidden not in diagnostic
probe = (ROOT / "app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineFullGpuProbe.java").read_text(encoding="utf-8")
for marker in ("prepared_budget_unsupported", "prepared_budget_timing_not_ready", "prepared_budget_parity_verified", "Unknown preceding queue debt admitted", "Wrong capture identity admitted"):
    assert marker in probe
