package dev.lsiwo.motionfg;

/** Keeps the two public modes measurably different while bounding automatic load shedding. */
final class GenerationModePolicy {
    static final int MOTION_FAST = 0;
    static final int MOTION_PRECISE = 1;

    private GenerationModePolicy() { }

    static int motionQuality(CaptureProfile profile) {
        return profile == CaptureProfile.PERFORMANCE ? MOTION_FAST : MOTION_PRECISE;
    }

    static int maxAdaptiveTier(CaptureProfile profile) {
        // Both profiles can shed load down to an ultra-sparse emergency grid.
        return DeviceRenderBudget.TIER_EXTREME;
    }

    static int fineStep(CaptureProfile profile, int motionQuality, int tier) {
        boolean performance = profile == CaptureProfile.PERFORMANCE || motionQuality == MOTION_FAST;
        int normalized = Math.max(0, Math.min(DeviceRenderBudget.TIER_EXTREME, tier));
        if (performance) {
            switch (normalized) {
                case 0: return 16; // denser than the previous 18px baseline
                case 1: return 22;
                case 2: return 30;
                default: return 40;
            }
        }
        switch (normalized) {
            case 0: return profile == CaptureProfile.BALANCED ? 12 : 6;
            case 1: return 16;
            case 2: return 24;
            default: return 32;
        }
    }

    static int coarseStep(CaptureProfile profile, int motionQuality, int tier) {
        boolean performance = profile == CaptureProfile.PERFORMANCE || motionQuality == MOTION_FAST;
        int normalized = Math.max(0, Math.min(DeviceRenderBudget.TIER_EXTREME, tier));
        if (performance) {
            switch (normalized) {
                case 0: return 44; // denser than the previous 48px baseline
                case 1: return 60;
                case 2: return 80;
                default: return 104;
            }
        }
        switch (normalized) {
            case 0: return profile == CaptureProfile.BALANCED ? 38 : 32;
            case 1: return 48;
            case 2: return 64;
            default: return 88;
        }
    }
}
