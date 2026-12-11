#!/usr/bin/env python3
"""Source guards for asynchronous fence-latency feedback and motion-grid load shedding."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
CONTROLLER = (ROOT / "app/java/dev/lsiwo/motionfg/GpuBudgetController.java").read_text(encoding="utf-8")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/GenerationModePolicy.java").read_text(encoding="utf-8")

for token in (
    'renderFenceSubmittedNs',
    'long submittedNs = renderFenceSubmittedNs[index]',
    'System.nanoTime() - submittedNs',
    'completedFenceLatencyMs',
    'float takeRenderCompletionLatencyMs()',
    'boolean hasPendingRenderFences()',
    'glClientWaitSync(fence, 0, 0L)',
    'elapsedNs <= 500_000_000L',
    'int setAdaptiveTier(int nextTier)',
):
    if token not in VIDEO:
        raise SystemExit(f"GPU completion renderer guard failed: missing {token!r}")
for token in ('case 0: return 6', 'case 0: return 16',
              'profile == CaptureProfile.PERFORMANCE ? MOTION_FAST : MOTION_PRECISE'):
    if token not in POLICY:
        raise SystemExit(f"GPU completion generation-mode policy guard failed: missing {token!r}")

fence_start = VIDEO.index('private boolean pollRenderFence(int index, RenderPipelineProfiler profiler)')
fence_end = VIDEO.index('boolean renderAvailable()', fence_start)
fence_poll = VIDEO[fence_start:fence_end]
if 'glClientWaitSync(fence, 0, 0L)' not in fence_poll:
    raise SystemExit("Fence polling must be non-blocking (zero timeout)")
if 'glFinish(' in fence_poll:
    # Blocking completion is permitted only on exceptional fence statuses.
    if 'if (result == GL_WAIT_FAILED)' not in fence_poll or 'trustworthyCompletionSample = false;' not in fence_poll:
        raise SystemExit("Exceptional blocking completion must be excluded from adaptive samples")
    if 'else if (result != GL_ALREADY_SIGNALED && result != GL_CONDITION_SATISFIED)' not in fence_poll:
        raise SystemExit("Unexpected fence statuses must be handled explicitly")

if 'private final GpuBudgetController gpuBudget = new GpuBudgetController()' not in ENGINE:
    raise SystemExit("MotionEngine does not own the adaptive GPU budget controller")
if 'gpu.takeRenderCompletionLatencyMs()' not in ENGINE:
    raise SystemExit("MotionEngine is not consuming GPU fence-completion latency")
if 'AdaptiveBudgetPolicy.frameBudgetMs(effectiveTargetFps())' not in ENGINE:
    raise SystemExit("GPU fence poll cadence must follow the effective output-frame budget")
if 'Math.max(2L, Math.min(4L, budgetQuarterMs))' not in ENGINE:
    raise SystemExit("GPU fence polling must stay within the bounded 2–4 ms interval")
if 'handler.postDelayed(fencePoll, pollDelayMs)' not in ENGINE:
    raise SystemExit("Pending fences are not scheduled with the cadence-aware poll delay")

def expected_poll_delay(fps: int) -> int:
    frame_budget_ms = 1000.0 / max(15, min(240, fps))
    quarter_budget_ms = round(frame_budget_ms * 0.25)
    return max(2, min(4, quarter_budget_ms))

for fps, expected in ((30, 4), (60, 4), (120, 2), (240, 2)):
    if expected_poll_delay(fps) != expected:
        raise SystemExit(f"Unexpected fence poll cadence at {fps} FPS")

present_start = ENGINE.index('private boolean present(')
present_end = ENGINE.index('private void presentLatest()', present_start)
present = ENGINE[present_start:present_end]
if present.index('boolean swapped = swapWindow();') > present.index('gpu.frameDrawn(outputKind, pipelineProfiler);'):
    raise SystemExit("Direct-output completion fence must be inserted after eglSwapBuffers")
if present.index('if (!swapped) { pipelineProfiler.recordSwapFailure(); return false; }') > present.index('gpu.frameDrawn(outputKind, pipelineProfiler);'):
    raise SystemExit("Direct-output path must reject a failed swap before inserting a completion fence")
if present.count('gpu.frameDrawn(') != 1 or 'gpu.frameDrawn(staged)' in present:
    raise SystemExit("Direct/staged presentation must not timestamp a fence before swap")

staged_start = ENGINE.index('private void presentLatest()')
staged_end = ENGINE.index('private boolean markGpuBusy()', staged_start)
staged_present = ENGINE[staged_start:staged_end]
if staged_present.index('gpu.copyStage();') > staged_present.index('gpu.frameDrawn(outputKind, pipelineProfiler);'):
    raise SystemExit("Staged completion fence must include the presentation copy")
if staged_present.index('boolean swapped = swapWindow();') > staged_present.index('gpu.frameDrawn(outputKind, pipelineProfiler);'):
    raise SystemExit("Staged completion fence must be inserted after swap")
if staged_present.index('if (swapped)') > staged_present.index('gpu.frameDrawn(outputKind, pipelineProfiler);'):
    raise SystemExit("Staged path must insert a completion fence only after a successful swap")

if 'renderFenceSubmittedNs[i] = 0L;' not in VIDEO:
    raise SystemExit("Closing GL fences must also clear their submission timestamps")
if 'completedFenceLatencySamples = 0;' not in VIDEO:
    raise SystemExit("Closing the renderer must discard pending latency aggregates")
if 'gpu.setAdaptiveTier(combined)' not in ENGINE or 'Math.max(gpuBudget.tier(), thermalBudget.tier())' not in ENGINE:
    raise SystemExit("Combined GPU/thermal budget decisions are not applied to the motion grid")

configure_start = ENGINE.index("private void configureSource()")
configure_end = ENGINE.index("void setOutput(", configure_start)
configure = ENGINE[configure_start:configure_end]
if configure.index("gpu.setGeometry(candidate)") > configure.index('applyCombinedAdaptiveTier(true, "capture geometry configured")'):
    raise SystemExit("GPU/thermal baseline must be applied only after prepared motion grids exist")
if 'applyCombinedAdaptiveTier(true, "GPU pipeline created")' in ENGINE:
    raise SystemExit("Do not apply motion-grid tier before source geometry exists")
for token in ('append(",adaptiveTier=")', 'append(",preparedTiers=")',
              'append(",gpuBudget=")', 'append(",thermalBudget=")', 'append(",staged=")'):
    if token not in ENGINE:
        raise SystemExit(f"Adaptive runtime telemetry missing {token!r}")
if 'gpuBudget.resetToFloor(deviceFloor)' not in ENGINE or 'thermalBudget.resetToFloor(deviceFloor)' not in ENGINE:
    raise SystemExit("Explicit profile changes must reset adaptive controllers to the device-safe baseline")

for token in ('OVERLOAD_RATIO = 0.74f', 'RECOVERY_RATIO = 0.38f',
              'MIN_TIER_DWELL_MS = 1_800L', 'RECOVERY_HOLD_MS = 8_000L',
              'Float.isFinite(completionLatencyMs)', 'MAX_TIER = DeviceRenderBudget.TIER_EXTREME'):
    if token not in CONTROLLER:
        raise SystemExit(f"GPU budget controller guard failed: missing {token!r}")

if 'GL_TIME_ELAPSED_EXT' in VIDEO or 'glGetQueryObjectuiv(gpuTimer' in VIDEO:
    raise SystemExit("Do not use a truncated 32-bit timer-query result as GPU execution time")

print("GPU completion/adaptive source guard passed: zero-timeout fence polling, bounded completion latency, hysteretic density control, and no truncated timer-query reads.")

assert 'if (!renderAvailable()) throw new IllegalStateException' in VIDEO
assert 'renderFenceKinds[index] = -1;' in fence_poll
assert fence_poll.index('if (result == GL_TIMEOUT_EXPIRED) return false;') < fence_poll.index('profiler.recordFrameGpuCompletion(')
assert 'profiler.recordFrameGpuCompletion(renderFenceKinds[index], trustworthyCompletionSample);' in fence_poll
assert 'profiler.recordFrameGpuCompletion(outputKind, false);' in VIDEO
assert staged_present.index('if (!gpu.renderAvailable())') < staged_present.index('gpu.copyStage();')
assert 'gpu.frameDrawn(outputKind, pipelineProfiler);' in staged_present
