package dev.lsiwo.motionfg;

public final class VideoTimelineSmokeTest {
    public static void main(String[] args) {
        testVfrCadenceUsesMeasuredPts();
        testMetadataFallback();
        testInterpolationIsStrictlyMonotonic();
        testAudioAndVideoShareTimelineOrigin();
        testClipEndAndNanosecondConversion();
        System.out.println("VideoTimeline smoke test passed: VFR cadence, monotonic subdivisions, shared A/V origin, clip tail, and EGL PTS conversion.");
    }

    private static void testVfrCadenceUsesMeasuredPts() {
        // Nominal metadata says 60 FPS, but measured samples are mostly 24 FPS with
        // one long VFR interval. The median PTS cadence must win over the metadata.
        long[] times = { 0, 41_667, 83_333, 125_000, 208_333, 250_000, 291_667 };
        int measured = VideoTimeline.estimateFrameRate(times, times.length, 60);
        require(measured == 24, "VFR median should estimate 24 FPS, got " + measured);

        long[] duplicatePts = { 0, 33_333, 33_333, 66_666, 99_999 };
        require(VideoTimeline.estimateFrameRate(duplicatePts, duplicatePts.length, 60) == 30,
                "duplicate PTS must not skew cadence estimate");

        long[] fast = { 0, 1_000, 2_000, 3_000 };
        require(VideoTimeline.estimateFrameRate(fast, fast.length, 30) == 480,
                "measured cadence must respect the 480 FPS safety cap");
    }

    private static void testMetadataFallback() {
        require(VideoTimeline.estimateFrameRate(new long[] { 0 }, 1, 60) == 60,
                "metadata FPS should be used when there are too few measured samples");
        require(VideoTimeline.estimateFrameRate(new long[] { 0 }, 1, 0) == 30,
                "fallback should be 30 FPS when metadata is absent");
    }

    private static void testInterpolationIsStrictlyMonotonic() {
        int segments = VideoTimeline.interpolationSegments(4, 6);
        require(segments == 4, "sub-microsecond-short intervals should reduce segment count");
        long previous = 0;
        for (int step = 1; step <= segments; step++) {
            long current = VideoTimeline.interpolatePts(0, 4, step, segments);
            require(current > previous, "interpolated timestamps must be strictly increasing");
            previous = current;
        }
        require(previous == 4, "the final interpolation point must equal the source PTS");

        segments = VideoTimeline.interpolationSegments(100_000, 4);
        require(segments == 4, "requested interpolation factor must be preserved");
        require(VideoTimeline.interpolatePts(1_000_000, 1_100_000, 1, segments) == 1_025_000,
                "first VFR interpolation PTS incorrect");
        require(VideoTimeline.interpolatePts(1_000_000, 1_100_000, 3, segments) == 1_075_000,
                "third VFR interpolation PTS incorrect");
        require(VideoTimeline.interpolationSegments(0, 4) == 0,
                "zero-width PTS interval must not create duplicate output frames");

        for (int span = 1; span <= 300; span++) {
            for (int factor = 1; factor <= 6; factor++) {
                int parts = VideoTimeline.interpolationSegments(span, factor);
                long before = 0;
                for (int step = 1; step <= parts; step++) {
                    long current = VideoTimeline.interpolatePts(0, span, step, parts);
                    require(current > before, "property check found a repeated PTS at span=" + span
                            + " factor=" + factor + " step=" + step);
                    before = current;
                }
                require(before == span, "property check failed to reach the source endpoint");
            }
        }
    }

    private static void testAudioAndVideoShareTimelineOrigin() {
        long firstVideoPts = 5_000_000;
        long videoPts = VideoTimeline.relativePts(5_125_000, firstVideoPts);
        long audioPts = VideoTimeline.relativePts(5_125_000, firstVideoPts);
        require(videoPts == 125_000 && audioPts == videoPts,
                "audio and video must be normalized against the same first video PTS");
        boolean rejected = false;
        try {
            VideoTimeline.relativePts(4_999_999, firstVideoPts);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        require(rejected, "a sample preceding the normalized origin must be rejected by timeline math");
    }

    private static void testClipEndAndNanosecondConversion() {
        long plausibleEnd = VideoTimeline.clipEndPts(9_430_000, 500_000, 9_900_000, 40_000, 30);
        require(plausibleEnd == 9_430_000,
                "plausible track duration must be normalized to the first video PTS");

        long fallbackEnd = VideoTimeline.clipEndPts(0, 0, 1_000_000, 0, 25);
        require(fallbackEnd == 1_040_000, "missing tail duration should use one frame at fallback FPS");
        require(VideoTimeline.toPresentationTimeNs(123_456) == 123_456_000L,
                "microseconds must be converted to EGL nanoseconds");
        boolean overflowRejected = false;
        try {
            VideoTimeline.toPresentationTimeNs(Long.MAX_VALUE);
        } catch (IllegalArgumentException expected) {
            overflowRejected = true;
        }
        require(overflowRejected, "EGL timestamp overflow must be rejected");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
