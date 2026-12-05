package dev.lsiwo.motionfg;

import java.util.Random;

/** Exercises adaptive scheduling with irregular source cadence and delayed delivery. */
public final class AdaptiveFramePacerJitterTest {
    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args) {
        int[] targets = { 15, 24, 30, 45, 60, 90, 120, 144, 165, 180, 240 };
        int[] sources = { 8, 10, 12, 15, 20, 24, 30, 45, 60, 90, 120, 144, 165, 180, 240 };
        staleQueuedSourceSkipsMotion();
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
     * Use only local monotonic arrival age to reject a queued frame. The producer
     * timestamp may still be ahead in its own content-time domain and is not compared
     * against the app's local tick clock.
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
