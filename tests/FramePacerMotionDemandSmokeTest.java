package dev.lsiwo.motionfg;

/** Regression checks that expensive motion/luma work is submitted only for real interpolation phases. */
public final class FramePacerMotionDemandSmokeTest {
    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args) {
        adaptiveUpsamplingNeedsMotion();
        matchedCadenceDoesNotNeedMotion();
        oneTimesPlaybackDoesNotNeedMotion();
        discontinuityDoesNotPrefetchMotion();
        heldFrontUsesActualPairForMotion();
        fixedPairUsesActualTargetForMotion();
        System.out.println("Frame pacer motion-demand smoke test passed: only interpolated source pairs build luma.");
    }

    private static void adaptiveUpsamplingNeedsMotion() {
        FramePacer pacer = new FramePacer(60);
        pacer.setAdaptive(true, 120);
        long first = SECOND;
        pacer.submit(0, first);
        check(pacer.advanceFree(first, 1), "first adaptive source frame should be promoted");
        pacer.presented();
        long second = first + SECOND / 60;
        pacer.submit(1, second);
        check(pacer.needsMotionAnalysis(1),
                "60 FPS source upsampled to 120 FPS must estimate motion");
    }

    private static void matchedCadenceDoesNotNeedMotion() {
        FramePacer pacer = new FramePacer(60);
        pacer.setAdaptive(true, 60);
        long first = SECOND;
        pacer.submit(0, first);
        check(pacer.advanceFree(first, 1), "first matched-cadence source frame should be promoted");
        pacer.presented();
        pacer.submit(1, first + SECOND / 60);
        check(!pacer.needsMotionAnalysis(1),
                "60 FPS source already meeting a 60 FPS target must skip luma generation");
    }

    private static void oneTimesPlaybackDoesNotNeedMotion() {
        FramePacer pacer = new FramePacer(60);
        pacer.submit(0, SECOND);
        check(pacer.advanceFree(SECOND, 1), "first 1x source frame should be promoted");
        pacer.presented();
        pacer.submit(1, SECOND + SECOND / 60);
        check(!pacer.needsMotionAnalysis(1), "1x playback must not build luma pyramids");
        check(pacer.needsMotionAnalysis(2), "explicit 2x reconstruction must request motion analysis");
    }

    private static void discontinuityDoesNotPrefetchMotion() {
        FramePacer pacer = new FramePacer(60);
        pacer.setAdaptive(true, 120);
        long first = SECOND;
        pacer.submit(0, first);
        check(pacer.advanceFree(first, 1), "first discontinuity-test frame should be promoted");
        pacer.presented();

        long second = first + SECOND / 60;
        pacer.submit(1, second); // establishes the normal 60 FPS cadence
        check(pacer.advanceFree(first + SECOND / 120, 1), "normal source pair should produce a phase");
        pacer.presented();
        check(pacer.advanceFree(first + SECOND / 60, 1), "normal source pair should advance its content clock");
        pacer.presented();

        pacer.submit(2, second + SECOND / 5); // one isolated 200 ms hitch
        check(!pacer.needsMotionAnalysis(1),
                "one long capture gap must not retrain cadence or trigger motion prefetch");
    }

    private static void heldFrontUsesActualPairForMotion() {
        FramePacer pacer = new FramePacer(30);
        pacer.setAdaptive(true, 60);
        long first = SECOND;
        long period = SECOND / 60;
        pacer.submit(0, first);
        check(pacer.advanceFree(first, 4), "initial frame");
        check(pacer.motionPairTarget() == FramePacer.NONE, "initial genuine frame has no motion pair");
        pacer.presented();
        check(pacer.advanceFree(first + period, 4), "held source before next capture");
        pacer.presented();

        long second = first + 2 * period;
        pacer.submit(1, second);
        check(pacer.advanceFree(second, 4), "new adaptive pair");
        check(pacer.startPair && pacer.holdFrame && pacer.target == pacer.front,
                "phase-zero output is the front capture");
        check(pacer.motionPairTarget() == 1 && pacer.motionPairTarget() != pacer.front,
                "motion uses the actual second endpoint even while output holds the first");
        pacer.presented();
        check(pacer.motionPairTarget() == FramePacer.NONE, "no duplicate pair preparation after commit");
        check(pacer.advanceFree(second + period, 4) && !pacer.holdFrame && pacer.target == 1,
                "next phase reconstructs against the prepared second endpoint");
        pacer.presented();
        pacer.reset();
        check(pacer.motionPairTarget() == FramePacer.NONE, "reset invalidates the pair target");
    }

    private static void fixedPairUsesActualTargetForMotion() {
        FramePacer pacer = new FramePacer(30);
        long first = SECOND;
        pacer.submit(0, first);
        check(pacer.advanceFree(first, 2), "initial fixed frame");
        check(pacer.motionPairTarget() == FramePacer.NONE, "no motion for initial fixed frame");
        pacer.presented();
        long second = first + SECOND / 30;
        pacer.submit(1, second);
        check(pacer.advanceFree(second, 2), "fixed pair");
        check(pacer.motionPairTarget() == pacer.target && pacer.target == 1,
                "fixed phase uses the unchanged second endpoint");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
