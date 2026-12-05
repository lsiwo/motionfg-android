package dev.lsiwo.motionfg;

/**
 * Single source of truth for the GLES 3.0 frame-generation quality settings.
 *
 * <p>NATIVE is the maximum useful quality envelope rather than a blind copy of
 * every shader limit. It raises the base displacement to the shader maximum,
 * adds two pyramid levels for more reliable large-motion propagation, doubles
 * the refinement search radius, and uses the maximum 5x5 photometric patch.
 * The full-resolution tile stays at 16 pixels: tile 8 would quadruple the
 * full-resolution candidate work and would make the measured-cost deadline
 * gate reject synthetic output on the reference device class. A quality
 * profile that cannot publish frames is not a quality improvement.</p>
 *
 * <p>PERFORMANCE keeps the previous bounded search and patch cost, a coarser
 * motion grid and fewer pyramid levels so the two public modes remain
 * measurably different.</p>
 *
 * <p>All values are validated here so the pipeline, the memory preflight and
 * the per-pair flow dispatch cannot silently drift apart.</p>
 */
final class EngineQualityPolicy {
    static final int MIN_SEARCH_RADIUS = 1;
    static final int MAX_SEARCH_RADIUS = 8;
    static final int MIN_PATCH_RADIUS = 1;
    static final int MAX_PATCH_RADIUS = 2;
    static final int MAX_BASE_DISPLACEMENT = 64;

    static final class Settings {
        final String id;
        final int pyramidLevels;
        final int preferredTileSize;
        final int maxBaseDisplacement;
        final int coarseSearchRadius;
        final int refineSearchRadius;
        final int patchRadius;
        final float alpha;
        final float beta;
        final float minimumConfidence;

        Settings(String id, int pyramidLevels, int preferredTileSize,
                int maxBaseDisplacement, int coarseSearchRadius,
                int refineSearchRadius, int patchRadius,
                float alpha, float beta, float minimumConfidence) {
            this.id = id;
            this.pyramidLevels = pyramidLevels;
            this.preferredTileSize = preferredTileSize;
            this.maxBaseDisplacement = maxBaseDisplacement;
            this.coarseSearchRadius = coarseSearchRadius;
            this.refineSearchRadius = refineSearchRadius;
            this.patchRadius = patchRadius;
            this.alpha = alpha;
            this.beta = beta;
            this.minimumConfidence = minimumConfidence;
            validate(this);
        }

        /**
         * HUD protection cost tier: Performance uses a four-neighbour guard;
         * Native adds the full neighbourhood and translucent-edge test.
         */
        int hudProtectionLevel() {
            return "native-max".equals(id) ? 2 : 1;
        }

        String summary() {
            return id + "{levels=" + pyramidLevels
                    + ",tile=" + preferredTileSize
                    + ",displacement=" + maxBaseDisplacement
                    + ",search=" + coarseSearchRadius + "/" + refineSearchRadius
                    + ",patch=" + patchRadius
                    + ",hud=" + hudProtectionLevel() + "}";
        }
    }

    // 64 px displacement with five levels: the fifth pyramid level already
    // covers the full displacement range at a 1-2 px coarse field, while a
    // sixth level adds a 2x2 flow grid and no useful motion range.
    private static final Settings NATIVE = new Settings(
            "native-max", 5, 16, MAX_BASE_DISPLACEMENT,
            MAX_SEARCH_RADIUS, 4, MAX_PATCH_RADIUS,
            1.5f, 0.04f, 0.22f);

    // Keep the published Performance cost envelope unchanged. It remains the
    // explicit fallback for devices where the Native search cannot meet the
    // measured presentation deadline.
    private static final Settings PERFORMANCE = new Settings(
            "performance-bounded", 3, 32, 32, 4, 2, 1,
            1.5f, 0.04f, 0.22f);

    private EngineQualityPolicy() { }

    /** Null and unknown profiles select the quality-oriented Native profile. */
    static Settings forProfile(CaptureProfile profile) {
        return profile == CaptureProfile.PERFORMANCE ? PERFORMANCE : NATIVE;
    }

    static Settings validate(Settings settings) {
        if (settings == null) {
            throw new IllegalArgumentException("Engine quality settings are required");
        }
        if (settings.pyramidLevels < 1
                || settings.pyramidLevels > EnginePyramidPlan.MAX_LEVELS) {
            throw new IllegalArgumentException("Pyramid levels must be in [1, "
                    + EnginePyramidPlan.MAX_LEVELS + "]");
        }
        if (settings.preferredTileSize < EngineFlowPlan.MIN_TILE_SIZE
                || settings.preferredTileSize > EngineFlowPlan.MAX_TILE_SIZE
                || (settings.preferredTileSize & (settings.preferredTileSize - 1)) != 0) {
            throw new IllegalArgumentException("Preferred tile size must be a power of two in ["
                    + EngineFlowPlan.MIN_TILE_SIZE + ", " + EngineFlowPlan.MAX_TILE_SIZE + "]");
        }
        if (settings.maxBaseDisplacement < 0
                || settings.maxBaseDisplacement > MAX_BASE_DISPLACEMENT) {
            throw new IllegalArgumentException("Base displacement must be in [0, "
                    + MAX_BASE_DISPLACEMENT + "]");
        }
        if (settings.coarseSearchRadius < MIN_SEARCH_RADIUS
                || settings.coarseSearchRadius > MAX_SEARCH_RADIUS
                || settings.refineSearchRadius < MIN_SEARCH_RADIUS
                || settings.refineSearchRadius > MAX_SEARCH_RADIUS
                || settings.patchRadius < MIN_PATCH_RADIUS
                || settings.patchRadius > MAX_PATCH_RADIUS) {
            throw new IllegalArgumentException(
                    "Flow search radii must be [1, 8] and patch radius [1, 2]");
        }
        if (!Float.isFinite(settings.alpha) || settings.alpha <= 0.0f || settings.alpha > 64.0f
                || !Float.isFinite(settings.beta) || settings.beta < 0.0f
                || settings.beta > 1.0f
                || !Float.isFinite(settings.minimumConfidence)
                || settings.minimumConfidence < 0.0f
                || settings.minimumConfidence > 1.0f) {
            throw new IllegalArgumentException("Consistency thresholds are invalid");
        }
        return settings;
    }
}
