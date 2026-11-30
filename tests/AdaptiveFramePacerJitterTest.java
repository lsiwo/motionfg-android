package dev.lsiwo.motionfg;

import java.util.Random;

/** Exercises adaptive scheduling with irregular source cadence and delayed delivery. */
public final class AdaptiveFramePacerJitterTest {
    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args) {
        int[] targets = { 15, 24, 30, 45, 60, 90, 120, 144, 165, 180, 240 };
        int[] sources = { 8, 10, 12, 15, 20, 24, 30, 45, 60, 90, 120, 144, 165, 180, 240 };
        lateSourceArrivalDoesNotRestartAtPhaseZero();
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
     * A source callback can arrive just after the output deadline even though the
     * source timestamp belongs to that interval. Holding the front frame must not
     * freeze content time; otherwise the next interval restarts at phase zero.
     */
    private static void lateSourceArrivalDoesNotRestartAtPhaseZero() {
        FramePacer pacer = new FramePacer(0);
        pacer.setAdaptive(true, 60);
        pacer.setLowLatency(false);

        long start = 12_000_000_000L;
        long period = SECOND / 60L;

        submit(pacer, start, start);
        presentAt(pacer, start, "initial source");
        presentAt(pacer, start + period, "first held output");
        presentAt(pacer, start + 2L * period, "second held output");

        // B is submitted immediately after the t=2P output callback, but its
        // SurfaceTexture timestamp still belongs to t=2P.
        long frameBTime = start + 2L * period;
        int slotB = submit(pacer, frameBTime, frameBTime + 1_000_000L);
        if (!pacer.advanceFree(start + 3L * period, 4)) {
            throw new AssertionError("Late B output deadline was not serviced");
        }
        if (!pacer.holdFrame || pacer.startPair || pacer.target != slotB) {
            throw new AssertionError("Late B was not promoted as a genuine current frame");
        }
        pacer.presented();

        // Let B remain the latest genuine frame while C arrives just after its deadline.
        presentAt(pacer, start + 4L * period, "held B while waiting for C");
        long frameCTime = start + 4L * period;
        int slotC = submit(pacer, frameCTime, frameCTime + 1_000_000L);

        if (!pacer.advanceFree(start + 5L * period, 4)) {
            throw new AssertionError("Late C output deadline was not serviced");
        }
        if (!pacer.holdFrame || pacer.startPair || pacer.target != slotC) {
            throw new AssertionError("Late C triggered stale motion analysis instead of direct promotion");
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
