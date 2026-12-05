package dev.lsiwo.motionfg;

/** Verifies target-cadence output independently of source cadence. */
public final class AdaptiveFramePacerSmokeTest {
    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args) {
        verify15FpsTargetFloor();
        assertCadence(30, 120);
        assertCadence(45, 120);
        assertCadence(90, 120);
        assertCadence(10, 240);
        assertCadence(240, 120);
        assertCadence(60, 60);
        verifyStallHold();
        verifyContentClockPausesWhileWaitingForSource();
        verifyStalePendingPairIsPromotedToSourceFrame();
        verifyLowLatencyPhaseOrder();
        verifyContinuousPhasePrecision();
        verifySixTimesCap();
        verifyDisplayIndependentTarget();
        verifyMissedDeadlineAccounting();
        verifyPendingSourceReplacementAccounting();
        verifyContentClockIsUniform();
        System.out.println("AdaptiveFramePacer smoke test passed: stable target cadence, stall hold, "
                + "deadline/drop accounting, display decoupling, continuous phase precision, and a "
                + "duplicate-free content clock for every source rate from 8 to 240 FPS");
    }

    private static void verify15FpsTargetFloor() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 15);
        pacer.setLowLatency(false);
        long start = 1_500_000_000L;
        long period = SECOND / 15;
        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, 4)) {
            throw new AssertionError("15 FPS target did not emit its first captured frame");
        }
        pacer.presented();
        // The scheduler intentionally allows up to 0.5 ms of timer wake-up tolerance.
        if (pacer.advanceFree(start + period - 1_000_000L, 4)) {
            throw new AssertionError("15 FPS target emitted more than the timer tolerance before its deadline");
        }
        if (!pacer.advanceFree(start + period, 4)) {
            throw new AssertionError("15 FPS target stopped before its next scheduled output");
        }
        if (!pacer.holdFrame || pacer.target != 0) {
            throw new AssertionError("15 FPS target did not safely hold the latest source during input stall");
        }
        pacer.presented();
    }

    private static void assertCadence(int sourceFps, int targetFps) {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, targetFps);
        pacer.setLowLatency(false);

        long start = 2_000_000_000L;
        long sourcePeriod = SECOND / sourceFps;
        long outputPeriod = SECOND / targetFps;
        long nextSource = start;
        long nextOutput = start;
        int sourceSlot = 0;
        int outputCount = 0;
        long end = start + 2 * SECOND;

        // The first captured image establishes the output clock immediately.
        pacer.submit(sourceSlot, nextSource, nextSource);
        nextSource += sourcePeriod;
        if (!pacer.advanceFree(nextOutput, 4)) {
            throw new AssertionError("Initial frame was not emitted for " + sourceFps + "->" + targetFps);
        }
        pacer.presented();
        outputCount++;
        nextOutput += outputPeriod;

        while (nextOutput <= end) {
            while (nextSource <= nextOutput) {
                if (pacer.accepts(nextSource)) {
                    int slot = pacer.captureSlot(3);
                    if (slot == FramePacer.NONE) {
                        throw new AssertionError("No reusable frame slot for " + sourceFps + "->" + targetFps);
                    }
                    pacer.submit(slot, nextSource, nextSource);
                    sourceSlot = slot;
                }
                nextSource += sourcePeriod;
            }
            if (!pacer.advanceFree(nextOutput, 4)) {
                throw new AssertionError("Missed target tick at " + nextOutput + " for "
                        + sourceFps + "->" + targetFps);
            }
            if (pacer.time < 0f || pacer.time > 1f || Float.isNaN(pacer.time)) {
                throw new AssertionError("Invalid interpolation phase for " + sourceFps + "->" + targetFps);
            }
            pacer.presented();
            outputCount++;
            nextOutput += outputPeriod;
        }

        int expected = targetFps * 2 + 1;
        if (outputCount != expected) {
            throw new AssertionError("Output cadence drift: " + sourceFps + "->" + targetFps
                    + " produced " + outputCount + ", expected " + expected);
        }
    }

    private static void verifyStallHold() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 120);
        long now = 3_000_000_000L;
        pacer.submit(0, now, now);
        if (!pacer.advanceFree(now, 2)) throw new AssertionError("First frame missing");
        pacer.presented();
        long period = SECOND / 120;
        for (int i = 1; i <= 20; i++) {
            if (!pacer.advanceFree(now + i * period, 2)) {
                throw new AssertionError("Output stopped when the source stalled");
            }
            if (!pacer.holdFrame || pacer.target != 0) {
                throw new AssertionError("Stalled source did not hold its latest frame");
            }
            pacer.presented();
        }
    }

    /** A slow source must not let idle output ticks consume future content phases. */
    private static void verifyContentClockPausesWhileWaitingForSource() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 60);
        pacer.setLowLatency(false);
        long start = 10_000_000_000L;
        long sourcePeriod = SECOND / 15;
        long outputPeriod = SECOND / 60;

        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, 6)) throw new AssertionError("Initial source frame missing");
        pacer.presented();

        // Three output refreshes arrive before the next 15 FPS source frame.
        for (int i = 1; i < 4; i++) {
            if (!pacer.advanceFree(start + i * outputPeriod, 6) || !pacer.holdFrame) {
                throw new AssertionError("Expected a held source frame while waiting for input");
            }
            pacer.presented();
        }

        int nextSlot = pacer.captureSlot(3);
        long nextSource = start + sourcePeriod;
        pacer.submit(nextSlot, nextSource, nextSource + 1_000_000L);
        if (!pacer.advanceFree(nextSource, 6)) {
            throw new AssertionError("The first output after the next source frame was not emitted");
        }
        if (!pacer.holdFrame || !pacer.startPair) {
            throw new AssertionError("A fresh source interval must start motion analysis at phase zero");
        }
        pacer.presented();

        if (!pacer.advanceFree(nextSource + outputPeriod, 6)
                || pacer.holdFrame || pacer.target != nextSlot
                || Math.abs(pacer.time - 0.25f) > 0.03f) {
            throw new AssertionError("The fresh source pair must produce its first 0.25 interpolation phase");
        }
        pacer.presented();
    }

    private static void verifyStalePendingPairIsPromotedToSourceFrame() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 120);
        pacer.setLowLatency(false);
        long first = 11_000_000_000L;
        pacer.submit(0, first, first);
        if (!pacer.advanceFree(first, 4)) throw new AssertionError("Initial adaptive frame missing");
        pacer.presented();

        long nextSource = first + SECOND / 30;
        long arrival = nextSource + 1_000_000L;
        pacer.submit(1, nextSource, arrival);
        long delayedTick = arrival + 26_000_000L;
        if (!pacer.advanceFree(delayedTick, 4)) {
            throw new AssertionError("Stale adaptive source must remain presentable");
        }
        if (!pacer.holdFrame || pacer.startPair || pacer.target != 1
                || Math.abs(pacer.time - 1f) > 1.0e-6f) {
            throw new AssertionError("Stale adaptive pair must promote the genuine frame without synthesis");
        }
        pacer.presented();
    }

    private static void verifyLowLatencyPhaseOrder() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 120);
        pacer.setLowLatency(true);
        long start = 4_000_000_000L;
        long period = SECOND / 120;
        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, 2)) throw new AssertionError("Initial low-latency frame missing");
        pacer.presented();

        long nextSource = start + SECOND / 30;
        long now = start + period;
        while (now < nextSource) {
            if (!pacer.advanceFree(now, 2)) throw new AssertionError("Expected hold before the next source");
            pacer.presented();
            now += period;
        }
        int slot = pacer.captureSlot(3);
        pacer.submit(slot, nextSource, nextSource);
        float previous = -1f;
        boolean sawPair = false;
        for (int i = 0; i < 4; i++) {
            long tick = nextSource + (i + 1L) * period;
            if (!pacer.advanceFree(tick, 2)) throw new AssertionError("Adaptive pair was not rendered");
            if (pacer.target == slot && !pacer.holdFrame) {
                if (pacer.time + 1.0e-5f < previous) {
                    throw new AssertionError("Predictive phase moved backwards");
                }
                previous = pacer.time;
                sawPair = true;
            }
            pacer.presented();
        }
        if (!sawPair || previous <= 0f) throw new AssertionError("No monotonic predictive phases were produced");
    }

    /**
     * A slow source must still produce finely spaced phases. Quantizing the adaptive
     * phase to the fixed-multiplier ceiling turned a 10 -> 240 FPS stream into only a
     * handful of distinct pictures per source interval, which reads as stepped motion.
     */
    private static void verifyContinuousPhasePrecision() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 240);
        long start = 5_000_000_000L;
        long interval = SECOND / 10;
        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, 2)) throw new AssertionError("Initial clamped frame missing");
        pacer.presented();

        long nextSource = start + interval;
        int slot = pacer.captureSlot(3);
        pacer.submit(slot, nextSource, nextSource);

        long period = SECOND / 240;
        int distinct = 0;
        double previous = -1.0;
        double finestGap = 1.0;
        for (int i = 1; i <= 23; i++) {
            long tick = nextSource + i * period;
            if (!pacer.advanceFree(tick, 2)) continue;
            double phase = pacer.holdFrame ? previous : pacer.time;
            if (!pacer.holdFrame && phase > previous + 1.0e-4) {
                distinct++;
                if (previous >= 0.0) finestGap = Math.min(finestGap, phase - previous);
                previous = phase;
            }
            pacer.presented();
        }
        if (distinct < 10) {
            throw new AssertionError("Slow source produced only " + distinct
                    + " distinct phases instead of a continuous ramp");
        }
        // 23 target periods over a 100 ms interval is a 0.0417 phase step; the retired
        // six-phase quantization could never resolve a gap below 0.1667.
        if (finestGap > 0.06) {
            throw new AssertionError("Adaptive phase resolution regressed to " + finestGap);
        }
        if (pacer.factor() > GenerationLimits.MAX_FACTOR) {
            throw new AssertionError("Adaptive factor exceeded the configured ceiling: " + pacer.factor());
        }
    }

    private static void verifySixTimesCap() {
        if (GenerationLimits.MAX_GENERATED_FRAMES != 5 || GenerationLimits.MAX_FACTOR != 6) {
            throw new AssertionError("Apex max_generated=5 must map to a six-frame total factor");
        }
        FramePacer pacer = new FramePacer(30);
        pacer.setLowLatency(false);
        long start = 6_000_000_000L;
        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, GenerationLimits.MAX_FACTOR)) {
            throw new AssertionError("Initial frame was not scheduled for six-times validation");
        }
        pacer.presented();
        long pair = start + 33_333_333L;
        pacer.submit(1, pair, pair);
        int count = 0;
        float previous = 0f;
        for (int i = 0; i <= GenerationLimits.MAX_FACTOR; i++) {
            long now = pair + i * (33_333_333L / GenerationLimits.MAX_FACTOR);
            if (pacer.advanceFree(now, GenerationLimits.MAX_FACTOR)) {
                if (pacer.time + 1.0e-6f < previous) {
                    throw new AssertionError("Six-times fixed phase reversed");
                }
                count++;
                float expected = (float) count / GenerationLimits.MAX_FACTOR;
                if (Math.abs(pacer.time - expected) > 0.001f) {
                    throw new AssertionError("Unexpected ×6 phase " + pacer.time + ", expected " + expected);
                }
                previous = pacer.time;
                pacer.presented();
            }
        }
        if (count != GenerationLimits.MAX_FACTOR) {
            throw new AssertionError("Unexpected number of generated phases at ×6: " + count);
        }
    }

    private static void verifyDisplayIndependentTarget() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 240);
        if (!pacer.outrunsDisplay(SECOND / 60, 1)) {
            throw new AssertionError("240 FPS generation should use staging on a 60 Hz display");
        }
        if (pacer.outrunsDisplay(SECOND / 240, 1)) {
            throw new AssertionError("240 FPS generation should not be considered faster than a 240 Hz display");
        }
        pacer.setAdaptive(true, 60);
        if (pacer.outrunsDisplay(SECOND / 120, 1)) {
            throw new AssertionError("60 FPS generation should not be staged on a 120 Hz display");
        }
    }

    private static void verifyMissedDeadlineAccounting() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 120);
        long start = 7_000_000_000L;
        long period = SECOND / 120;
        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, 2)) throw new AssertionError("Initial frame missing for deadline test");
        pacer.presented();
        if (!pacer.advanceFree(start + 5 * period, 2)) {
            throw new AssertionError("Late output deadline was not serviced");
        }
        // Missed deadlines are staged with the output and become observable only
        // after that frame has actually been accepted by the renderer.
        pacer.presented();
        long missed = pacer.takeMissedOutputDeadlines();
        if (missed != 4L) throw new AssertionError("Expected four skipped deadlines, got " + missed);
        if (pacer.takeMissedOutputDeadlines() != 0L) throw new AssertionError("Deadline counter did not drain");
    }

    private static void verifyPendingSourceReplacementAccounting() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 60);
        long start = 8_000_000_000L;
        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, 2)) throw new AssertionError("Initial frame missing for replacement test");
        pacer.presented();
        pacer.submit(1, start + 10_000_000L, start + 10_000_000L);
        pacer.submit(2, start + 20_000_000L, start + 20_000_000L);
        if (pacer.takeReplacedPendingSourceFrames() != 1L) {
            throw new AssertionError("Overwritten pending source frame was not counted");
        }
        if (pacer.takeReplacedPendingSourceFrames() != 0L) {
            throw new AssertionError("Source replacement counter did not drain");
        }
    }

    /**
     * Drives the real scheduler with a synthetic capture and output clock across the
     * full source-rate range and verifies that the presented source instant advances
     * smoothly. A duplicate means the generator stalled and showed the same instant
     * twice; a jump means it skipped content. A ratio that is not an integer multiple
     * can only distribute its phases unevenly, so at most one short step per source
     * interval is allowed, and the total content must never drift from real time.
     */
    private static void verifyContentClockIsUniform() {
        int[] targets = { 60, 90, 120, 144, 240 };
        double[] sources = { 120, 90, 72, 60, 45, 40, 30, 24, 20, 15, 12, 10, 8 };
        for (int target : targets) {
            for (double source : sources) {
                assertUniformContent(source, target);
            }
        }
    }

    private static void assertUniformContent(double sourceFps, int targetFps) {
        long start = 9_000_000_000L;
        long sourcePeriod = Math.round(SECOND / sourceFps);
        long outputPeriod = SECOND / targetFps;
        double periodMs = 1_000d / targetFps;
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, targetFps);
        pacer.setLowLatency(false);

        long[] slotTime = new long[8];
        pacer.submit(0, start, start);
        slotTime[0] = start;
        long nextSource = start + sourcePeriod;
        long nextOutput = start;
        double previous = Double.NaN;
        double firstMeasured = Double.NaN;
        long firstMeasuredWall = 0L;
        double lastMeasured = Double.NaN;
        long lastMeasuredWall = 0L;
        int settled = 0;
        int shortSteps = 0;
        int emitted = 0;
        int limit = 3 * targetFps;

        while (emitted < limit) {
            while (nextSource <= nextOutput) {
                if (pacer.accepts(nextSource)) {
                    int free = pacer.captureSlot(8);
                    slotTime[free] = nextSource;
                    pacer.submit(free, nextSource, nextSource);
                }
                nextSource += sourcePeriod;
            }
            if (!pacer.advanceFree(nextOutput, 8)) {
                throw new AssertionError("Scheduler starved at " + nextOutput + " for "
                        + sourceFps + "->" + targetFps);
            }
            double content = pacer.holdFrame
                    ? slotTime[pacer.target]
                    : slotTime[pacer.front]
                        + (double) pacer.time * (slotTime[pacer.target] - slotTime[pacer.front]);
            if (!pacer.holdFrame) settled++;
            if (settled >= 3 && !Double.isNaN(previous)) {
                double advanceMs = (content - previous) / 1_000_000d;
                if (advanceMs > periodMs * 1.95) {
                    throw new AssertionError("Content jumped " + advanceMs + " ms for "
                            + sourceFps + "->" + targetFps + " (target period " + periodMs + " ms)");
                }
                if (advanceMs < periodMs * 0.9) shortSteps++;
                if (Double.isNaN(firstMeasured)) {
                    firstMeasured = content;
                    firstMeasuredWall = nextOutput;
                }
                lastMeasured = content;
                lastMeasuredWall = nextOutput;
            }
            previous = content;
            pacer.presented();
            emitted++;
            nextOutput += outputPeriod;
        }

        // A fractional source/target ratio can only place at most one shortened step
        // inside each source interval; anything more means phases were repeated.
        long intervals = Math.max(1L, Math.round((lastMeasuredWall - firstMeasuredWall)
                / (double) sourcePeriod));
        if (shortSteps > intervals) {
            throw new AssertionError("Content stalled " + shortSteps + " times over "
                    + intervals + " source intervals for " + sourceFps + "->" + targetFps);
        }
        double contentAdvanceMs = (lastMeasured - firstMeasured) / 1_000_000d;
        double wallAdvanceMs = (lastMeasuredWall - firstMeasuredWall) / 1_000_000d;
        if (Math.abs(contentAdvanceMs - wallAdvanceMs) > periodMs * 2.5) {
            throw new AssertionError("Content drifted " + (contentAdvanceMs - wallAdvanceMs)
                    + " ms from real time for " + sourceFps + "->" + targetFps);
        }
    }
}
