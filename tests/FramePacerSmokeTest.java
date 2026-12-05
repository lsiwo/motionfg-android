package dev.lsiwo.motionfg;

/** Small host-side smoke test for the pure Java frame scheduler. */
public final class FramePacerSmokeTest {
    public static void main(String[] args) {
        FramePacer pacer = new FramePacer(30);
        pacer.setLowLatency(false);
        final long displayPeriod = 8_333_333L; // timer cadence used by the smoke test
        final long firstFrame = 1_000_000_000L;

        pacer.submit(0, firstFrame);
        if (!pacer.advanceFree(firstFrame, 4)) {
            throw new AssertionError("The initial source frame was not scheduled");
        }
        pacer.presented();

        pacer.submit(1, firstFrame + 33_333_333L);
        int presented = 0;
        for (int tick = 0; tick <= 6; tick++) {
            long now = firstFrame + 33_333_333L + tick * displayPeriod;
            if (pacer.advanceFree(now, 4)) {
                presented++;
                pacer.presented();
            }
        }
        if (presented < 2 || presented > 4) {
            throw new AssertionError("Unexpected output cadence: " + presented);
        }

        pacer.reset();
        pacer.setLowLatency(true);
        pacer.submit(0, firstFrame + 100_000_000L);
        if (!pacer.advanceFree(firstFrame + 100_000_000L, 2)) {
            throw new AssertionError("Low-latency mode did not schedule its first frame");
        }
        pacer.presented();

        verifyQueuedInputDoesNotBusySpin();
        verifyStalePendingPairFallsBackToSourceFrame();

        pacer.reset();
        pacer.setLimit(120);
        long highRateFrame = firstFrame + 500_000_000L;
        if (!pacer.accepts(highRateFrame)) {
            throw new AssertionError("120 FPS mode rejected its first source frame");
        }
        pacer.submit(0, highRateFrame);
        if (pacer.accepts(highRateFrame + 4_000_000L)) {
            throw new AssertionError("120 FPS limiter accepted a frame too early");
        }
        if (!pacer.accepts(highRateFrame + 8_333_333L)) {
            throw new AssertionError("120 FPS limiter rejected the next scheduled frame");
        }
        System.out.println("FramePacer smoke test passed; generated phases=" + presented
                + ", input limiter=120 FPS");
    }

    private static void verifyStalePendingPairFallsBackToSourceFrame() {
        FramePacer pacer = new FramePacer(30);
        pacer.setLowLatency(false);
        long first = 3_000_000_000L;
        pacer.submit(0, first, first);
        if (!pacer.advanceFree(first, 4)) throw new AssertionError("Initial source frame missing");
        pacer.presented();

        long nextSource = first + 33_333_333L;
        long arrival = nextSource + 1_000_000L;
        pacer.submit(1, nextSource, arrival);
        long delayedTick = arrival + 26_000_000L;
        if (!pacer.advanceFree(delayedTick, 4)) {
            throw new AssertionError("Delayed source must still be presented as a genuine frame");
        }
        if (pacer.startPair || pacer.factor() != 1 || pacer.target != 1
                || Math.abs(pacer.time - 1f) > 1.0e-6f) {
            throw new AssertionError("Stale pending pair must bypass motion estimation and use the real source frame");
        }
        pacer.presented();
    }

    private static void verifyQueuedInputDoesNotBusySpin() {
        FramePacer pacer = new FramePacer(30);
        pacer.setLowLatency(false);
        long start = 2_000_000_000L;
        pacer.submit(0, start, start);
        if (!pacer.advanceFree(start, 4)) throw new AssertionError("First fixed frame missing");
        pacer.presented();
        long source2 = start + 33_333_333L;
        pacer.submit(1, source2, source2);
        if (!pacer.advanceFree(source2, 4)) throw new AssertionError("First pair phase missing");
        pacer.presented();
        long source3 = source2 + 2_000_000L;
        pacer.submit(2, source3, source3);
        long due = pacer.nextFreePhase(source3);
        if (due <= source3) {
            throw new AssertionError("Queued input caused an immediate timer spin instead of waiting for the next phase");
        }

        FramePacer lowLatency = new FramePacer(30);
        lowLatency.setLowLatency(true);
        lowLatency.submit(0, start, start);
        if (!lowLatency.advanceFree(start, 4)) throw new AssertionError("Low-latency first frame missing");
        lowLatency.presented();
        lowLatency.submit(1, source2, source2);
        if (!lowLatency.advanceFree(source2, 4)) throw new AssertionError("Low-latency pair phase missing");
        lowLatency.presented();
        lowLatency.submit(2, source3, source3);
        if (lowLatency.nextFreePhase(source3) != source3) {
            throw new AssertionError("Low-latency mode should immediately process the newest input");
        }
    }
}
