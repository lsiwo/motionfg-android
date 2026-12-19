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
        for (int multiplier : new int[] {2, 3, 4}) verifyExpiredEndpoint(multiplier);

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
                + ", input limiter=120 FPS; 2x/3x/4x expired endpoint, retry and recovery");
    }

    private static void verifyExpiredEndpoint(int multiplier) {
        FramePacer clock = new FramePacer(30);
        clock.setLowLatency(true);
        final long sourcePeriod = 33_333_333L;
        final long a = 5_000_000_000L;
        final long b = a + sourcePeriod;
        clock.submit(0, a);
        require(clock.advanceFree(a, multiplier), "initial genuine frame", multiplier);
        clock.presented();

        clock.submit(1, b);
        require(clock.advanceFree(b, multiplier), "first phase", multiplier);
        require(clock.target == 1 && !clock.holdFrame && clock.time > 0f && clock.time < 1f,
                "fresh pair must generate an intermediate", multiplier);
        clock.presented();

        // Force a slow display callback with no new capture waiting. The last
        // genuine endpoint is still useful even though its synthetic phases aren't.
        long late = b + sourcePeriod + 4_000_000L;
        require(clock.advanceFree(late, multiplier), "expired pair lost its genuine endpoint", multiplier);
        require(clock.target == 1 && clock.time == 1f && clock.holdFrame,
                "expired pair must send the original without blending", multiplier);
        require(clock.front == 0 && clock.hasActivePair() && clock.takeMissedOutputDeadlines() == 0,
                "failed submission must not consume the frame or count misses", multiplier);
        require(clock.advanceFree(late + 1_000_000L, multiplier) && clock.target == 1 && clock.holdFrame,
                "retry must still publish the genuine endpoint", multiplier);
        clock.presented();
        require(clock.front == 1 && !clock.hasWork()
                && clock.takeMissedOutputDeadlines() == multiplier - 2,
                "retire the pair and count only missed synthetic phases", multiplier);
        require(!clock.advanceFree(late + 2_000_000L, multiplier)
                && clock.takeMissedOutputDeadlines() == 0,
                "endpoint or misses were reported twice", multiplier);

        long c = late + 6_000_000L;
        clock.submit(2, c);
        require(clock.advanceFree(c, multiplier) && !clock.holdFrame && clock.target == 2
                && clock.time > 0f && clock.time < 1f,
                "next fresh pair must resume frame generation", multiplier);
        clock.presented();
    }

    private static void require(boolean ok, String label, int multiplier) {
        if (!ok) throw new AssertionError(multiplier + "x: " + label);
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
