package dev.lsiwo.motionfg;

public final class DeviceRenderBudgetSmokeTest {
    public static void main(String[] args) {
        DeviceRenderBudget normal = DeviceRenderBudget.detect(512, false, 8, 8192, "Adreno 740");
        check(normal.tier == DeviceRenderBudget.TIER_STANDARD, "modern device uses standard startup tier");
        check(normal.capturePercent(CaptureProfile.NATIVE) == 100, "Native retains full scale on capable devices");
        check(normal.capturePercent(CaptureProfile.PERFORMANCE) == 85, "Performance remains higher detail on capable devices");
        check(normal.capturePixelBudget(CaptureProfile.NATIVE) == 6_291_456L,
                "Native has a bounded six-megapixel source budget on capable devices");
        check(normal.capturePixelBudget(CaptureProfile.PERFORMANCE) == 3_932_160L,
                "Performance has a smaller bounded source budget on capable devices");
        check(normal.frameSlots(CaptureProfile.NATIVE) == 3
                        && normal.frameSlots(CaptureProfile.PERFORMANCE) == 3,
                "both modes retain triple buffering so capture does not stall while a pair is active");

        DeviceRenderBudget low = DeviceRenderBudget.detect(192, false, 4, 4096, "Mali-G52");
        check(low.tier == DeviceRenderBudget.TIER_LOW, "mid/low device gets a conservative startup tier");
        check(low.capturePercent(CaptureProfile.PERFORMANCE) < 85, "Performance auto-scales on low devices");
        check(low.initialTier(CaptureProfile.NATIVE) < low.initialTier(CaptureProfile.PERFORMANCE),
                "Native preserves one denser startup tier on low devices");

        DeviceRenderBudget constrained = DeviceRenderBudget.detect(128, true, 4, 2048, "Mali-400");
        check(constrained.tier == DeviceRenderBudget.TIER_CONSTRAINED, "low-RAM device gets constrained tier");
        check(constrained.skipFrameProbe(CaptureProfile.NATIVE), "optional probe disabled on constrained devices");
        check(constrained.initialTier(CaptureProfile.NATIVE) == DeviceRenderBudget.TIER_LOW,
                "Native starts one tier denser on constrained devices");
        check(constrained.initialTier(CaptureProfile.PERFORMANCE) == DeviceRenderBudget.TIER_CONSTRAINED,
                "Performance starts at the constrained device floor");

        DeviceRenderBudget software = DeviceRenderBudget.detect(256, false, 8, 8192, "llvmpipe (LLVM 17)");
        check(software.tier == DeviceRenderBudget.TIER_EXTREME, "software renderer gets extreme safe tier");
        check(software.capturePercent(CaptureProfile.PERFORMANCE) <= 42, "Performance becomes minimal on software renderers");
        check(software.analysisShortSideCap(CaptureProfile.PERFORMANCE) <= 420, "software renderer analysis cap is reduced");
        check(software.capturePixelBudget(CaptureProfile.PERFORMANCE) <= 262_144L,
                "software renderer gets a tightly bounded Performance source canvas");
        check(software.initialTier(CaptureProfile.NATIVE) == DeviceRenderBudget.TIER_CONSTRAINED,
                "Native gets one best-effort quality tier on software renderer");
        check(software.initialTier(CaptureProfile.PERFORMANCE) == DeviceRenderBudget.TIER_EXTREME,
                "Performance uses the minimum grid on software renderer");

        DeviceRenderBudget tiny = DeviceRenderBudget.detect(80, false, 2, 1024, "unknown");
        check(tiny.tier == DeviceRenderBudget.TIER_EXTREME, "tiny memory/texture budget gets extreme tier");
        System.out.println("Device render budget passed: standard/low/constrained/software fallback classification.");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
