package dev.lsiwo.motionfg;

import java.util.Arrays;

/** Pure timestamp math shared by video-frame generation and audio muxing. */
final class VideoTimeline {
    private static final int MIN_FPS = 1;
    private static final int MAX_FPS = 480;
    private static final int FALLBACK_FPS = 30;

    private VideoTimeline() { }

    /**
     * Estimate the typical frame cadence from presentation timestamps. This deliberately
     * prefers measured samples over KEY_FRAME_RATE, which is only nominal for VFR media.
     */
    static int estimateFrameRate(long[] sampleTimesUs, int count, int metadataFps) {
        if (sampleTimesUs != null && count >= 2 && count <= sampleTimesUs.length) {
            long[] sorted = Arrays.copyOf(sampleTimesUs, count);
            Arrays.sort(sorted);
            long[] deltas = new long[count - 1];
            int used = 0;
            long previous = sorted[0];
            for (int i = 1; i < sorted.length; i++) {
                long current = sorted[i];
                long delta = current - previous;
                if (delta > 0) deltas[used++] = delta;
                previous = current;
            }
            if (used > 0) {
                Arrays.sort(deltas, 0, used);
                long median = deltas[used / 2];
                if (median > 0) {
                    long measured = Math.round(1_000_000.0 / (double) median);
                    return (int) Math.max(MIN_FPS, Math.min(MAX_FPS, measured));
                }
            }
        }
        if (metadataFps >= MIN_FPS && metadataFps <= MAX_FPS) return metadataFps;
        return FALLBACK_FPS;
    }

    /** Number of equal temporal segments which can be represented with distinct microsecond PTS. */
    static int interpolationSegments(long spanUs, int requestedFactor) {
        if (spanUs <= 0) return 0;
        int factor = Math.max(1, requestedFactor);
        return (int) Math.min((long) factor, spanUs);
    }

    /** Returns a strictly ordered subdivision point between two source timestamps. */
    static long interpolatePts(long startUs, long endUs, int step, int segments) {
        long span = endUs - startUs;
        if (span <= 0 || segments <= 0 || step < 0 || step > segments || span < segments) {
            throw new IllegalArgumentException("Invalid timestamp interpolation interval");
        }
        long whole = span / segments;
        long remainder = span % segments;
        return startUs + whole * step + (remainder * step) / segments;
    }

    /** Normalize video and audio samples against the same first displayed video frame. */
    static long relativePts(long sourcePtsUs, long originPtsUs) {
        long relative = sourcePtsUs - originPtsUs;
        if (relative < 0) throw new IllegalArgumentException("Sample precedes the export timeline origin");
        return relative;
    }

    /**
     * Calculate the exclusive end of the normalized clip. Track duration is useful only
     * when it leaves a plausible final-frame tail; broken container duration is ignored.
     */
    static long clipEndPts(long durationUs, long firstPtsUs, long lastPtsUs,
            long lastSpanUs, int fallbackFps) {
        if (firstPtsUs < 0 || lastPtsUs < firstPtsUs) {
            throw new IllegalArgumentException("Invalid source presentation timeline");
        }
        long relativeLast = lastPtsUs - firstPtsUs;
        long tail = lastSpanUs > 0 ? lastSpanUs : Math.max(1, 1_000_000L / Math.max(1, fallbackFps));
        if (durationUs > relativeLast) {
            long explicitTail = durationUs - relativeLast;
            long plausibilityLimit = tail > Long.MAX_VALUE / 3 ? Long.MAX_VALUE : tail * 3;
            if (explicitTail > 0 && explicitTail <= plausibilityLimit) tail = explicitTail;
        }
        if (relativeLast > Long.MAX_VALUE - tail) throw new IllegalArgumentException("Clip end timestamp overflow");
        return relativeLast + tail;
    }

    /** Convert normalized microsecond PTS to EGL nanoseconds without silent overflow. */
    static long toPresentationTimeNs(long ptsUs) {
        if (ptsUs < 0 || ptsUs > Long.MAX_VALUE / 1_000L) {
            throw new IllegalArgumentException("Presentation timestamp is outside EGL range");
        }
        return ptsUs * 1_000L;
    }
}
