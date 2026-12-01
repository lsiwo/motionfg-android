package dev.lsiwo.motionfg;

/**
 * Conservative temporal-history validity gate for the experimental 1.4.0 engine.
 * This class does not blend pixels. A GPU consumer must motion-compensate history
 * and apply per-pixel reliability/disocclusion rejection; raw whole-frame blending
 * with the returned weight is explicitly unsafe. The instance is render-thread
 * confined and reuses one Decision object per frame.
 */
final class EngineTemporalHistoryPolicy {
    static final long MAX_HISTORY_GAP_NANOS = 120_000_000L;
    static final float MAX_HISTORY_WEIGHT = 0.12f;
    static final float MAX_REUSABLE_MOTION_PIXELS = 32.0f;
    static final float SCENE_CUT_THRESHOLD = 0.35f;

    enum Reason {
        FIRST_FRAME, CAPTURE_SESSION_CHANGED, GEOMETRY_CHANGED, ROTATION_CHANGED,
        COLOR_SPACE_CHANGED, TIMESTAMP_DISCONTINUITY, GAP_TOO_LARGE, SCENE_CUT,
        MOTION_DISCONTINUITY, REUSE
    }

    static final class Decision {
        private boolean reuseHistory;
        private float maxHistoryWeight;
        private Reason reason;
        private long deltaNanos;
        boolean reuseHistory() { return reuseHistory; }
        float maxHistoryWeight() { return maxHistoryWeight; }
        Reason reason() { return reason; }
        long deltaNanos() { return deltaNanos; }
    }

    private final Decision decision = new Decision();
    private boolean hasAnchor;
    private long sessionId, timestampNanos;
    private int width, height, rotationDegrees, colorSpace;

    /** peakMotionPixels is a flow-derived full-resolution statistic; sceneChangeScore is [0,1]. */
    Decision evaluate(long currentSessionId, int currentWidth, int currentHeight,
            int currentRotationDegrees, int currentColorSpace, long currentTimestampNanos,
            float peakMotionPixels, float sceneChangeScore) {
        validate(currentWidth, currentHeight, currentRotationDegrees, currentColorSpace,
                currentTimestampNanos, peakMotionPixels, sceneChangeScore);

        Reason resetReason = null;
        long delta = 0L;
        if (!hasAnchor) resetReason = Reason.FIRST_FRAME;
        else if (currentSessionId != sessionId) resetReason = Reason.CAPTURE_SESSION_CHANGED;
        else if (currentWidth != width || currentHeight != height) resetReason = Reason.GEOMETRY_CHANGED;
        else if (currentRotationDegrees != rotationDegrees) resetReason = Reason.ROTATION_CHANGED;
        else if (currentColorSpace != colorSpace) resetReason = Reason.COLOR_SPACE_CHANGED;
        else if (currentTimestampNanos <= timestampNanos) resetReason = Reason.TIMESTAMP_DISCONTINUITY;
        else {
            delta = currentTimestampNanos - timestampNanos;
            if (delta > MAX_HISTORY_GAP_NANOS) resetReason = Reason.GAP_TOO_LARGE;
            else if (sceneChangeScore >= SCENE_CUT_THRESHOLD) resetReason = Reason.SCENE_CUT;
            else if (peakMotionPixels > MAX_REUSABLE_MOTION_PIXELS) {
                resetReason = Reason.MOTION_DISCONTINUITY;
            }
        }

        if (resetReason != null) {
            anchor(currentSessionId, currentWidth, currentHeight, currentRotationDegrees,
                    currentColorSpace, currentTimestampNanos);
            setDecision(false, 0.0f, resetReason, delta);
            return decision;
        }

        float motionFactor = 1.0f - peakMotionPixels / MAX_REUSABLE_MOTION_PIXELS;
        float sceneFactor = 1.0f - sceneChangeScore / SCENE_CUT_THRESHOLD;
        float weight = MAX_HISTORY_WEIGHT * motionFactor * sceneFactor * cadenceFactor(delta);
        weight = clamp(weight, 0.0f, MAX_HISTORY_WEIGHT);
        anchor(currentSessionId, currentWidth, currentHeight, currentRotationDegrees,
                currentColorSpace, currentTimestampNanos);
        setDecision(weight > 0.0f, weight, Reason.REUSE, delta);
        return decision;
    }

    void reset() {
        hasAnchor = false;
        setDecision(false, 0.0f, Reason.FIRST_FRAME, 0L);
    }

    private void anchor(long newSessionId, int newWidth, int newHeight,
            int newRotation, int newColorSpace, long newTimestamp) {
        hasAnchor = true;
        sessionId = newSessionId;
        width = newWidth;
        height = newHeight;
        rotationDegrees = newRotation;
        colorSpace = newColorSpace;
        timestampNanos = newTimestamp;
    }

    private void setDecision(boolean reuse, float weight, Reason reason, long delta) {
        decision.reuseHistory = reuse;
        decision.maxHistoryWeight = reuse ? weight : 0.0f;
        decision.reason = reason;
        decision.deltaNanos = delta;
    }

    private static float cadenceFactor(long deltaNanos) {
        final long nominalNanos = 33_333_333L;
        if (deltaNanos <= nominalNanos) return 1.0f;
        float excess = (deltaNanos - nominalNanos)
                / (float) (MAX_HISTORY_GAP_NANOS - nominalNanos);
        return clamp(1.0f - 0.35f * excess, 0.65f, 1.0f);
    }

    private static void validate(int width, int height, int rotationDegrees, int colorSpace,
            long timestampNanos, float peakMotionPixels, float sceneChangeScore) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid frame dimensions");
        if (rotationDegrees != 0 && rotationDegrees != 90
                && rotationDegrees != 180 && rotationDegrees != 270) {
            throw new IllegalArgumentException("Invalid frame rotation");
        }
        if (colorSpace < 0 || timestampNanos <= 0L) {
            throw new IllegalArgumentException("Invalid color space or timestamp");
        }
        if (!Float.isFinite(peakMotionPixels) || peakMotionPixels < 0.0f
                || peakMotionPixels > 64.0f || !Float.isFinite(sceneChangeScore)
                || sceneChangeScore < 0.0f || sceneChangeScore > 1.0f) {
            throw new IllegalArgumentException("Motion or scene-change metric is outside bounds");
        }
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
