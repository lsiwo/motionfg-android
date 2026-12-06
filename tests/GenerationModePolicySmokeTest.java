package dev.lsiwo.motionfg;

public final class GenerationModePolicySmokeTest {
    public static void main(String[] args) {
        check(CaptureProfile.values().length == 3, "Exactly three user-facing modes remain");
        check(CaptureProfile.at(0) == CaptureProfile.NATIVE, "Stored Native ID remains Native");
        check(CaptureProfile.at(1) == CaptureProfile.NATIVE, "Legacy Quality migrates to Native");
        check(CaptureProfile.at(2) == CaptureProfile.NATIVE, "Legacy Balanced migrates to Native");
        check(CaptureProfile.at(3) == CaptureProfile.PERFORMANCE, "Legacy Performance keeps its mode");
        check(CaptureProfile.at(99) == CaptureProfile.NATIVE, "Unknown profile safely falls back to Native");
        check(CaptureProfile.at(4) == CaptureProfile.BALANCED, "Balanced uses a new stored ID");
        check(GenerationModePolicy.fineStep(CaptureProfile.BALANCED, GenerationModePolicy.MOTION_PRECISE, 0) == 12,
                "Balanced uses an intermediate fine grid");
        check(GenerationModePolicy.coarseStep(CaptureProfile.BALANCED, GenerationModePolicy.MOTION_PRECISE, 0) == 38,
                "Balanced uses an intermediate coarse grid");
        check(GenerationModePolicy.maxAdaptiveTier(CaptureProfile.NATIVE) == 3, "Native has four automatic fallback tiers");
        check(GenerationModePolicy.maxAdaptiveTier(CaptureProfile.PERFORMANCE) == 3, "Performance has four automatic fallback tiers");
        check(GenerationModePolicy.fineStep(CaptureProfile.NATIVE, GenerationModePolicy.MOTION_PRECISE, 0) == 6,
                "Native base path keeps the dense 6-pixel fine grid");
        check(GenerationModePolicy.coarseStep(CaptureProfile.NATIVE, GenerationModePolicy.MOTION_PRECISE, 0) == 32,
                "Native base path keeps the 32-pixel coarse grid");
        check(GenerationModePolicy.fineStep(CaptureProfile.NATIVE, GenerationModePolicy.MOTION_PRECISE, 3) == 32,
                "Native can shed work to the ultra-low tier");
        check(GenerationModePolicy.fineStep(CaptureProfile.PERFORMANCE, GenerationModePolicy.MOTION_FAST, 0) == 16,
                "Performance base path is denser than the previous 18-pixel grid");
        check(GenerationModePolicy.coarseStep(CaptureProfile.PERFORMANCE, GenerationModePolicy.MOTION_FAST, 0) == 44,
                "Performance base path improves coarse analysis density");
        check(GenerationModePolicy.fineStep(CaptureProfile.PERFORMANCE, GenerationModePolicy.MOTION_FAST, 3) == 40,
                "Performance offers an ultra-low emergency analysis tier");
        System.out.println("Generation mode policy passed: Quality, Balanced and Performance, four adaptive tiers.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
