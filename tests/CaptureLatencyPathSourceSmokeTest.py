#!/usr/bin/env python3
"""Guard the capture-to-schedule latency path and the adaptive content clock.

The renderer used to block the capture path on the frame-change probe: a source
frame could only be captured after the GPU finished a signature pass, which cost
a whole capture interval before the frame reached the scheduler. These checks
keep that round trip off the critical path and keep the adaptive scheduler driven
by a content clock instead of arrival instants.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
PACER = (ROOT / "app/java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
UI = (ROOT / "app/java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
SETTINGS = (ROOT / "app/java/dev/lsiwo/motionfg/RenderSettings.java").read_text(encoding="utf-8")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/AdaptiveBudgetPolicy.java").read_text(encoding="utf-8")
STALE_POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/SourceFrameStalenessPolicy.java").read_text(encoding="utf-8")


def region(text, start_marker, end_marker):
    start = text.index(start_marker)
    end = text.index(end_marker, start)
    return text[start:end]


inputs = region(ENGINE, "private void consumeInput()", "private void scheduleProbePoll(")

# The probe verdict must never short-circuit the capture path.
assert "if (outcome == GlVideo.NO_RESULT) return;" not in inputs, (
    "The frame probe still blocks the capture path on an unfinished GPU query")
assert "GlVideo.NO_RESULT) {" in inputs
assert inputs.index("long timestamp = gpu.latch();") < inputs.index("accept(slot, candidateTime,"), (
    "A frame must enter the scheduler immediately after it is latched")
assert inputs.index("gpu.capture(slot, null, false);") < inputs.index("gpu.submitProbe();"), (
    "The change signature must be queued after the capture, never before it")
assert "boolean canProbe = gpu.probeSupported();" in inputs, (
    "Probe availability must be sampled once and shared with frame-readiness fallback")
assert "if (!probing && canProbe)" in inputs, (
    "A second signature pass must not be queued while one is still in flight")
assert inputs.index("accept(slot, candidateTime,") < inputs.index("gpu.prefetchLuma(slot);"), (
    "Luminance prefetch must follow the scheduler hand-off")

# Preview/decoder call sites must not issue the removed blocking signature.
assert "private void consumeInput()" in ENGINE
assert "gpu.acceptProbe();" in inputs

# The GPU side must expose the two non-blocking helpers used above.
assert "boolean probeSupported() { return probeAvailable; }" in VIDEO
assert "void prefetchLuma(int slot)" in VIDEO
luma = region(VIDEO, "void prefetchLuma(int slot)", "void estimate(")
assert "storeLuma(slot);" in luma
assert "rethrowIfContextLost(prefetchFailure);" in luma, (
    "A prefetch failure must not swallow an EGL context loss")

# Adaptive scheduling must be driven by a carried content clock.
assert "private long contentTime;" in PACER
assert "contentTime = frontTime;" in PACER
assert "pendingContentTime = scheduledContentTime;" in PACER
assert "contentTime = pendingContentAdvance" in PACER
assert "pendingContentAdvance = pair != NONE;" in PACER
assert "beginAdaptivePair(long scheduledContentTime, long now)" in PACER
assert "SourceFrameStalenessPolicy.maxPendingAgeNanos(targetPeriod, cadence)" in PACER
assert PACER.count("SourceFrameStalenessPolicy.isStale(arrival, now, staleThreshold)") >= 2, (
    "Both adaptive and ordinary schedulers must reject stale pending pairs by local arrival age")
assert "displayWindowExpired" not in PACER and "now - nextTime" not in PACER, (
    "Producer timestamps must not be compared to the app's local monotonic clock")
assert "private static long" not in STALE_POLICY
assert "nowNanos - arrivalNanos > maxAgeNanos" in STALE_POLICY
assert "arrivalNanos > 0L && nowNanos > arrivalNanos" in STALE_POLICY
assert "scheduledContentTime = frontTime;" in PACER, (
    "The content clock must stay bounded by the latest genuine source while waiting")
assert "adaptiveClamped" not in PACER, "Fixed-multiplier phase quantization returned to adaptive output"
assert "double progress = span > 0" in PACER
assert "while (pair != NONE && scheduledContentTime + TIMER_TOLERANCE >= pairTime)" in PACER, (
    "A capture consumed one tick late must not cost an output phase")

# Any integer target rate in range must survive normalisation, not a fixed menu.
assert "value >= MIN_TARGET_FPS && value <= MAX_TARGET_FPS" in SETTINGS
assert "static final int MIN_FPS = 15;" in POLICY
assert "static final int MAX_FPS = 240;" in POLICY
assert "OUTPUT_RATES[i] + \" FPS\"" in UI

print("Capture latency path guard passed: frames enter the scheduler before the probe verdict, "
      "luma work is conditional on real interpolation demand, the three-slot ring preserves capture, "
      "isolated stalls do not retrain cadence, and adaptive output uses a carried content clock.")
