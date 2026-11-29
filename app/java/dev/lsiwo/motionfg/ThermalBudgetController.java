package dev.lsiwo.motionfg;

/**
 * Converts Android thermal status into a conservative motion-analysis quality tier.
 * A higher tier reduces optical-flow grid density; it never changes capture size,
 * display cadence, codec selection, or device clocks.
 */
final class ThermalBudgetController {
    static final int NO_CHANGE = -1;
    static final int STATUS_CRITICAL = 4;
    static final int STATUS_EMERGENCY = 5;
    static final int STATUS_SHUTDOWN = 6;
    static final int MAX_TIER = DeviceRenderBudget.TIER_EXTREME;

    // Android PowerManager.THERMAL_STATUS_* values (API 29+).
    static final int STATUS_NONE = 0;
    static final int STATUS_LIGHT = 1;
    static final int STATUS_MODERATE = 2;
    static final int STATUS_SEVERE = 3;

    private static final long RECOVERY_HOLD_MS = 15_000L;

    private int tier;
    private int requestedTier;
    private int floorTier;
    private long recoverySinceMs = -1L;

    int tier() { return tier; }

    void resetToFloor(int floor) {
        floorTier = Math.max(0, Math.min(MAX_TIER, floor));
        tier = floorTier;
        requestedTier = floorTier;
        recoverySinceMs = -1L;
    }

    /** Records Android's latest status and returns an immediately changed tier, if any. */
    int observeStatus(int status, long nowMs) {
        if (status < STATUS_NONE || nowMs < 0L) return NO_CHANGE;
        requestedTier = status >= STATUS_CRITICAL ? 3
                : status >= STATUS_SEVERE ? 2
                : status >= STATUS_MODERATE ? 1 : 0;
        requestedTier = Math.max(floorTier, requestedTier);
        return update(nowMs);
    }

    /** Re-evaluates the last known status; the caller schedules this at the recovery deadline. */
    int refresh(long nowMs) {
        if (nowMs < 0L) return NO_CHANGE;
        return update(nowMs);
    }

    long millisUntilNextRecovery(long nowMs) {
        if (nowMs < 0L || requestedTier >= tier) return -1L;
        if (recoverySinceMs < 0L) return RECOVERY_HOLD_MS;
        return Math.max(1L, RECOVERY_HOLD_MS - Math.max(0L, nowMs - recoverySinceMs));
    }

    private int update(long nowMs) {
        // Escalate immediately when Android reports a worse thermal state.
        if (requestedTier > tier) {
            tier = requestedTier;
            recoverySinceMs = -1L;
            return tier;
        }

        if (requestedTier >= tier) {
            recoverySinceMs = -1L;
            return NO_CHANGE;
        }

        // Recover one step at a time, only after the lower status remains stable.
        if (recoverySinceMs < 0L) {
            recoverySinceMs = nowMs;
            return NO_CHANGE;
        }
        if (nowMs - recoverySinceMs < RECOVERY_HOLD_MS) return NO_CHANGE;
        if (tier <= floorTier) { recoverySinceMs = -1L; return NO_CHANGE; }
        tier--;
        recoverySinceMs = nowMs;
        return tier;
    }
}
