package dev.lsiwo.motionfg;

/** Deterministic tests for conservative temporal-history admission. */
final class EngineTemporalHistoryPolicyTest {
    private static final long SESSION = 7L, START = 1_000_000_000L;
    private static final int WIDTH = 1920, HEIGHT = 1080, ROTATION = 0, COLOR = 1;

    public static void main(String[] args) {
        firstFrameMustReset();
        stableCadenceMayReuseOnlyBoundedWeight();
        motionAndCadenceMustReduceWeight();
        metadataChangesMustReset();
        timestampsAndSceneDiscontinuitiesMustReset();
        explicitResetAndInvalidInputsMustWork();
        System.out.println("EngineTemporalHistoryPolicy tests passed.");
    }

    private static void firstFrameMustReset() {
        EngineTemporalHistoryPolicy policy = new EngineTemporalHistoryPolicy();
        EngineTemporalHistoryPolicy.Decision d = eval(policy, SESSION, WIDTH, HEIGHT,
                ROTATION, COLOR, START, 0.0f, 0.0f);
        check(!d.reuseHistory() && d.maxHistoryWeight() == 0.0f
                && d.reason() == EngineTemporalHistoryPolicy.Reason.FIRST_FRAME,
                "first frame must not reuse nonexistent history");
    }

    private static void stableCadenceMayReuseOnlyBoundedWeight() {
        EngineTemporalHistoryPolicy policy = anchored();
        EngineTemporalHistoryPolicy.Decision d = eval(policy, SESSION, WIDTH, HEIGHT,
                ROTATION, COLOR, START + 16_666_667L, 0.0f, 0.0f);
        check(d.reuseHistory() && d.reason() == EngineTemporalHistoryPolicy.Reason.REUSE,
                "stable next frame should admit history");
        check(d.maxHistoryWeight() > 0.0f
                && d.maxHistoryWeight() <= EngineTemporalHistoryPolicy.MAX_HISTORY_WEIGHT,
                "history weight must remain within its strict cap");
    }

    private static void motionAndCadenceMustReduceWeight() {
        float lowMotion = eval(anchored(), SESSION, WIDTH, HEIGHT, ROTATION, COLOR,
                START + 33_333_333L, 0.0f, 0.0f).maxHistoryWeight();
        float moving = eval(anchored(), SESSION, WIDTH, HEIGHT, ROTATION, COLOR,
                START + 33_333_333L, 16.0f, 0.0f).maxHistoryWeight();
        float regular = eval(anchored(), SESSION, WIDTH, HEIGHT, ROTATION, COLOR,
                START + 33_333_333L, 0.0f, 0.0f).maxHistoryWeight();
        float delayed = eval(anchored(), SESSION, WIDTH, HEIGHT, ROTATION, COLOR,
                START + 100_000_000L, 0.0f, 0.0f).maxHistoryWeight();
        check(moving < lowMotion, "more motion must reduce history weight");
        check(delayed < regular, "longer cadence gap must reduce history weight");
    }

    private static void metadataChangesMustReset() {
        assertReset(SESSION + 1, WIDTH, HEIGHT, ROTATION, COLOR, START + 1,
                0.0f, 0.0f, EngineTemporalHistoryPolicy.Reason.CAPTURE_SESSION_CHANGED);
        assertReset(SESSION, WIDTH / 2, HEIGHT, ROTATION, COLOR, START + 1,
                0.0f, 0.0f, EngineTemporalHistoryPolicy.Reason.GEOMETRY_CHANGED);
        assertReset(SESSION, WIDTH, HEIGHT, 90, COLOR, START + 1,
                0.0f, 0.0f, EngineTemporalHistoryPolicy.Reason.ROTATION_CHANGED);
        assertReset(SESSION, WIDTH, HEIGHT, ROTATION, COLOR + 1, START + 1,
                0.0f, 0.0f, EngineTemporalHistoryPolicy.Reason.COLOR_SPACE_CHANGED);
    }

    private static void timestampsAndSceneDiscontinuitiesMustReset() {
        assertReset(SESSION, WIDTH, HEIGHT, ROTATION, COLOR, START,
                0.0f, 0.0f, EngineTemporalHistoryPolicy.Reason.TIMESTAMP_DISCONTINUITY);
        assertReset(SESSION, WIDTH, HEIGHT, ROTATION, COLOR,
                START + EngineTemporalHistoryPolicy.MAX_HISTORY_GAP_NANOS + 1L,
                0.0f, 0.0f, EngineTemporalHistoryPolicy.Reason.GAP_TOO_LARGE);
        assertReset(SESSION, WIDTH, HEIGHT, ROTATION, COLOR, START + 16_000_000L,
                0.0f, EngineTemporalHistoryPolicy.SCENE_CUT_THRESHOLD,
                EngineTemporalHistoryPolicy.Reason.SCENE_CUT);
        assertReset(SESSION, WIDTH, HEIGHT, ROTATION, COLOR, START + 16_000_000L,
                EngineTemporalHistoryPolicy.MAX_REUSABLE_MOTION_PIXELS + 0.1f, 0.0f,
                EngineTemporalHistoryPolicy.Reason.MOTION_DISCONTINUITY);
    }

    private static void explicitResetAndInvalidInputsMustWork() {
        EngineTemporalHistoryPolicy policy = anchored();
        policy.reset();
        EngineTemporalHistoryPolicy.Decision d = eval(policy, SESSION, WIDTH, HEIGHT,
                ROTATION, COLOR, START + 20_000_000L, 0.0f, 0.0f);
        check(!d.reuseHistory() && d.reason() == EngineTemporalHistoryPolicy.Reason.FIRST_FRAME,
                "explicit reset must clear the anchor");
        expectFailure(() -> eval(policy, SESSION, 0, HEIGHT, ROTATION, COLOR, START, 0.0f, 0.0f));
        expectFailure(() -> eval(policy, SESSION, WIDTH, HEIGHT, 45, COLOR, START, 0.0f, 0.0f));
        expectFailure(() -> eval(policy, SESSION, WIDTH, HEIGHT, ROTATION, COLOR, 0L, 0.0f, 0.0f));
        expectFailure(() -> eval(policy, SESSION, WIDTH, HEIGHT, ROTATION, COLOR, START,
                Float.NaN, 0.0f));
        expectFailure(() -> eval(policy, SESSION, WIDTH, HEIGHT, ROTATION, COLOR, START,
                0.0f, 1.1f));
    }

    private static EngineTemporalHistoryPolicy anchored() {
        EngineTemporalHistoryPolicy p = new EngineTemporalHistoryPolicy();
        eval(p, SESSION, WIDTH, HEIGHT, ROTATION, COLOR, START, 0.0f, 0.0f);
        return p;
    }

    private static void assertReset(long session, int width, int height, int rotation,
            int color, long timestamp, float motion, float scene,
            EngineTemporalHistoryPolicy.Reason reason) {
        EngineTemporalHistoryPolicy.Decision d = eval(anchored(), session, width, height,
                rotation, color, timestamp, motion, scene);
        check(!d.reuseHistory() && d.maxHistoryWeight() == 0.0f && d.reason() == reason,
                "discontinuity must disable history with the expected reason");
    }

    private static EngineTemporalHistoryPolicy.Decision eval(EngineTemporalHistoryPolicy p,
            long session, int width, int height, int rotation, int color, long timestamp,
            float motion, float scene) {
        return p.evaluate(session, width, height, rotation, color, timestamp, motion, scene);
    }

    private static void expectFailure(Runnable r) {
        try {
            r.run();
            throw new AssertionError("Invalid metadata must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
