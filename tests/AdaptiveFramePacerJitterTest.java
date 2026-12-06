package dev.lsiwo.motionfg;

import java.util.Random;

/** Exercises adaptive scheduling with irregular source cadence and delayed delivery. */
public final class AdaptiveFramePacerJitterTest {
    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args) {
        int[] targets = { 15, 24, 30, 45, 60, 90, 120, 144, 165, 180, 240 };
        int[] sources = { 8, 10, 12, 15, 20, 24, 30, 45, 60, 90, 120, 144, 165, 180, 240 };
        sourceTimestampPastOutputDeadlineSkipsMotion();
        staleQueuedSourceSkipsMotion();
        irregularPairsUseSourceTimestamps();
        discontinuityPresentsRealFrame();
        int cases = 0;
        for (int target : targets) {
            for (int source : sources) {
                simulate(source, target, 0x4d464700L + source * 257L + target);
                cases++;
            }
        }
        System.out.println("Adaptive jitter test passed: " + cases
                + " input/target combinations, fixed output cadence, finite phases");
    }

    /**
     * A callback can be delivered immediately after its source timestamp has
     * already reached the display's current output deadline. No future motion
     * interval exists to reconstruct, so promote the genuine frame immediately.
     */
    private static void sourceTimestampPastOutputDeadlineSkipsMotion() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 60);
        pacer.setLowLatency(false);
        long start = 12_000_000_000L;
        long period = SECOND / 60L;
        submit(pacer, start, start);
        presentAt(pacer, start, "initial source");
        presentAt(pacer, start + period, "first held output");
        presentAt(pacer, start + 2L * period, "second held output");

        long frameBTime = start + 2L * period;
        int slotB = submit(pacer, frameBTime, frameBTime + 1_000_000L);
        if (!pacer.advanceFree(start + 5L * period, 4)) {
            throw new AssertionError("Late B output deadline was not serviced");
        }
        if (!pacer.holdFrame || pacer.startPair || pacer.target != slotB) {
            throw new AssertionError("Source timestamp older than two output periods must be promoted directly");
        }
        pacer.presented();
    }

    /**
     * Defend against clock/queue mismatches too: an old queued frame is not worth
     * an optical-flow pass even when its timestamp still appears slightly ahead.
     */
    private static void staleQueuedSourceSkipsMotion() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 60);
        pacer.setLowLatency(false);
        long start = 18_000_000_000L;
        long period = SECOND / 60L;
        submit(pacer, start, start);
        presentAt(pacer, start, "initial stale-queue source");
        presentAt(pacer, start + period, "held stale-queue source");

        long futureSource = start + 5L * period;
        int slotB = submit(pacer, futureSource, start);
        if (!pacer.advanceFree(start + 6L * period, 4)) {
            throw new AssertionError("Stale queued source deadline was not serviced");
        }
        if (!pacer.holdFrame || pacer.startPair || pacer.target != slotB) {
            throw new AssertionError("An over-age queued source must bypass motion estimation");
        }
        pacer.presented();
    }

    private static void irregularPairsUseSourceTimestamps() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 60);
        pacer.setLowLatency(false);
        long start = 24 * SECOND;
        long tick = SECOND / 60;
        long secondSource = start + 24_000_000L;
        long thirdSource = secondSource + 40_000_000L;
        submit(pacer, start, start);
        presentAt(pacer, start, "initial irregular source");
        int slotB = submit(pacer, secondSource, secondSource);
        presentAt(pacer, start + 2 * tick, "first pair anchor");
        assertPhase(pacer, start + 3 * tick, slotB, tick / 24_000_000.0);
        int slotC = submit(pacer, thirdSource, thirdSource);
        // The source clock is now at start + 2 * tick, between B and C.
        assertPhase(pacer, start + 4 * tick, slotC,
                (2 * tick - 24_000_000L) / 40_000_000.0);
    }

    private static void discontinuityPresentsRealFrame() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 60);
        pacer.setLowLatency(false);
        long start = 30 * SECOND;
        submit(pacer, start, start);
        presentAt(pacer, start, "initial discontinuity source");
        long next = start + 400_000_000L;
        int slot = submit(pacer, next, next);
        if (!pacer.advanceFree(next, 4)
                || !pacer.holdFrame || pacer.startPair || pacer.target != slot) {
            throw new AssertionError("Discontinuous source pair must show the real frame");
        }
        pacer.presented();
    }

    private static void assertPhase(FramePacer pacer, long deadline, int target,
                                    double expected) {
        if (!pacer.advanceFree(deadline, 4) || pacer.holdFrame || pacer.target != target
                || Math.abs(pacer.time - expected) > 1e-6) {
            throw new AssertionError("Expected phase " + expected + ", got " + pacer.time);
        }
        pacer.presented();
    }

    private static int submit(FramePacer pacer, long timestamp, long arrivalTime) {
        int slot = pacer.captureSlot(3);
        if (slot == FramePacer.NONE) throw new AssertionError("No free source slot");
        pacer.submit(slot, timestamp, arrivalTime);
        return slot;
    }

    private static void presentAt(FramePacer pacer, long timestamp, String label) {
        if (!pacer.advanceFree(timestamp, 4)) {
            throw new AssertionError("Output tick not scheduled: " + label);
        }
        pacer.presented();
    }

    private static void simulate(int sourceFps, int targetFps, long seed) {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, targetFps);
        pacer.setLowLatency(false);

        Random random = new Random(seed);
        long start = 8_000_000_000L;
        long sourceNominal = SECOND / sourceFps;
        long outputPeriod = SECOND / targetFps;
        long nextSource = start;
        long nextOutput = start;
        int sourceIndex = 0;
        int outputs = 0;
        int submitted = 0;
        int lastPairTarget = FramePacer.NONE;
        float lastPhase = 0f;
        long end = start + SECOND;

        while (nextOutput <= end) {
            // Model a producer with bounded +/- 12% cadence jitter. Delivery is
            // delayed until the next output tick, as can happen under CPU load.
            while (nextSource <= nextOutput) {
                if (pacer.accepts(nextSource)) {
                    int slot = pacer.captureSlot(3);
                    if (slot == FramePacer.NONE) {
                        throw new AssertionError("No source slot for " + sourceFps + "->" + targetFps);
                    }
                    pacer.submit(slot, nextSource, nextOutput);
                    sourceIndex++;
                    submitted++;
                }
                long jitter = Math.round((random.nextDouble() * 0.24 - 0.12) * sourceNominal);
                nextSource += Math.max(2_000_000L, sourceNominal + jitter);
            }

            if (!pacer.advanceFree(nextOutput, 4)) {
                throw new AssertionError("Target tick missed for " + sourceFps + "->" + targetFps
                        + " at output " + outputs);
            }
            if (!Float.isFinite(pacer.time) || pacer.time < 0f || pacer.time > 1f) {
                throw new AssertionError("Invalid phase for " + sourceFps + "->" + targetFps);
            }
            if (pacer.startPair) {
                lastPairTarget = pacer.target;
                lastPhase = pacer.time;
            } else if (!pacer.holdFrame && pacer.target == lastPairTarget) {
                if (pacer.time + 1.0e-5f < lastPhase) {
                    throw new AssertionError("Phase reversed for " + sourceFps + "->" + targetFps);
                }
                lastPhase = pacer.time;
            }
            pacer.presented();
            outputs++;
            nextOutput += outputPeriod;
        }

        int expected = targetFps + 1;
        if (outputs != expected) {
            throw new AssertionError("Output cadence drift for " + sourceFps + "->" + targetFps
                    + ": expected " + expected + ", got " + outputs);
        }
        if (submitted < 1) {
            throw new AssertionError("No source frames submitted for " + sourceFps + "->" + targetFps);
        }
    }
}
