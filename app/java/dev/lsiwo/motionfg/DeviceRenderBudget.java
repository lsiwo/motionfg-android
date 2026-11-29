package dev.lsiwo.motionfg;

import java.util.Locale;

/**
 * Conservative startup budget for the two public rendering modes.
 * Classification uses only portable Android/system facts and the active GLES renderer;
 * it does not guess vendor-specific clock speeds or promise a minimum FPS.
 */
final class DeviceRenderBudget {
    static final int TIER_STANDARD = 0;
    static final int TIER_LOW = 1;
    static final int TIER_CONSTRAINED = 2;
    static final int TIER_EXTREME = 3;

    final int tier;
    final int memoryClassMb;
    final int cpuCores;
    final int maxTextureSize;
    final boolean lowRam;
    final boolean softwareRenderer;
    final String renderer;

    private DeviceRenderBudget(int tier, int memoryClassMb, int cpuCores,
            int maxTextureSize, boolean lowRam, boolean softwareRenderer, String renderer) {
        this.tier = tier;
        this.memoryClassMb = Math.max(0, memoryClassMb);
        this.cpuCores = Math.max(1, cpuCores);
        this.maxTextureSize = Math.max(0, maxTextureSize);
        this.lowRam = lowRam;
        this.softwareRenderer = softwareRenderer;
        this.renderer = renderer == null ? "unknown" : renderer;
    }

    static DeviceRenderBudget detect(int memoryClassMb, boolean lowRam, int cpuCores,
            int maxTextureSize, String rendererName) {
        int cores = Math.max(1, cpuCores);
        String renderer = rendererName == null ? "" : rendererName.toLowerCase(Locale.ROOT);
        boolean software = containsAny(renderer,
                "llvmpipe", "softpipe", "swiftshader", "swrast", "software rasterizer");

        int tier;
        if (software || memoryClassMb > 0 && memoryClassMb < 128
                || lowRam && cores <= 2 || maxTextureSize > 0 && maxTextureSize <= 1024) {
            tier = TIER_EXTREME;
        } else if (lowRam || memoryClassMb > 0 && memoryClassMb < 192
                || cores <= 3 || maxTextureSize > 0 && maxTextureSize <= 2048) {
            tier = TIER_CONSTRAINED;
        } else if (memoryClassMb > 0 && memoryClassMb < 384
                || cores <= 4 || maxTextureSize > 0 && maxTextureSize <= 4096) {
            tier = TIER_LOW;
        } else {
            tier = TIER_STANDARD;
        }
        return new DeviceRenderBudget(tier, memoryClassMb, cores, maxTextureSize,
                lowRam, software, rendererName);
    }

    int initialTier(CaptureProfile profile) {
        // Native is deliberately allowed one denser startup grid than the device
        // classification suggests. Allocation fallback may still move it coarser,
        // while Performance starts at the conservative device floor immediately.
        // This keeps Native visibly quality-oriented on modest hardware without
        // forcing the Performance path to pay for a denser search.
        if (profile != CaptureProfile.PERFORMANCE) return Math.max(TIER_STANDARD, tier - 1);
        return tier;
    }

    /** Base capture scale. Further allocation fallback is applied on top of this value. */
    int capturePercent(CaptureProfile profile) {
        boolean performance = profile == CaptureProfile.PERFORMANCE;
        switch (tier) {
            case TIER_LOW: return performance ? 72 : 88;
            case TIER_CONSTRAINED: return performance ? 56 : 72;
            case TIER_EXTREME: return performance ? 36 : 52;
            default: return performance ? 85 : 100;
        }
    }

    /**
     * Hard per-frame pixel budget for the captured canvas. This bounds the three
     * retained source textures before the driver is asked to allocate them, rather
     * than relying on an OOM after a large 4K allocation has already been attempted.
     */
    long capturePixelBudget(CaptureProfile profile) {
        boolean performance = profile == CaptureProfile.PERFORMANCE;
        long budget;
        switch (tier) {
            case TIER_LOW: budget = performance ? 2_097_152L : 3_145_728L; break;
            case TIER_CONSTRAINED: budget = performance ? 1_048_576L : 1_572_864L; break;
            case TIER_EXTREME: budget = performance ? 524_288L : 786_432L; break;
            default: budget = performance ? 3_932_160L : 6_291_456L; break;
        }
        if (softwareRenderer) budget = Math.min(budget, performance ? 262_144L : 393_216L);
        return budget;
    }

    /** Cap the analysis pyramid independently from the captured/output canvas. */
    int analysisShortSideCap(CaptureProfile profile) {
        boolean performance = profile == CaptureProfile.PERFORMANCE;
        switch (tier) {
            case TIER_LOW: return performance ? 720 : 960;
            case TIER_CONSTRAINED: return performance ? 480 : 680;
            case TIER_EXTREME: return performance ? 300 : 440;
            default: return performance ? 900 : 1080;
        }
    }

    /**
     * Keep triple buffering for both public modes. The scheduler may retain a front
     * endpoint and an active pair while the next source arrives; reducing the ring to
     * two slots on slow devices can make captureSlot return NONE and silently halve
     * the input cadence. Memory pressure is handled by the pixel budget instead.
     */
    int frameSlots(CaptureProfile profile) {
        return 3;
    }

    /** Probe queries are expendable classification work; skip them on constrained paths. */
    boolean skipFrameProbe(CaptureProfile profile) {
        return profile == CaptureProfile.PERFORMANCE || tier >= TIER_CONSTRAINED || softwareRenderer;
    }

    String summary() {
        return "deviceBudget{tier=" + tier + ",cores=" + cpuCores + ",memoryClassMb="
                + memoryClassMb + ",lowRam=" + lowRam + ",maxTexture=" + maxTextureSize
                + ",softwareRenderer=" + softwareRenderer + ",renderer=" + renderer + "}";
    }

    private static boolean containsAny(String text, String... values) {
        for (String value : values) if (text.contains(value)) return true;
        return false;
    }
}
