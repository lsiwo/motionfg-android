package dev.lsiwo.motionfg;

import static android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
import static android.opengl.GLES30.*;

import android.content.res.AssetManager;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Build;
import android.view.Surface;

import java.io.IOException;

final class GlVideo implements AutoCloseable {
    // GL resource handles and render-fence state.
    private int queryTexture;
    private int fineVectors;
    private int coarseVectors;
    private int confidence;
    private int cut;
    private static final class MotionGrid {
        int coarseVectors, fineVectors, confidence, cut;
        int coarseGridW, coarseGridH, fineGridW, fineGridH;
        boolean allocated() {
            return coarseVectors != 0 && fineVectors != 0 && confidence != 0 && cut != 0;
        }
        int[] textures() { return new int[] { coarseVectors, fineVectors, confidence, cut }; }
        void clear() {
            coarseVectors = fineVectors = confidence = cut = 0;
            coarseGridW = coarseGridH = fineGridW = fineGridH = 0;
        }
    }
    private final MotionGrid[] motionGrids = { new MotionGrid(), new MotionGrid(), new MotionGrid(), new MotionGrid() };
    private int minAvailableAdaptiveTier = -1;
    private int maxAvailableAdaptiveTier = -1;
    private int renderFenceIndex;
    private final long[] estimateStageNs = new long[4];
    private long warpSubmitNs;
    static final int NO_RESULT = -1, BLACK = 0, REPEAT = 1, NEW_FRAME = 2;

    static final class AllocationException extends IllegalStateException {
        AllocationException(String message) { super(message); }
    }

    /** Uniform locations are stable for the lifetime of a linked capture program. */
    private static final class CaptureLocations {
        final int source, transform, transfer, gamut, hdr, sdrWhite, limited;

        CaptureLocations(GlProgram program) {
            source = program.location("source");
            transform = program.location("transform");
            transfer = program.location("transfer");
            gamut = program.location("gamut");
            hdr = program.location("hdr");
            sdrWhite = program.location("sdrWhite");
            limited = program.location("limited");
        }
    }
    private static final int SPAN = 120;
    private static final int SCENE_CUT_GRID_WIDTH = 8, SCENE_CUT_GRID_HEIGHT = 4;
    private static final int SIGNATURE_WIDTH = 64, SIGNATURE_HEIGHT = 36;

    final GlContext egl;
    private final boolean hdr;
    private int sdrWhite = RenderSettings.DEFAULT_WHITE;
    private final int textureLimit;
    private final GlProgram externalProgram, externalYuv, luma, flow, scene, validateMotion;
    private final CaptureLocations externalCaptureLocations, externalYuvCaptureLocations;
    private final GlProgram warp, present, probe, signature;
    private int warpBeforeLocation, warpAfterLocation, warpMotionLocation;
    private int warpSceneLocation, warpReliabilityLocation, warpMotionAvailableLocation;
    private int warpSpanLocation, warpCompactFlowLocation, warpSourceSizeLocation;
    private int warpPhaseLocation, warpQualityLocation, warpHdrLocation;
    private int warpHdrWindowLocation, warpPredictiveLocation;
    private int presentImageLocation, presentHdrLocation, presentHdrWindowLocation;
    private int signatureSourceLocation = -1, signatureTransformLocation = -1;
    private int probeCurrentFrameLocation = -1, probePreviousFrameLocation = -1;
    private int probeTestBlackLocation = -1, probeLevelLocation = -1;
    private int lumaSourceLocation, lumaTapLocation, lumaMonochromeLocation, lumaEngineHdrLocation;
    private int flowBeforeLocation, flowAfterLocation, flowPriorLocation, flowSceneLocation;
    private int flowSpanLocation, flowQualityLocation, flowRefineLocation, flowCompactFlowLocation;
    private int sceneBeforeLocation, sceneAfterLocation, sceneCoarseMotionLocation;
    private int sceneSpanLocation, sceneCompactFlowLocation;
    private int validateBeforeLocation, validateAfterLocation, validateMotionLocation;
    private int validateSceneLocation, validateSpanLocation, validateCompactFlowLocation, validatePixelLocation;
    private final AssetManager assets;
    private final int vertex;
    private final String colorFunctions;
    private final int[] signatures = new int[2];
    private int quality;
    private int adaptiveTier;
    private CaptureProfile processingProfile = CaptureProfile.NATIVE;
    private DeviceRenderBudget deviceBudget = DeviceRenderBudget.detect(256, false, 4, 0, null);
    private int initialAdaptiveTier;
    private String rendererName = "unknown";
    private final int[] scratch = new int[1], queries = new int[2];
    private final GlFramebufferState framebufferState = new GlFramebufferState();
    private final GlTextureMemoryStats textureMemoryStats = new GlTextureMemoryStats();
    private final GlTextureState textureState;
    private final GlProgramState programState;
    private final GlUniformState.Counters uniformCounters;
    private final int colorStorage, framebuffer;
    private final int[] colors, fineLuma, coarseLuma;
    private final boolean[] lumaCurrent;
    private final long[] frameIds;
    private final long[] frameArrivalNs;
    private final long[] renderFences = new long[2];
    private long completedRenderFrames;
    private final long[] renderFenceSubmittedNs = new long[2];
    private float completedFenceLatencyMs = -1f;
    private int completedFenceLatencySamples;
    private final int[] stage = new int[1];
    private long sequence;
    private long motionA, motionB;
    private long experimentalCalibratedA, experimentalCalibratedB;
    private long experimentalContextGeneration;
    private boolean experimentalEngineRequested;
    private EngineGpuFramePipeline experimentalPipeline;
    private GlProgram enginePyramidProgram, engineFlowProgram;
    private GlProgram engineConsistencyProgram, engineReconstructionProgram;
    private final GlTextureSizeState stageSize = new GlTextureSizeState();
    private boolean halfFlow, motionUnavailable, motionAnalysisDirty;
    private int signatureIndex;
    private boolean signatureReady;
    private final float[] matrix = new float[16];
    private GlProgram demoProgram;
    private int demoTimeLocation = -1, demoHdrLocation = -1, demoSdrWhiteLocation = -1;
    private int width, height;
    private CaptureGeometry geometry;
    private int motionWidth, motionHeight;
    private int fineW, fineH, coarseW, coarseH, fineGridW, fineGridH, coarseGridW, coarseGridH;
    private int externalTexture;
    private SurfaceTexture stream;
    private Surface input;
    private int lastDataspace = -1;
    private ColorSignal lastSignal = ColorSignal.SRGB;
    private boolean probeHasReference, probePending, probeAvailable;

    GlVideo(AssetManager assets, boolean hdrRequested, boolean encoder, int quality, int count,
            boolean external, boolean useProbe) throws IOException {
        this(assets, hdrRequested ? GlContext.PQ : GlContext.SDR, encoder, quality, count, external, useProbe);
    }

    GlVideo(AssetManager assets, int outputMode, boolean encoder, int quality, int count,
            boolean external, boolean useProbe) throws IOException {
        this.quality = quality;
        this.assets = assets;
        colors = new int[count];
        fineLuma = new int[count];
        coarseLuma = new int[count];
        lumaCurrent = new boolean[count];
        frameIds = new long[count];
        frameArrivalNs = new long[count];
        egl = new GlContext(outputMode, encoder);
        hdr = outputMode != GlContext.SDR;
        colorStorage = hdr ? GL_RGB10_A2 : GL_RGBA8;
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, scratch, 0);
        textureLimit = scratch[0];
        String detectedRenderer = glGetString(GL_RENDERER);
        rendererName = detectedRenderer == null ? "unknown" : detectedRenderer;
        glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, scratch, 0);
        if (scratch[0] <= 0) throw new IllegalStateException("No combined texture image units are available");
        textureState = new GlTextureState(scratch[0]);
        programState = new GlProgramState();
        uniformCounters = new GlUniformState.Counters();
        try {
            vertex = GlProgram.compile(GL_VERTEX_SHADER, GlProgram.load(assets, "triangle.vert"), "triangle.vert");
            colorFunctions = GlProgram.load(assets, "color.glsl");
            String glExtensions = glGetString(GL_EXTENSIONS);
            halfFlow = glExtensions != null && (glExtensions.contains("GL_EXT_color_buffer_half_float")
                    || glExtensions.contains("GL_EXT_color_buffer_float"));
            if (external) {
                externalProgram = program("capture.frag");
                externalCaptureLocations = new CaptureLocations(externalProgram);
                GlProgram yuv = null;
                if (encoder && glExtensions != null && glExtensions.contains("GL_EXT_YUV_target")) {
                    try {
                        yuv = program("capture_yuv.frag");
                    } catch (IllegalStateException e) {
                        android.util.Log.w("MotionFG", "HDR YUV shader unavailable", e);
                    }
                }
                externalYuv = yuv;
                externalYuvCaptureLocations = yuv == null ? null : new CaptureLocations(yuv);
            } else {
                externalProgram = externalYuv = null;
                externalCaptureLocations = externalYuvCaptureLocations = null;
            }
            luma = program("luma.frag");
            flow = program("flow.frag");
            scene = program("scene.frag");
            validateMotion = program("reliability.frag");
            lumaSourceLocation = luma.location("source");
            lumaTapLocation = luma.location("tap");
            lumaMonochromeLocation = luma.location("monochrome");
            lumaEngineHdrLocation = luma.location("engineHdr");
            flowBeforeLocation = flow.location("before");
            flowAfterLocation = flow.location("after");
            flowPriorLocation = flow.location("prior");
            flowSceneLocation = flow.location("scene");
            flowSpanLocation = flow.location("span");
            flowQualityLocation = flow.location("quality");
            flowRefineLocation = flow.location("refine");
            flowCompactFlowLocation = flow.location("compactFlow");
            sceneBeforeLocation = scene.location("before");
            sceneAfterLocation = scene.location("after");
            sceneCoarseMotionLocation = scene.location("coarseMotion");
            sceneSpanLocation = scene.location("span");
            sceneCompactFlowLocation = scene.location("compactFlow");
            validateBeforeLocation = validateMotion.location("before");
            validateAfterLocation = validateMotion.location("after");
            validateMotionLocation = validateMotion.location("motion");
            validateSceneLocation = validateMotion.location("scene");
            validateSpanLocation = validateMotion.location("span");
            validateCompactFlowLocation = validateMotion.location("compactFlow");
            validatePixelLocation = validateMotion.location("pixel");
            warp = program("interpolate.frag");
            present = program("present.frag");
            // Resolve the stable presentation uniforms once; drawWarp()/prepareImage() run per frame.
            warpBeforeLocation = warp.location("before");
            warpAfterLocation = warp.location("after");
            warpMotionLocation = warp.location("motion");
            warpSceneLocation = warp.location("scene");
            warpReliabilityLocation = warp.location("reliability");
            warpMotionAvailableLocation = warp.location("motionAvailable");
            warpSpanLocation = warp.location("span");
            warpCompactFlowLocation = warp.location("compactFlow");
            warpSourceSizeLocation = warp.location("sourceSize");
            warpPhaseLocation = warp.location("phase");
            warpQualityLocation = warp.location("quality");
            warpHdrLocation = warp.location("hdr");
            warpHdrWindowLocation = warp.location("hdrWindow");
            warpPredictiveLocation = warp.location("predictive");
            presentImageLocation = present.location("image");
            presentHdrLocation = present.location("hdr");
            presentHdrWindowLocation = present.location("hdrWindow");
            GlProgram probeProgram = null, signatureProgram = null;
            // Black/repeat detection is advisory. On a software renderer or a driver
            // with a very small texture limit, avoid two additional shader passes for
            // every captured frame; accepting the frame is safer than adding latency.
            DeviceRenderBudget rendererBudget = DeviceRenderBudget.detect(
                    256, false, 4, textureLimit, rendererName);
            boolean createProbe = useProbe && !rendererBudget.skipFrameProbe(CaptureProfile.NATIVE);
            if (createProbe) {
                try {
                    probeProgram = program("probe.frag");
                    signatureProgram = program("signature.frag");
                } catch (IOException | RuntimeException optionalProbeFailure) {
                    if (egl.isContextLost()) throw optionalProbeFailure;
                    android.util.Log.w("MotionFG", "Optional frame-change probe unavailable; frames will be accepted directly",
                            optionalProbeFailure);
                }
            }
            probe = probeProgram;
            signature = signatureProgram;
            if (signature != null) {
                signatureSourceLocation = signature.location("source");
                signatureTransformLocation = signature.location("transform");
            }
            if (probe != null) {
                probeCurrentFrameLocation = probe.location("currentFrame");
                probePreviousFrameLocation = probe.location("previousFrame");
                probeTestBlackLocation = probe.location("testBlack");
                probeLevelLocation = probe.location("level");
            }
            scratch[0] = 0;
            glGenFramebuffers(1, scratch, 0);
            framebuffer = scratch[0];
            if (framebuffer == 0) throw new IllegalStateException("Could not create the GPU framebuffer");
            if (createProbe && probe != null && signature != null) {
                queries[0] = queries[1] = 0;
                glGenQueries(2, queries, 0);
                signatures[0] = targetTexture(GL_RGBA8, SIGNATURE_WIDTH, SIGNATURE_HEIGHT);
                signatures[1] = targetTexture(GL_RGBA8, SIGNATURE_WIDTH, SIGNATURE_HEIGHT);
                queryTexture = targetTexture(GL_R8, SIGNATURE_WIDTH, SIGNATURE_HEIGHT);
                probeAvailable = queries[0] != 0 && queries[1] != 0
                        && signatures[0] != 0 && signatures[1] != 0 && queryTexture != 0;
                if (!probeAvailable) {
                    deleteTextures(signatures);
                    deleteTextures(new int[] { queryTexture });
                    signatures[0] = signatures[1] = queryTexture = 0;
                    glDeleteQueries(2, queries, 0);
                    queries[0] = queries[1] = 0;
                    clearGlErrors();
                    android.util.Log.w("MotionFG", "Optional frame-change probe buffers unavailable; accepting frames directly");
                }
            }
            if (external) {
                openInput();
            }
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    private GlProgram program(String fragment) throws IOException {
        return new GlProgram(assets, vertex, colorFunctions, fragment, textureState, programState, uniformCounters);
    }

    int width() { return width; }
    int height() { return height; }
    int maxTextureSize() { return textureLimit; }
    String rendererName() { return rendererName; }
    boolean hasMotionAnalysis() { return !motionUnavailable && maxAvailableAdaptiveTier >= 0; }
    int adaptiveTier() { return adaptiveTier; }
    int minPreparedAdaptiveTier() { return Math.max(0, minAvailableAdaptiveTier); }
    int maxPreparedAdaptiveTier() { return Math.max(0, maxAvailableAdaptiveTier); }
    ColorSignal captureSignal() { return lastSignal; }

    void setSdrWhite(int nits) { sdrWhite = nits; }

    /** Enable or disable the isolated MotionFG 1.4 backend on the owning GPU thread. */
    boolean setExperimentalEngineEnabled(boolean enabled) {
        if (!enabled) {
            experimentalEngineRequested = false;
            releaseExperimentalPipeline();
            return true;
        }
        if (egl.mode == GlContext.SCRGB) {
            android.util.Log.w("MotionFG", "Motion FG 1.4 uses the stable renderer for scRGB output; its linear-Rec.2020 path is not enabled");
            experimentalEngineRequested = false;
            releaseExperimentalPipeline();
            return false;
        }
        experimentalEngineRequested = true;
        try {
            ensureExperimentalPrograms();
            if (width > 0 && height > 0) return configureExperimentalPipeline();
            return true; // Geometry is not allocated yet; size() will configure it.
        } catch (IOException | RuntimeException failure) {
            if (failure instanceof RuntimeException) rethrowIfContextLost((RuntimeException) failure);
            disableExperimentalEngine("shader/program setup failed", failure);
            return false;
        }
    }

    boolean experimentalEngineActive() {
        return experimentalEngineRequested && experimentalPipeline != null;
    }

    private void ensureExperimentalPrograms() throws IOException {
        if (enginePyramidProgram == null) enginePyramidProgram = program("engine_pyramid.frag");
        if (engineFlowProgram == null) engineFlowProgram = program("engine_flow.frag");
        if (engineConsistencyProgram == null) engineConsistencyProgram = program("engine_consistency.frag");
        if (engineReconstructionProgram == null) engineReconstructionProgram = program("engine_reconstruct.frag");
    }

    private boolean configureExperimentalPipeline() {
        if (!experimentalEngineRequested || width <= 0 || height <= 0) return false;
        if (egl.mode == GlContext.SCRGB) {
            disableExperimentalEngine("scRGB output is not supported by the 1.4 backend", null);
            return false;
        }
        releaseExperimentalPipeline();
        try {
            GlContext.ensureCurrent(egl, "MotionFG 1.4 pipeline configuration");
            // These lazily-created targets belong only to the stable 1.3 fallback.
            // Reclaim them before the 1.4 preflight so devices with a small GPU
            // budget do not have to hold both luma pyramids at once.
            releaseLegacyLumaTargets();
            long memoryClassBytes = Math.max(0L, (long) deviceBudget.memoryClassMb) * 1024L * 1024L;
            long gpuBudgetBytes = memoryClassBytes > 0L
                    ? Math.max(12L * 1024L * 1024L, Math.min(64L * 1024L * 1024L, memoryClassBytes / 12L))
                    : 32L * 1024L * 1024L;
            long sourcePixelBudget = deviceBudget.capturePixelBudget(processingProfile);
            int preferredTile = processingProfile == CaptureProfile.PERFORMANCE ? 32 : 16;
            EngineGpuFrameMemoryPlan memoryPlan = EngineGpuFrameMemoryPlan.create(
                    width, height, 3, preferredTile, textureLimit,
                    sourcePixelBudget, gpuBudgetBytes);
            experimentalPipeline = EngineGpuFramePipelineFactory.create(
                    egl, memoryPlan, luma, enginePyramidProgram, engineFlowProgram,
                    engineConsistencyProgram, engineReconstructionProgram,
                    textureState, framebufferState, textureLimit, experimentalContextGeneration++);
            if (!experimentalPipeline.canWarmupWithoutBlocking()) {
                releaseExperimentalPipeline();
                disableExperimentalEngine("driver lacks non-blocking GLES 3.0 synchronization support", null);
                return false;
            }
            experimentalCalibratedA = experimentalCalibratedB = 0L;
            android.util.Log.i("MotionFG", "Motion FG 1.4 engine active: "
                    + width + "x" + height + ", renderer=" + rendererName
                    + ", tile=" + memoryPlan.tileSize + ", pyramidLevels="
                    + memoryPlan.pyramidPlan.levelCount() + ", gpuBudget="
                    + memoryPlan.totalBytes + "/" + memoryPlan.budgetBytes);
            return true;
        } catch (RuntimeException failure) {
            rethrowIfContextLost(failure);
            disableExperimentalEngine("GPU resource preflight/allocation failed", failure);
            return false;
        }
    }

    private void releaseExperimentalPipeline() {
        EngineGpuFramePipeline pipeline = experimentalPipeline;
        experimentalPipeline = null;
        experimentalCalibratedA = experimentalCalibratedB = 0L;
        if (pipeline == null) return;
        try {
            pipeline.close();
        } catch (RuntimeException cleanupFailure) {
            if (egl.isContextLost()) throw cleanupFailure;
            android.util.Log.w("MotionFG", "MotionFG 1.4 pipeline cleanup failed", cleanupFailure);
        }
    }

    private void disableExperimentalEngine(String reason, Throwable failure) {
        experimentalEngineRequested = false;
        releaseExperimentalPipeline();
        if (failure == null) android.util.Log.w("MotionFG", "Motion FG 1.4 engine disabled: " + reason);
        else android.util.Log.w("MotionFG", "Motion FG 1.4 engine disabled: " + reason, failure);
    }

    /** Configure device-derived capture/analysis limits before the first source size is allocated. */
    void setDeviceBudget(DeviceRenderBudget budget) {
        if (budget == null) return;
        deviceBudget = budget;
        initialAdaptiveTier = budget.initialTier(processingProfile);
        if (width > 0) {
            rebuildMotionAnalysis();
            if (experimentalEngineRequested) configureExperimentalPipeline();
        }
    }

    /** Switch processing mode in one GPU-thread transaction, without replacing MediaProjection. */
    void setProcessingMode(int nextQuality, CaptureProfile nextProfile) {
        setProcessingMode(nextQuality, nextProfile, true);
    }

    /**
     * When the capture canvas will be resized in the same transaction, defer rebuilding
     * the optical-flow grids until setGeometry() has allocated the new canvas. This
     * avoids allocating and immediately discarding a complete grid at the old size.
     */
    void setProcessingMode(int nextQuality, CaptureProfile nextProfile, boolean rebuildNow) {
        CaptureProfile normalizedProfile = nextProfile == null ? CaptureProfile.NATIVE : nextProfile;
        int normalizedQuality = GenerationModePolicy.motionQuality(normalizedProfile);
        if (quality == normalizedQuality && processingProfile == normalizedProfile) {
            // Re-selecting the active mode must not tear down and recreate every
            // motion texture. If adaptive load shedding is active, reuse the
            // already prepared device-safe baseline grid.
            if (motionAnalysisDirty && width > 0 && rebuildNow) {
                rebuildMotionAnalysis();
            } else if (adaptiveTier != minPreparedAdaptiveTier()) {
                activateMotionGrid(minPreparedAdaptiveTier());
            }
            return;
        }
        quality = normalizedQuality;
        processingProfile = normalizedProfile;
        adaptiveTier = minPreparedAdaptiveTier();
        initialAdaptiveTier = deviceBudget.initialTier(processingProfile);
        motionAnalysisDirty = true;
        if (rebuildNow && width > 0) {
            rebuildMotionAnalysis();
            if (experimentalEngineRequested) configureExperimentalPipeline();
        }
    }

    /**
     * Change internal motion-vector density after sustained GPU overload/headroom.
     * Must be called on the GL-owning thread; no input Surface is recreated.
     */


    int setAdaptiveTier(int nextTier) {
        int highestPrepared = maxPreparedAdaptiveTier();
        int normalized = Math.max(minPreparedAdaptiveTier(), Math.min(highestPrepared, nextTier));
        activateMotionGrid(normalized);
        return adaptiveTier;
    }

    /**
     * Returns averaged submit-to-GPU-fence completion latency since the last
     * drain. It includes command queueing and polling latency, not isolated shader time.
     */
    float takeRenderCompletionLatencyMs() {
        if (completedFenceLatencySamples == 0) return -1f;
        float result = completedFenceLatencyMs;
        completedFenceLatencyMs = -1f;
        completedFenceLatencySamples = 0;
        return result;
    }

    boolean hasPendingRenderFences() {
        return renderFences[0] != 0L || renderFences[1] != 0L;
    }

    /** Current bounded number of submitted render fences awaiting completion. */
    String drainTextureStateSummary() {
        String textureSummary = textureState.drainSummary();
        String programSummary = programState.drainSummary();
        String uniformSummary = uniformCounters.drainSummary();
        String framebufferSummary = framebufferState.drainSummary();
        String memorySummary = textureMemoryStats.drainSummary();
        StringBuilder summary = new StringBuilder();
        appendSummary(summary, textureSummary);
        appendSummary(summary, programSummary);
        appendSummary(summary, uniformSummary);
        appendSummary(summary, framebufferSummary);
        appendSummary(summary, memorySummary);
        return summary.length() == 0 ? null : summary.toString();
    }

    private static void appendSummary(StringBuilder summary, String value) {
        if (value == null) return;
        if (summary.length() > 0) summary.append(' ');
        summary.append(value);
    }

    int pendingRenderFenceCount() {
        return (renderFences[0] != 0L ? 1 : 0) + (renderFences[1] != 0L ? 1 : 0);
    }

    private void rebuildMotionAnalysis() {
        if (width <= 0 || height <= 0) return;
        motionAnalysisDirty = false;
        // Luma is derived only from captured source frames; it does not depend on
        // vector-grid density. Keep that pyramid alive across motion-quality changes.
        releaseMotionGrids();
        motionA = motionB = 0;
        motionUnavailable = false;
        configureMotionGrid();

        int maxTier = GenerationModePolicy.maxAdaptiveTier(processingProfile);
        int startTier = Math.max(0, Math.min(maxTier, initialAdaptiveTier));
        minAvailableAdaptiveTier = -1;
        maxAvailableAdaptiveTier = -1;
        // On constrained hardware, start with a sparse grid instead of first trying
        // to allocate the expensive Native/Performance baseline and failing outright.
        // If a prepared tier cannot fit, continue toward cheaper (higher-numbered) tiers.
        for (int tier = startTier; tier <= maxTier; tier++) {
            MotionGrid grid = new MotionGrid();
            try {
                configureMotionGrid(grid, tier);
                grid.coarseVectors = motionTexture(grid.coarseGridW, grid.coarseGridH);
                grid.fineVectors = motionTexture(grid.fineGridW, grid.fineGridH);
                grid.cut = targetTexture(GL_R8, SCENE_CUT_GRID_WIDTH, SCENE_CUT_GRID_HEIGHT);
                grid.confidence = targetTexture(GL_RG8, grid.fineGridW * 2, grid.fineGridH * 2);
                if (!grid.allocated() || !noGlError()) {
                    throw new AllocationException("Could not preallocate optical-flow grid tier " + tier);
                }
                MotionGrid prepared = motionGrids[tier];
                prepared.coarseVectors = grid.coarseVectors;
                prepared.fineVectors = grid.fineVectors;
                prepared.confidence = grid.confidence;
                prepared.cut = grid.cut;
                prepared.coarseGridW = grid.coarseGridW;
                prepared.coarseGridH = grid.coarseGridH;
                prepared.fineGridW = grid.fineGridW;
                prepared.fineGridH = grid.fineGridH;
                grid.clear(); // Ownership has moved to motionGrids[tier].
                if (minAvailableAdaptiveTier < 0) minAvailableAdaptiveTier = tier;
                maxAvailableAdaptiveTier = tier;
            } catch (RuntimeException allocationFailure) {
                rethrowIfContextLost(allocationFailure);
                deleteTextures(grid.textures());
                grid.clear();
                clearGlErrors();
                android.util.Log.w("MotionFG", "Adaptive motion grid tier " + tier
                        + " unavailable; trying a cheaper tier, prepared range="
                        + minAvailableAdaptiveTier + ".." + maxAvailableAdaptiveTier, allocationFailure);
            }
        }
        if (maxAvailableAdaptiveTier < 0) {
            motionUnavailable = true;
            fineVectors = coarseVectors = confidence = cut = 0;
            fineGridW = fineGridH = coarseGridW = coarseGridH = 0;
            minAvailableAdaptiveTier = -1;
            android.util.Log.w("MotionFG", "Motion analysis unavailable; source-frame presentation remains enabled");
        } else {
            activateMotionGrid(minAvailableAdaptiveTier);
        }
        clearGlErrors();
    }

    private void releaseMotionGrids() {
        for (MotionGrid grid : motionGrids) {
            deleteTextures(grid.textures());
            grid.clear();
        }
        fineVectors = coarseVectors = confidence = cut = 0;
        fineGridW = fineGridH = coarseGridW = coarseGridH = 0;
        minAvailableAdaptiveTier = -1;
        maxAvailableAdaptiveTier = -1;
    }

    private void activateMotionGrid(int requestedTier) {
        if (maxAvailableAdaptiveTier < 0 || minAvailableAdaptiveTier < 0) {
            adaptiveTier = 0;
            fineVectors = coarseVectors = confidence = cut = 0;
            fineGridW = fineGridH = coarseGridW = coarseGridH = 0;
            return;
        }
        int selected = Math.max(minAvailableAdaptiveTier,
                Math.min(maxAvailableAdaptiveTier, requestedTier));
        if (!motionGrids[selected].allocated()) {
            int replacement = -1;
            for (int tier = selected + 1; tier <= maxAvailableAdaptiveTier; tier++) {
                if (motionGrids[tier].allocated()) { replacement = tier; break; }
            }
            if (replacement < 0) {
                for (int tier = selected - 1; tier >= minAvailableAdaptiveTier; tier--) {
                    if (motionGrids[tier].allocated()) { replacement = tier; break; }
                }
            }
            if (replacement < 0) {
                motionUnavailable = true;
                return;
            }
            selected = replacement;
        }
        MotionGrid grid = motionGrids[selected];
        adaptiveTier = selected;
        coarseVectors = grid.coarseVectors;
        fineVectors = grid.fineVectors;
        confidence = grid.confidence;
        cut = grid.cut;
        coarseGridW = grid.coarseGridW;
        coarseGridH = grid.coarseGridH;
        fineGridW = grid.fineGridW;
        fineGridH = grid.fineGridH;
    }

    private void configureMotionGrid() {
        // Bound the analysis pyramid separately from the captured output canvas.
        // Native uses a denser grid and a 1080-pixel short-axis cap. Performance
        // uses a sparse grid at 900px. Adaptive tiers thin only preallocated motion
        // grids; they never rescale the source image or allocate resources mid-pair.
        float analysisCap = deviceBudget.analysisShortSideCap(processingProfile);
        float analysisScale = Math.min(1f, analysisCap / Math.min(width, height));
        motionWidth = Math.max(2, Math.round(width * analysisScale));
        motionHeight = Math.max(2, Math.round(height * analysisScale));
        fineW = ceil(motionWidth, 4);
        fineH = ceil(motionHeight, 4);
        coarseW = ceil(motionWidth, 8);
        coarseH = ceil(motionHeight, 8);
    }

    private void configureMotionGrid(MotionGrid grid, int tier) {
        int coarseStep = GenerationModePolicy.coarseStep(processingProfile, quality, tier);
        int fineStep = GenerationModePolicy.fineStep(processingProfile, quality, tier);
        grid.coarseGridW = ceil(motionWidth, coarseStep);
        grid.coarseGridH = ceil(motionHeight, coarseStep);
        grid.fineGridW = ceil(motionWidth, fineStep);
        grid.fineGridH = ceil(motionHeight, fineStep);
    }

    boolean setGeometry(CaptureGeometry next) {
        if (next.matches(geometry)) {
            if (motionAnalysisDirty) rebuildMotionAnalysis();
            return false;
        }
        if (geometry != null && stream != null) {
            // Use a fresh queue so a buffer from the old rotation cannot use the new crop.
            releaseInput();
            openInput();
        }
        size(next.width, next.height);
        geometry = next;
        if (stream != null) stream.setDefaultBufferSize(next.bufferWidth, next.bufferHeight);
        return true;
    }

    Surface input() { return input; }
    boolean supportsHdrVideoInput() { return externalYuv != null; }
    void onInput(SurfaceTexture.OnFrameAvailableListener listener, Handler handler) {
        SurfaceTexture binding = stream;
        binding.setOnFrameAvailableListener(t -> {
            if (stream == binding) listener.onFrameAvailable(t);
        }, handler);
    }

    private void openInput() {
        scratch[0] = 0;
        glGenTextures(1, scratch, 0);
        externalTexture = scratch[0];
        if (externalTexture == 0) throw new IllegalStateException("Could not create the camera/external texture");
        textureMemoryStats.allocatedExternal(externalTexture);
        parameters(GL_TEXTURE_EXTERNAL_OES, externalTexture);
        stream = new SurfaceTexture(externalTexture);
        input = new Surface(stream);
        lastDataspace = -1;
        lastSignal = ColorSignal.SRGB;
    }

    private void releaseInput() {
        if (stream != null) stream.setOnFrameAvailableListener(null);
        if (input != null) input.release();
        if (stream != null) stream.release();
        if (externalTexture != 0) deleteTextures(new int[] { externalTexture });
        input = null;
        stream = null;
        externalTexture = 0;
    }

    void size(int w, int h) {
        if (w == width && h == height) return;
        if (w < 2 || h < 2) throw new IllegalArgumentException(AppText.get(R.string.invalid_resolution));
        if (w > textureLimit || h > textureLimit) throw new IllegalArgumentException(AppText.get(R.string.resolution_exceeds_the_gpu_limit));

        clearGlErrors();
        releaseSizeResources();
        width = w;
        height = h;
        try {
            for (int i = 0; i < colors.length; i++) {
                colors[i] = texture(colorStorage, w, h);
                if (colors[i] == 0) {
                    throw new AllocationException(AppText.get(R.string.gpu_could_not_allocate_buffers_for)
                            + w + " × " + h);
                }
                fineLuma[i] = coarseLuma[i] = 0;
                lumaCurrent[i] = false;
            }
            target(colors[0], w, h);
            if (!noGlError() || glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                throw new AllocationException(AppText.get(R.string.gpu_could_not_allocate_buffers_for) + w + " × " + h);
            }
        } catch (RuntimeException failure) {
            if (egl.isContextLost()) throw failure;
            releaseSizeResources();
            width = height = 0;
            clearGlErrors();
            if (failure instanceof AllocationException) throw failure;
            throw new AllocationException(AppText.get(R.string.gpu_could_not_allocate_buffers_for)
                    + w + " × " + h + ": " + failure.getMessage());
        }
        if (stream != null && geometry == null) stream.setDefaultBufferSize(w, h);
        rebuildMotionAnalysis();
        if (experimentalEngineRequested) configureExperimentalPipeline();
    }

    private void releaseSizeResources() {
        releaseExperimentalPipeline();
        deleteTextures(colors);
        deleteTextures(fineLuma);
        deleteTextures(coarseLuma);
        for (int i = 0; i < colors.length; i++) {
            colors[i] = fineLuma[i] = coarseLuma[i] = 0;
            lumaCurrent[i] = false;
            frameIds[i] = 0;
            frameArrivalNs[i] = 0L;
        }
        releaseMotionGrids();
        motionUnavailable = false;
        discardProbe();
        for (int i = 0; i < renderFences.length; i++) {
            if (renderFences[i] != 0L) glDeleteSync(renderFences[i]);
            renderFences[i] = 0L;
            renderFenceSubmittedNs[i] = 0L;
        }
        renderFenceIndex = 0;
        completedRenderFrames = 0L;
        completedFenceLatencyMs = -1f;
        completedFenceLatencySamples = 0;
        motionA = motionB = 0;
        motionWidth = motionHeight = 0;
        fineW = fineH = coarseW = coarseH = fineGridW = fineGridH = coarseGridW = coarseGridH = 0;
        sequence = 0;
    }

    private void clearGlErrors() {
        for (int i = 0; i < 16; i++) {
            int error = glGetError();
            if (error == GL_NO_ERROR) return;
            if (error == GlContext.GL_CONTEXT_LOST) throw egl.contextLostFromGl();
        }
    }

    private boolean noGlError() {
        int error = glGetError();
        if (error == GlContext.GL_CONTEXT_LOST) throw egl.contextLostFromGl();
        return error == GL_NO_ERROR;
    }

    private void throwIfContextLost(int error) {
        if (error == GlContext.GL_CONTEXT_LOST) throw egl.contextLostFromGl();
    }

    private void rethrowIfContextLost(RuntimeException error) {
        if (egl.isContextLost()) throw error;
    }

    long latch() {
        stream.updateTexImage();
        stream.getTransformMatrix(matrix);
        if (geometry != null) geometry.cropTransform(matrix);
        return stream.getTimestamp();
    }

    int capture(int slot, ColorSignal supplied, boolean decoder) {
        int space = Build.VERSION.SDK_INT >= 33 ? Api33.getDataSpace(stream) : 0;
        if (space != lastDataspace) {
            lastDataspace = space;
            lastSignal = ColorSignal.capture(space);
        }
        ColorSignal signal = supplied == null ? lastSignal : supplied;
        boolean useYuv = decoder && signal.hdr() && externalYuv != null;
        GlProgram p = useYuv ? externalYuv : externalProgram;
        CaptureLocations locations = useYuv ? externalYuvCaptureLocations : externalCaptureLocations;
        target(colors[slot], width, height);
        p.use();
        p.texture(locations.source, 0, GL_TEXTURE_EXTERNAL_OES, externalTexture);
        p.matrix4(locations.transform, matrix, 0);
        p.integer(locations.transfer, signal.transfer);
        p.integer(locations.gamut, signal.gamut);
        p.integer(locations.hdr, hdr ? 1 : 0);
        p.scalar(locations.sdrWhite, sdrWhite);
        p.integer(locations.limited, signal.limited ? 1 : 0);
        draw();
        lumaCurrent[slot] = false;
        frameIds[slot] = ++sequence;
        frameArrivalNs[slot] = System.nanoTime();
        return colors[slot];
    }

    void demo(int slot, float time) throws IOException {
        if (demoProgram == null) {
            demoProgram = program("demo.frag");
            demoTimeLocation = demoProgram.location("time");
            demoHdrLocation = demoProgram.location("hdr");
            demoSdrWhiteLocation = demoProgram.location("sdrWhite");
        }
        target(colors[slot], width, height);
        demoProgram.use();
        demoProgram.scalar(demoTimeLocation, time);
        demoProgram.integer(demoHdrLocation, hdr ? 1 : 0);
        demoProgram.scalar(demoSdrWhiteLocation, sdrWhite);
        draw();
        lumaCurrent[slot] = false;
        frameIds[slot] = ++sequence;
        frameArrivalNs[slot] = System.nanoTime();
    }

    void submitProbe() {
        if (!probeAvailable) return;
        int current = signatures[signatureIndex];
        target(current, SIGNATURE_WIDTH, SIGNATURE_HEIGHT);
        signature.use();
        signature.texture(signatureSourceLocation, 0, GL_TEXTURE_EXTERNAL_OES, externalTexture);
        signature.matrix4(signatureTransformLocation, matrix, 0);
        draw();

        target(queryTexture, SIGNATURE_WIDTH, SIGNATURE_HEIGHT);
        probe.use();
        probe.texture(probeCurrentFrameLocation, 0, GL_TEXTURE_2D, current);
        probe.texture(probePreviousFrameLocation, 1, GL_TEXTURE_2D, signatures[1 - signatureIndex]);
        glColorMask(false, false, false, false);
        try {
            drawProbeQuery(queries[0], 1, 0.0079f);
            probeHasReference = signatureReady;
            if (probeHasReference) {
                drawProbeQuery(queries[1], 0, 0.0039f);
            }
        } finally {
            // A failed query draw must never leave color writes disabled for later passes.
            glColorMask(true, true, true, true);
        }
        probePending = true;
        glFlush();
    }

    /** Always closes the active query, including when a uniform update or draw fails. */
    private void drawProbeQuery(int query, int testBlack, float level) {
        probe.integer(probeTestBlackLocation, testBlack);
        probe.scalar(probeLevelLocation, level);
        glBeginQuery(GL_ANY_SAMPLES_PASSED, query);
        try {
            draw();
        } finally {
            glEndQuery(GL_ANY_SAMPLES_PASSED);
        }
    }

    int pollProbe() {
        if (!probeAvailable) return NEW_FRAME;
        if (!probePending) return NO_RESULT;
        int last = probeHasReference ? 1 : 0;
        glGetQueryObjectuiv(queries[last], GL_QUERY_RESULT_AVAILABLE, scratch, 0);
        if (scratch[0] == 0) return NO_RESULT;
        probePending = false;
        glGetQueryObjectuiv(queries[0], GL_QUERY_RESULT, scratch, 0);
        if (scratch[0] == 0) return BLACK;
        if (!probeHasReference) return NEW_FRAME;
        glGetQueryObjectuiv(queries[1], GL_QUERY_RESULT, scratch, 0);
        return scratch[0] == 0 ? REPEAT : NEW_FRAME;
    }

    void acceptProbe() {
        if (!probeAvailable) return;
        signatureReady = true;
        signatureIndex = 1 - signatureIndex;
    }

    void discardProbe() {
        probePending = signatureReady = false;
    }

    private void storeLuma(int slot) {
        if (lumaCurrent[slot]) return;
        if (fineLuma[slot] == 0 || coarseLuma[slot] == 0) {
            if (fineLuma[slot] != 0) deleteTextures(new int[] { fineLuma[slot] });
            if (coarseLuma[slot] != 0) deleteTextures(new int[] { coarseLuma[slot] });
            fineLuma[slot] = targetTexture(GL_R8, fineW, fineH);
            coarseLuma[slot] = targetTexture(GL_R8, coarseW, coarseH);
            if (fineLuma[slot] == 0 || coarseLuma[slot] == 0) {
                if (fineLuma[slot] != 0) deleteTextures(new int[] { fineLuma[slot] });
                if (coarseLuma[slot] != 0) deleteTextures(new int[] { coarseLuma[slot] });
                fineLuma[slot] = coarseLuma[slot] = 0;
                throw new AllocationException("Could not allocate motion-analysis luminance textures");
            }
        }
        downsample(colors[slot], fineLuma[slot], fineW, fineH, false);
        downsample(fineLuma[slot], coarseLuma[slot], coarseW, coarseH, true);
        lumaCurrent[slot] = true;
    }

    /** Release the optional 1.3 luma pyramid; estimateLegacy() recreates it lazily. */
    private void releaseLegacyLumaTargets() {
        deleteTextures(fineLuma);
        deleteTextures(coarseLuma);
        for (int i = 0; i < fineLuma.length; i++) {
            fineLuma[i] = coarseLuma[i] = 0;
            lumaCurrent[i] = false;
        }
    }

    private int targetTexture(int format, int w, int h) {
        clearGlErrors();
        int candidate = 0;
        try {
            candidate = texture(format, w, h);
            if (candidate == 0) return 0;
            target(candidate, w, h);
            if (noGlError()
                    && glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
                return candidate;
            }
        } catch (RuntimeException allocationFailure) {
            rethrowIfContextLost(allocationFailure);
            android.util.Log.w("MotionFG", "GPU texture allocation failed for " + w + " × " + h,
                    allocationFailure);
        }
        if (candidate != 0) deleteTextures(new int[] { candidate });
        clearGlErrors();
        return 0;
    }

    private void downsample(int source, int output, int w, int h, boolean monochrome) {
        target(output, w, h);
        luma.use();
        luma.texture(lumaSourceLocation, 0, GL_TEXTURE_2D, source);
        luma.vector(lumaTapLocation, 0.23f / w, 0.23f / h);
        luma.integer(lumaMonochromeLocation, monochrome ? 1 : 0);
        luma.integer(lumaEngineHdrLocation, 0);
        draw();
    }

    /** True when the optional change-signature probe can run on this driver. */
    boolean probeSupported() { return probeAvailable; }

    /**
     * Builds the luminance pyramid of a freshly captured slot while the output timer
     * is still waiting. The pyramid depends only on that slot's own capture, so this
     * cannot disturb the motion field used by the frame currently on screen; it only
     * moves two full-resolution downsample passes off the first reconstructed phase
     * of a pair. Any allocation failure is left for {@link #estimate} to handle, which
     * owns the session-level motion fallback.
     */
    void prefetchLuma(int slot) {
        if (slot < 0 || slot >= fineLuma.length || width <= 0 || height <= 0) return;
        // Motion FG 1.4 extracts the same source pair into its dedicated R8
        // luma targets. Building the legacy pyramid here would submit two extra
        // downsample passes per captured frame that the active engine never reads.
        // If 1.4 is disabled or fails, estimateLegacy() still builds luma on demand.
        if (experimentalEngineRequested && experimentalPipeline != null) return;
        if (lumaCurrent[slot]) return;
        try {
            storeLuma(slot);
            if (!noGlError()) {
                lumaCurrent[slot] = false;
                clearGlErrorsAndInvalidateState();
            }
        } catch (RuntimeException prefetchFailure) {
            rethrowIfContextLost(prefetchFailure);
            lumaCurrent[slot] = false;
            clearGlErrorsAndInvalidateState();
            android.util.Log.w("MotionFG",
                    "Luminance prefetch unavailable; motion estimation will build it on demand",
                    prefetchFailure);
        }
    }

    void estimate(int a, int b) {
        for (int i = 0; i < estimateStageNs.length; i++) estimateStageNs[i] = 0L;
        if (experimentalEngineRequested && experimentalPipeline != null) {
            try {
                long frameA = frameIds[a], frameB = frameIds[b];
                if (experimentalCalibratedA == frameA && experimentalCalibratedB == frameB) return;
                if (experimentalPipeline.timingReady()) {
                    experimentalCalibratedA = frameA;
                    experimentalCalibratedB = frameB;
                    return;
                }
                // Warm-up uses non-blocking timer queries or a zero-timeout GLES 3.0
                // fence poll. The generated calibration texture is deliberately discarded.
                experimentalPipeline.calibratePairAndDiscardSynthetic(
                        colors[a], colors[b],
                        processingProfile == CaptureProfile.PERFORMANCE ? 32 : 48,
                        4, 2, 1, 1.5f, 0.04f, 0.22f, 0.5f);
                experimentalCalibratedA = frameA;
                experimentalCalibratedB = frameB;
                return;
            } catch (RuntimeException calibrationFailure) {
                rethrowIfContextLost(calibrationFailure);
                disableExperimentalEngine("non-blocking warm-up failed", calibrationFailure);
            }
        }
        estimateLegacy(a, b);
    }

    private void estimateLegacy(int a, int b) {
        for (int i = 0; i < estimateStageNs.length; i++) estimateStageNs[i] = 0L;
        if (motionUnavailable || motionA != 0 && motionA == frameIds[a] && motionB == frameIds[b]) return;
        try {
            if (fineVectors == 0 || coarseVectors == 0 || cut == 0 || confidence == 0) {
                throw new AllocationException("No preallocated optical-flow grid is available");
            }
            storeLuma(a);
            storeLuma(b);
            float motionRange = motionRange();
            long stageStartedNs = System.nanoTime();
            target(coarseVectors, coarseGridW, coarseGridH);
            flow.use();
            flow.vector(flowSpanLocation, motionRange / width, motionRange / height);
            flow.integer(flowQualityLocation, quality);
            bindFlow(coarseLuma[a], coarseLuma[b], colors[a], colors[a], 0);
            draw();
            estimateStageNs[0] = System.nanoTime() - stageStartedNs;

            stageStartedNs = System.nanoTime();
            target(cut, SCENE_CUT_GRID_WIDTH, SCENE_CUT_GRID_HEIGHT);
            scene.use();
            scene.texture(sceneBeforeLocation, 0, GL_TEXTURE_2D, coarseLuma[a]);
            scene.texture(sceneAfterLocation, 1, GL_TEXTURE_2D, coarseLuma[b]);
            scene.texture(sceneCoarseMotionLocation, 2, GL_TEXTURE_2D, coarseVectors);
            scene.vector(sceneSpanLocation, motionRange / width, motionRange / height);
            scene.integer(sceneCompactFlowLocation, compactFlowEncoding());
            draw();
            estimateStageNs[1] = System.nanoTime() - stageStartedNs;

            stageStartedNs = System.nanoTime();
            target(fineVectors, fineGridW, fineGridH);
            flow.use();
            bindFlow(fineLuma[a], fineLuma[b], coarseVectors, cut, 1);
            draw();
            estimateStageNs[2] = System.nanoTime() - stageStartedNs;

            stageStartedNs = System.nanoTime();
            target(confidence, fineGridW * 2, fineGridH * 2);
            validateMotion.use();
            validateMotion.texture(validateBeforeLocation, 0, GL_TEXTURE_2D, fineLuma[a]);
            validateMotion.texture(validateAfterLocation, 1, GL_TEXTURE_2D, fineLuma[b]);
            validateMotion.texture(validateMotionLocation, 2, GL_TEXTURE_2D, fineVectors);
            validateMotion.texture(validateSceneLocation, 3, GL_TEXTURE_2D, cut);
            validateMotion.vector(validateSpanLocation, motionRange / width, motionRange / height);
            validateMotion.integer(validateCompactFlowLocation, compactFlowEncoding());
            validateMotion.vector(validatePixelLocation, 1f / fineW, 1f / fineH);
            draw();
            estimateStageNs[3] = System.nanoTime() - stageStartedNs;
            if (!noGlError()) throw new AllocationException("Optical-flow GPU pass failed");
            motionA = frameIds[a];
            motionB = frameIds[b];
        } catch (RuntimeException motionFailure) {
            rethrowIfContextLost(motionFailure);
            deleteTextures(new int[] { fineLuma[a], coarseLuma[a], fineLuma[b], coarseLuma[b] });
            releaseMotionGrids();
            fineLuma[a] = coarseLuma[a] = fineLuma[b] = coarseLuma[b] = 0;
            lumaCurrent[a] = lumaCurrent[b] = false;
            motionA = motionB = 0;
            motionUnavailable = true;
            clearGlErrorsAndInvalidateState();
            android.util.Log.w("MotionFG", "Motion estimation unavailable at this capture size; "
                    + "showing the nearest source frame instead of invalid interpolation", motionFailure);
        }
    }

    long takeEstimateStageNs(int stage) {
        if (stage < 0 || stage >= estimateStageNs.length) return 0L;
        long result = estimateStageNs[stage];
        estimateStageNs[stage] = 0L;
        return result;
    }

    /** CPU time spent configuring and submitting the interpolation draw; not GPU execution time. */
    long takeWarpSubmitNs() {
        long result = warpSubmitNs;
        warpSubmitNs = 0L;
        return result;
    }

    private int motionTexture(int w, int h) {
        if (halfFlow) {
            int candidate = targetTexture(GL_RGBA16F, w, h);
            if (candidate != 0) return candidate;
            halfFlow = false;
        }
        return targetTexture(GL_RGBA8, w, h);
    }

    private float motionRange() {
        return SPAN * Math.max(1f, Math.min(width, height) / 720f);
    }

    private void bindFlow(int a, int b, int previous, int cutMap, int refine) {
        flow.texture(flowBeforeLocation, 0, GL_TEXTURE_2D, a);
        flow.texture(flowAfterLocation, 1, GL_TEXTURE_2D, b);
        flow.texture(flowPriorLocation, 2, GL_TEXTURE_2D, previous);
        flow.texture(flowSceneLocation, 3, GL_TEXTURE_2D, cutMap);
        flow.integer(flowRefineLocation, refine);
        flow.integer(flowCompactFlowLocation, compactFlowEncoding());
    }

    /**
     * RGBA16F stores motion vectors directly. On drivers where renderable
     * half-float targets are unavailable, RGBA8 uses a reversible companded
     * encoding in the shaders to preserve more precision around small motion.
     */
    private int compactFlowEncoding() { return halfFlow ? 0 : 1; }

    /** Isolates a failed reconstruction pass from the source-frame presenter. */
    private boolean drawWarpSafely(int first, int second, float phase, int outputMode, boolean prediction) {
        try {
            drawWarp(first, second, phase, outputMode, prediction);
            int error = glGetError();
            throwIfContextLost(error);
            if (error != GL_NO_ERROR) {
                throw new IllegalStateException("Interpolation pass failed (GL 0x"
                        + Integer.toHexString(error) + ")");
            }
            return true;
        } catch (RuntimeException failure) {
            rethrowIfContextLost(failure);
            handleWarpFailure(failure);
            return false;
        }
    }

    private void handleWarpFailure(RuntimeException failure) {
        clearGlErrorsAndInvalidateState();
        disableMotionForReconstruction();
        android.util.Log.w("MotionFG", "Motion reconstruction failed; "
                + "continuing with the latest genuine source frame", failure);
    }

    /**
     * A failed GLES command can leave the renderer's command caches ahead of the
     * actual driver state. Force the next fallback pass to bind every dependency again.
     */
    private void clearGlErrorsAndInvalidateState() {
        clearGlErrors();
        invalidateGlStateCaches();
    }

    private void invalidateGlStateCaches() {
        framebufferState.invalidateAll();
        textureState.invalidateAll();
        programState.invalidateAll();
        invalidateUniformState(externalProgram);
        invalidateUniformState(externalYuv);
        invalidateUniformState(luma);
        invalidateUniformState(flow);
        invalidateUniformState(scene);
        invalidateUniformState(validateMotion);
        invalidateUniformState(warp);
        invalidateUniformState(present);
        invalidateUniformState(probe);
        invalidateUniformState(signature);
        invalidateUniformState(demoProgram);
        invalidateUniformState(enginePyramidProgram);
        invalidateUniformState(engineFlowProgram);
        invalidateUniformState(engineConsistencyProgram);
        invalidateUniformState(engineReconstructionProgram);
    }

    private static void invalidateUniformState(GlProgram program) {
        if (program != null) program.invalidateUniformState();
    }

    /** Draw the bidirectionally reconstructed frame directly to the active target. */
    private void drawWarp(int first, int second, float t, int outputMode, boolean prediction) {
        long startedNs = System.nanoTime();
        try {
            warp.use();
            warp.texture(warpBeforeLocation, 0, GL_TEXTURE_2D, first);
            warp.texture(warpAfterLocation, 1, GL_TEXTURE_2D, second);
            warp.integer(warpMotionAvailableLocation, motionUnavailable ? 0 : 1);
            if (!motionUnavailable) {
                warp.texture(warpMotionLocation, 2, GL_TEXTURE_2D, fineVectors);
                warp.texture(warpSceneLocation, 3, GL_TEXTURE_2D, cut);
                warp.texture(warpReliabilityLocation, 4, GL_TEXTURE_2D, confidence);
                float motionRange = motionRange();
                warp.vector(warpSpanLocation, motionRange / width, motionRange / height);
                warp.integer(warpCompactFlowLocation, compactFlowEncoding());
            }
            warp.vector(warpSourceSizeLocation, width, height);
            warp.scalar(warpPhaseLocation, t);
            warp.integer(warpQualityLocation, quality);
            warp.integer(warpHdrLocation, hdr ? 1 : 0);
            warp.integer(warpHdrWindowLocation, outputMode);
            warp.integer(warpPredictiveLocation, prediction ? 1 : 0);
            draw();
        } finally {
            warpSubmitNs = System.nanoTime() - startedNs;
        }
    }

    private void disableMotionForReconstruction() {
        motionUnavailable = true;
        motionA = motionB = 0;
    }

    void disableMotionForSession() {
        motionUnavailable = true;
    }

    /** Draw the newest genuine captured frame if an interpolation shader/pass fails. */
    void outputSourceOnly(int slot, int w, int h, boolean staged) {
        clearGlErrors();
        if (staged) {
            if (stage[0] == 0) throw new IllegalStateException("Presentation stage is unavailable");
            target(stage[0], w, h);
        } else {
            bindDefaultFramebuffer(w, h);
        }
        prepareImage(colors[slot], egl.mode);
        draw();
        int error = glGetError();
        throwIfContextLost(error);
        if (error != GL_NO_ERROR) {
            throw new IllegalStateException("Safe source-frame output failed (GL 0x"
                    + Integer.toHexString(error) + ")");
        }
    }

    /** End the timing-poll reuse window for the current MotionEngine draw tick. */
    void finishTimingPollCycle() {
        EngineGpuFramePipeline pipeline = experimentalPipeline;
        if (pipeline != null) pipeline.finishTimingPollCycle();
    }

    void output(int prior, int slot, float phase, int w, int h, boolean staged,
            boolean immediate) {
        long now = System.nanoTime();
        output(prior, slot, phase, w, h, staged, immediate,
                now + 16_666_667L, 250_000_000L);
    }

    void output(int prior, int slot, float phase, int w, int h, boolean staged,
            boolean immediate, long presentationDeadlineNs, long maxSourceAgeNs) {
        warpSubmitNs = 0L;
        clearGlErrors();
        outputInternal(prior, slot, phase, w, h, staged, immediate,
                presentationDeadlineNs, maxSourceAgeNs);
        int error = glGetError();
        throwIfContextLost(error);
        if (error != GL_NO_ERROR) {
            throw new IllegalStateException("Frame reconstruction GPU pass failed (GL 0x"
                    + Integer.toHexString(error) + ")");
        }
    }

    private void outputInternal(int prior, int slot, float phase, int w, int h,
            boolean staged, boolean immediate, long presentationDeadlineNs, long maxSourceAgeNs) {
        if (staged) {
            if (stage[0] == 0) throw new IllegalStateException("Presentation stage is unavailable");
            target(stage[0], w, h);
        } else {
            bindDefaultFramebuffer(w, h);
        }

        boolean generated = phase < 1f && prior >= 0 && prior < colors.length;
        boolean legacyEstimateSubmitted = false;
        if (generated && experimentalEngineRequested && experimentalPipeline != null) {
            int engineResult = drawExperimentalSafely(prior, slot, phase, w, h, staged,
                    presentationDeadlineNs, maxSourceAgeNs);
            if (engineResult == 1) return;
            if (engineResult == 0) {
                prepareImage(colors[slot], egl.mode);
                draw();
                return;
            }
            // On a backend fault or unsupported HDR target, disable the 1.4 engine
            // and rebuild the stable 1.3.0 motion field for this pair.
            estimateLegacy(prior, slot);
            legacyEstimateSubmitted = true;
        }
        if (generated && (motionA != frameIds[prior] || motionB != frameIds[slot])) {
            // The 1.4 engine may have owned warm-up for this pair without producing
            // legacy vectors. Recompute the exact pair before an opt-out or fallback
            // frame reaches the stable 1.3.0 renderer.
            estimateLegacy(prior, slot);
            legacyEstimateSubmitted = true;
        }
        if (legacyEstimateSubmitted) {
            // estimateLegacy renders into its own analysis FBOs. Restore the actual
            // presentation target before the legacy warp writes the reconstructed frame.
            if (staged) target(stage[0], w, h);
            else bindDefaultFramebuffer(w, h);
        }
        if (generated) {
            if (!drawWarpSafely(colors[prior], colors[slot], phase, egl.mode, immediate)) {
                // A failed warp never poisons the session: show the latest real
                // capture with the fixed-function linear sampler instead.
                prepareImage(colors[slot], egl.mode);
                draw();
            }
        } else {
            prepareImage(colors[slot], egl.mode);
            draw();
        }
    }

    /**
     * Return 1 when the experimental frame was drawn, 0 when a genuine source frame
     * must be shown for warm-up/deadline safety, and -1 when the legacy renderer should
     * take over after the experimental backend was disabled.
     */
    private int drawExperimentalSafely(int prior, int slot, float phase, int w, int h,
            boolean staged, long presentationDeadlineNs, long maxSourceAgeNs) {
        long startedNs = System.nanoTime();
        try {
            EngineGpuFramePipeline pipeline = experimentalPipeline;
            if (pipeline == null) return -1;
            // The optical-flow pair is only as fresh as its older source frame.
            // Checking slot alone would admit a stale prior frame after capture stalls.
            long oldestSourceTimestampNs = Math.min(frameArrivalNs[prior], frameArrivalNs[slot]);
            EngineGpuFramePipeline.Result result = pipeline.buildRealtime(
                    startedNs, presentationDeadlineNs, oldestSourceTimestampNs, maxSourceAgeNs,
                    1_500_000L, 1_500_000L,
                    colors[prior], colors[slot],
                    processingProfile == CaptureProfile.PERFORMANCE ? 32 : 48,
                    4, 2, 1, 1.5f, 0.04f, 0.22f, phase);
            if (!result.syntheticOutputReady()) {
                warpSubmitNs = System.nanoTime() - startedNs;
                return 0;
            }
            if (egl.mode != GlContext.SDR && !result.usesHalfFloatOutput()) {
                disableExperimentalEngine("HDR reconstruction target is not half-float renderable", null);
                return -1;
            }
            // The engine renders into its private reusable FBO. Rebind the actual
            // presentation target before sampling that texture into the EGL surface.
            if (staged) {
                if (stage[0] == 0) throw new IllegalStateException("Presentation stage is unavailable");
                target(stage[0], w, h);
            } else {
                bindDefaultFramebuffer(w, h);
            }
            prepareImage(result.outputTexture(), egl.mode);
            draw();
            int error = glGetError();
            throwIfContextLost(error);
            if (error != GL_NO_ERROR) {
                throw new IllegalStateException("MotionFG 1.4 presentation failed (GL 0x"
                        + Integer.toHexString(error) + ")");
            }
            warpSubmitNs = System.nanoTime() - startedNs;
            return 1;
        } catch (RuntimeException failure) {
            rethrowIfContextLost(failure);
            disableExperimentalEngine("frame-generation submission failed", failure);
            warpSubmitNs = System.nanoTime() - startedNs;
            return -1;
        }
    }

    boolean ensureStage(int w, int h) {
        if (stageSize.matches(w, h)) return stage[0] != 0;
        discardStage();
        int format = egl.mode == GlContext.SCRGB ? GL_RGBA16F : colorStorage;
        clearGlErrors();
        try {
            stage[0] = texture(format, w, h);
            if (stage[0] != 0) target(stage[0], w, h);
            if (stage[0] != 0 && noGlError()
                    && glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
                stageSize.commit(w, h);
                return true;
            }
        } catch (RuntimeException allocationFailure) {
            rethrowIfContextLost(allocationFailure);
            android.util.Log.w("MotionFG", "Could not allocate presentation stage; using direct output",
                    allocationFailure);
        }
        deleteTextures(stage);
        stage[0] = 0;
        stageSize.invalidate();
        clearGlErrorsAndInvalidateState();
        return false;
    }

    private boolean pollRenderFence(int index) {
        long fence = renderFences[index];
        if (fence == 0L) return true;

        int result = glClientWaitSync(fence, 0, 0L);
        if (result == GL_TIMEOUT_EXPIRED) return false;
        boolean trustworthyCompletionSample = true;
        if (result == GL_WAIT_FAILED) {
            trustworthyCompletionSample = false;
            int error = glGetError();
            throwIfContextLost(error);
            android.util.Log.w("MotionFG", "GPU fence wait failed (GL 0x"
                    + Integer.toHexString(error) + "); forcing completion for safe buffer reuse");
            // This path is exceptional. A blocking completion is safer than reusing
            // textures while the driver may still be writing them.
            glFinish();
        } else if (result != GL_ALREADY_SIGNALED && result != GL_CONDITION_SATISFIED) {
            trustworthyCompletionSample = false;
            android.util.Log.w("MotionFG", "Unexpected GPU fence status 0x"
                    + Integer.toHexString(result) + "; forcing completion");
            glFinish();
        }

        glDeleteSync(fence);
        renderFences[index] = 0L;
        completedRenderFrames++;
        long submittedNs = renderFenceSubmittedNs[index];
        renderFenceSubmittedNs[index] = 0L;
        if (trustworthyCompletionSample && submittedNs > 0L) {
            long elapsedNs = System.nanoTime() - submittedNs;
            // Long stalls are handled by the renderer watchdog; ignore them here
            // rather than letting one context-loss/recovery event poison the EMA.
            if (elapsedNs > 0L && elapsedNs <= 500_000_000L) {
                float sampleMs = elapsedNs / 1_000_000f;
                if (completedFenceLatencySamples == 0) {
                    completedFenceLatencyMs = sampleMs;
                } else {
                    completedFenceLatencyMs += (sampleMs - completedFenceLatencyMs)
                            / (completedFenceLatencySamples + 1f);
                }
                completedFenceLatencySamples++;
            }
        }
        return true;
    }

    /**
     * Checks whether the next render-fence slot is reusable. Call after
     * pollCompletedRenderFrames() on the owning GL thread; this method must not
     * issue a second driver wait for a fence already polled in the current tick.
     */
    boolean renderAvailable() {
        return renderFences[renderFenceIndex] == 0L;
    }

    /** Poll both in-flight slots so the FPS meter does not depend on another draw. */
    void pollCompletedRenderFrames() {
        pollRenderFence(0);
        pollRenderFence(1);
    }

    /** Number of render submissions whose GPU work has completed since the last drain. */
    int takeCompletedRenderFrames() {
        int completed = (int) Math.min(Integer.MAX_VALUE, completedRenderFrames);
        completedRenderFrames = 0L;
        return completed;
    }

    void frameDrawn() {
        long fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        if (fence == 0L) {
            int error = glGetError();
            throwIfContextLost(error);
            android.util.Log.w("MotionFG", "Could not create GPU completion fence (GL 0x"
                    + Integer.toHexString(error) + "); using a synchronous fallback");
            glFinish();
            renderFenceSubmittedNs[renderFenceIndex] = 0L;
            completedRenderFrames++;
        } else {
            renderFences[renderFenceIndex] = fence;
            renderFenceSubmittedNs[renderFenceIndex] = System.nanoTime();
        }
        renderFenceIndex ^= 1;
        // Make the fence visible to the driver without waiting for a future swap.
        glFlush();
    }

    void copyStage() {
        bindDefaultFramebuffer(stageSize.width(), stageSize.height());
        prepareImage(stage[0], GlContext.RAW);
        draw();
    }

    void discardStage() {
        if (stage[0] != 0) deleteTextures(stage);
        stage[0] = 0;
        stageSize.invalidate();
    }

    private void prepareImage(int tex, int outputMode) {
        present.use();
        present.texture(presentImageLocation, 0, GL_TEXTURE_2D, tex);
        present.integer(presentHdrLocation, hdr ? 1 : 0);
        present.integer(presentHdrWindowLocation, outputMode);
    }

    /** Bind/attach/resize only when the GL state actually changes. GL-thread only. */
    void target(int texture, int w, int h) {
        if (framebufferState.needsFramebufferBind(framebuffer)) {
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            framebufferState.markFramebufferBound(framebuffer);
        }
        if (framebufferState.needsColorAttachment(texture)) {
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
            framebufferState.markColorAttached(texture);
        }
        if (framebufferState.needsViewport(w, h)) {
            glViewport(0, 0, w, h);
            framebufferState.markViewport(w, h);
        }
    }

    /** Return to the EGL window/default framebuffer without redundant state changes. */
    private void bindDefaultFramebuffer(int w, int h) {
        if (framebufferState.needsFramebufferBind(0)) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            framebufferState.markFramebufferBound(0);
        }
        if (framebufferState.needsViewport(w, h)) {
            glViewport(0, 0, w, h);
            framebufferState.markViewport(w, h);
        }
    }

    int texture(int format, int w, int h) {
        scratch[0] = 0;
        glGenTextures(1, scratch, 0);
        int id = scratch[0];
        if (id == 0) return 0;
        parameters(GL_TEXTURE_2D, id);
        glTexStorage2D(GL_TEXTURE_2D, 1, format, w, h);
        int bytesPerPixel = textureBytesPerPixel(format);
        if (bytesPerPixel > 0) textureMemoryStats.allocated2d(id, w, h, bytesPerPixel);
        else textureMemoryStats.unknownFormatAllocation(id);
        return id;
    }

    private static int textureBytesPerPixel(int format) {
        switch (format) {
            case GL_R8: return 1;
            case GL_RG8: return 2;
            case GL_RGBA8:
            case GL_RGB10_A2: return 4;
            case GL_RGBA16F: return 8;
            default: return 0;
        }
    }

    private void parameters(int type, int id) {
        if (textureState.needsActivate(0)) {
            glActiveTexture(GL_TEXTURE0);
            textureState.markActivated(0);
        }
        if (textureState.needsBind(0, type, id)) {
            glBindTexture(type, id);
            textureState.markBound(0, type, id);
        }
        glTexParameteri(type, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(type, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(type, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(type, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }

    private void deleteTextures(int[] ids) {
        if (ids == null || ids.length == 0) return;
        for (int id : ids) {
            if (id != 0) {
                framebufferState.invalidateTexture(id);
                textureState.invalidateTexture(id);
            }
        }
        glDeleteTextures(ids.length, ids, 0);
        for (int id : ids) {
            if (id != 0) textureMemoryStats.deleted(id);
        }
    }

    private static int ceil(int value, int grid) { return (value + grid - 1) / grid; }
    static void draw() { glDrawArrays(GL_TRIANGLES, 0, 3); }

    // SurfaceTexture.getDataSpace() is API 33; isolate it so API 30-32 can load this class.
    private static final class Api33 {
        static int getDataSpace(SurfaceTexture texture) { return texture.getDataSpace(); }
    }

    @Override public void close() {
        try {
            // A context can be lost asynchronously between the last render checkpoint
            // and teardown. Consume one pending error before deciding whether GL deletes
            // are still legal; never issue resource deletion commands to a lost context.
            if (!egl.isContextLost() && glGetError() == GlContext.GL_CONTEXT_LOST) {
                egl.markContextLostFromGl();
            }
            releaseExperimentalPipeline();
            if (egl.isContextLost()) {
                // EGL_CONTEXT_LOST invalidates all GL objects owned by this context.
                // Release Java/native Surface wrappers, but do not issue more GL commands.
                if (stream != null) stream.setOnFrameAvailableListener(null);
                if (input != null) input.release();
                if (stream != null) stream.release();
                input = null;
                stream = null;
                externalTexture = 0;
                stage[0] = 0;
                stageSize.invalidate();
            } else {
                releaseInput();
                releaseSizeResources();
                discardStage();
            }
        } finally {
            textureState.invalidateAll();
            framebufferState.invalidateAll();
            textureMemoryStats.invalidateAll();
            programState.invalidateAll();
            egl.close();
        }
    }
}
