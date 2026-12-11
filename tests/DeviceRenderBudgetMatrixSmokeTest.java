package dev.lsiwo.motionfg;

/** Exercises mode budgets across simulated Android memory, CPU and GLES limits. */
public final class DeviceRenderBudgetMatrixSmokeTest {
    public static void main(String[] args) {
        int[] memoryClasses = { 64, 96, 128, 160, 192, 256, 384, 512, 1024 };
        int[] cores = { 1, 2, 4, 8 };
        int[] textureLimits = { 1024, 2048, 4096, 8192 };
        boolean[] lowRamValues = { false, true };
        String[] renderers = { "Adreno 610", "Mali-G52", "Mali-400", "PowerVR", "Xclipse", "Tegra", "Unknown hardware", "llvmpipe", "SwiftShader", "SOFTPIPE", "swrast", "Software Rasterizer", null };
        int cases = 0;
        for (int memory : memoryClasses) {
            for (int coreCount : cores) {
                for (int textureLimit : textureLimits) {
                    for (boolean lowRam : lowRamValues) {
                        for (String renderer : renderers) {
                            DeviceRenderBudget budget = DeviceRenderBudget.detect(
                                    memory, lowRam, coreCount, textureLimit, renderer);
                            verifyMode(budget, CaptureProfile.NATIVE, textureLimit);
                            verifyMode(budget, CaptureProfile.PERFORMANCE, textureLimit);
                            check(budget.frameSlots(CaptureProfile.NATIVE) == 3
                                            && budget.frameSlots(CaptureProfile.PERFORMANCE) == 3,
                                    "all device classes retain the three-slot capture ring");
                            check(budget.capturePercent(CaptureProfile.NATIVE)
                                            > budget.capturePercent(CaptureProfile.PERFORMANCE),
                                    "Native scale must be greater than Performance scale");
                            check(budget.capturePixelBudget(CaptureProfile.NATIVE)
                                            > budget.capturePixelBudget(CaptureProfile.PERFORMANCE),
                                    "Native memory budget must be greater than Performance budget");
                            cases++;
                        }
                    }
                }
            }
        }
        if(cases!=3744)throw new AssertionError("Incomplete device matrix");
        for(String renderer:new String[]{"llvmpipe","SwiftShader","SOFTPIPE","swrast","Software Rasterizer"}) {
            DeviceRenderBudget budget=DeviceRenderBudget.detect(1024,false,8,8192,renderer);
            check(budget.softwareRenderer && budget.tier==DeviceRenderBudget.TIER_EXTREME
                    && budget.skipFrameProbe(CaptureProfile.NATIVE),"Software fallback must be capability-safe");
        }
        for(String renderer:new String[]{"Adreno","Mali","PowerVR","Xclipse","Tegra","Unknown hardware",null}) {
            DeviceRenderBudget budget=DeviceRenderBudget.detect(512,false,8,8192,renderer);
            check(!budget.softwareRenderer && budget.tier==DeviceRenderBudget.TIER_STANDARD,
                    "No vendor whitelist or penalty for an unknown renderer name");
        }
        System.out.println("Device render-budget matrix passed: " + cases
                + " simulated device profiles, both modes, pixel caps, aspect preservation and triple buffering.");
    }

    private static void verifyMode(DeviceRenderBudget budget, CaptureProfile profile, int maxTexture) {
        int percent = budget.capturePercent(profile);
        long pixelBudget = budget.capturePixelBudget(profile);
        check(percent >= 20 && percent <= 100, "capture scale must remain in a valid range");
        check(pixelBudget >= 262_144L && pixelBudget <= 6_291_456L,
                "capture pixel budget must remain bounded");
        check(budget.analysisShortSideCap(profile) >= 300
                        && budget.analysisShortSideCap(profile) <= 1080,
                "analysis cap must remain in a supported range");
        CaptureGeometry geometry = CaptureGeometry.source(3840, 2160, percent,
                0, 0, maxTexture, pixelBudget);
        long pixels = (long) geometry.bufferWidth * geometry.bufferHeight;
        check(geometry.bufferWidth <= maxTexture && geometry.bufferHeight <= maxTexture,
                "allocated buffer dimensions must obey the GLES limit");
        check(geometry.width >= 2 && geometry.height >= 2 && pixels <= pixelBudget,
                "capture dimensions must be positive and obey the per-device pixel cap");
        check(geometry.width <= maxTexture && geometry.height <= maxTexture,
                "capture dimensions must obey GLES_MAX_TEXTURE_SIZE");
        double expected = 3840.0 / 2160.0;
        double actual = geometry.width / (double) geometry.height;
        check(Math.abs(expected - actual) < 0.006,
                "device budget must preserve source aspect ratio");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
