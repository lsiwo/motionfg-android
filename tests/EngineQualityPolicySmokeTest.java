package dev.lsiwo.motionfg;

/** Guards the Native maximum-quality and Performance bounded-cost contracts. */
final class EngineQualityPolicySmokeTest {
    public static void main(String[] args) {
        nativeProfileUsesMaximumUsefulQuality();
        nativePolicyFitsProductionPreflight();
        performanceProfileRemainsCostBounded();
        profilesRemainDistinctAndValidated();
        profilesSelectHudProtectionTiers();
        nullProfileDefaultsToNative();
        invalidSettingsFailClosed();
        System.out.println("EngineQualityPolicy tests passed.");
    }

    private static void nativeProfileUsesMaximumUsefulQuality() {
        EngineQualityPolicy.Settings nativeQuality =
                EngineQualityPolicy.forProfile(CaptureProfile.NATIVE);
        check(nativeQuality.id.equals("native-max"), "Native profile must be the maximum-quality profile");
        check(nativeQuality.pyramidLevels == 5,
                "Native must use five levels: enough to propagate 64-pixel motion without a redundant 2x2 level");
        check(nativeQuality.preferredTileSize == 16,
                "Native must keep a 16-pixel full-resolution grid so measured deadlines still admit generated frames");
        check(nativeQuality.maxBaseDisplacement == EngineQualityPolicy.MAX_BASE_DISPLACEMENT,
                "Native must use the shader's 64-pixel base displacement");
        check(nativeQuality.coarseSearchRadius == EngineQualityPolicy.MAX_SEARCH_RADIUS,
                "Native must use the maximum coarse search radius");
        check(nativeQuality.refineSearchRadius == 4,
                "Native must double the previous refinement radius without squaring its cost again");
        check(nativeQuality.patchRadius == EngineQualityPolicy.MAX_PATCH_RADIUS,
                "Native must use the maximum 5x5 photometric patch");
        check(nativeQuality.pyramidLevels <= EnginePyramidPlan.MAX_LEVELS,
                "Native pyramid depth must remain within the allocation planner");
        check(nativeQuality.summary().contains("levels=5") && nativeQuality.summary().contains("patch=2"),
                "Native quality diagnostics must describe the applied settings");
    }

    private static void nativePolicyFitsProductionPreflight() {
        EngineQualityPolicy.Settings nativeQuality =
                EngineQualityPolicy.forProfile(CaptureProfile.NATIVE);
        EngineGpuFrameMemoryPlan plan = EngineGpuFrameMemoryPlan.create(
                1920, 1080, nativeQuality.pyramidLevels, nativeQuality.preferredTileSize,
                8192, 3_000_000L, 32_000_000L);
        check(plan.pyramidPlan.levelCount() == nativeQuality.pyramidLevels,
                "Native's five-level pyramid must fit the standard production memory budget");
        check(plan.tileSize == nativeQuality.preferredTileSize,
                "Native's 16-pixel grid must survive the standard production memory preflight");
        check(!plan.degraded(),
                "Native maximum quality must be allocated without silent degradation on the reference budget");
        check(plan.totalBytes <= plan.budgetBytes,
                "Native maximum quality must remain inside the hard GPU budget");
    }

    private static void performanceProfileRemainsCostBounded() {
        EngineQualityPolicy.Settings performance =
                EngineQualityPolicy.forProfile(CaptureProfile.PERFORMANCE);
        EngineQualityPolicy.Settings nativeQuality =
                EngineQualityPolicy.forProfile(CaptureProfile.NATIVE);
        check(performance.id.equals("performance-bounded"),
                "Performance must remain the bounded-cost profile");
        check(performance.pyramidLevels == 3,
                "Performance must keep its previous three-level pyramid");
        check(performance.preferredTileSize == 32,
                "Performance must keep its previous 32-pixel motion grid");
        check(performance.maxBaseDisplacement == 32,
                "Performance must keep its previous displacement bound");
        check(performance.refineSearchRadius == 2 && performance.patchRadius == 1,
                "Performance must keep its previous refinement and patch cost");
        check(performance.pyramidLevels < nativeQuality.pyramidLevels
                        && performance.preferredTileSize > nativeQuality.preferredTileSize
                        && performance.maxBaseDisplacement < nativeQuality.maxBaseDisplacement
                        && performance.refineSearchRadius < nativeQuality.refineSearchRadius
                        && performance.patchRadius < nativeQuality.patchRadius,
                "Every Native upgrade must leave Performance measurably cheaper");
    }

    private static void profilesRemainDistinctAndValidated() {
        check(EngineQualityPolicy.forProfile(CaptureProfile.NATIVE)
                        != EngineQualityPolicy.forProfile(CaptureProfile.PERFORMANCE),
                "The two public profiles must not alias one mutable settings object");
        check(EngineQualityPolicy.validate(EngineQualityPolicy.forProfile(CaptureProfile.NATIVE))
                        == EngineQualityPolicy.forProfile(CaptureProfile.NATIVE),
                "Validated settings must be reusable without allocation");
    }

    private static void profilesSelectHudProtectionTiers() {
        EngineQualityPolicy.Settings nativeQuality =
                EngineQualityPolicy.forProfile(CaptureProfile.NATIVE);
        EngineQualityPolicy.Settings performance =
                EngineQualityPolicy.forProfile(CaptureProfile.PERFORMANCE);
        check(nativeQuality.hudProtectionLevel() == 2,
                "Native must enable the full eight-neighbour and translucent-edge HUD guard");
        check(performance.hudProtectionLevel() == 1,
                "Performance must use the four-neighbour low-cost HUD guard");
        check(nativeQuality.summary().contains("hud=2")
                        && performance.summary().contains("hud=1"),
                "Profile diagnostics must include the applied HUD protection tier");
    }

    private static void nullProfileDefaultsToNative() {
        check(EngineQualityPolicy.forProfile(null)
                        == EngineQualityPolicy.forProfile(CaptureProfile.NATIVE),
                "A missing persisted profile must safely default to Native");
    }

    private static void invalidSettingsFailClosed() {
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-levels", 0, 16, 64, 8, 4, 2, 1.5f, 0.04f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-levels", EnginePyramidPlan.MAX_LEVELS + 1, 16, 64, 8, 4, 2,
                1.5f, 0.04f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-tile", 3, 12, 32, 4, 2, 1, 1.5f, 0.04f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-displacement", 3, 16, 65, 4, 2, 1, 1.5f, 0.04f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-coarse", 3, 16, 32, 9, 2, 1, 1.5f, 0.04f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-patch", 3, 16, 32, 4, 2, 3, 1.5f, 0.04f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-alpha", 3, 16, 32, 4, 2, 1, Float.NaN, 0.04f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-beta", 3, 16, 32, 4, 2, 1, 1.5f, 2.0f, 0.22f));
        expectFailure(() -> new EngineQualityPolicy.Settings(
                "bad-confidence", 3, 16, 32, 4, 2, 1, 1.5f, 0.04f, -0.1f));
        expectFailure(() -> EngineQualityPolicy.validate(null));
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Invalid engine quality settings must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
