package dev.lsiwo.motionfg;

import android.content.Intent;
import android.content.SharedPreferences;

final class RenderSettings {
    static final String FACTOR = "factor";
    static final String MOTION = "motion_quality";
    static final String HDR = "hdr_output";
    static final String PROFILE = "capture_profile";
    static final String CANVAS_WIDTH = "capture_width";
    static final String CANVAS_HEIGHT = "capture_height";
    static final String LOW_LATENCY = "low_latency";
    static final String SDR_WHITE = "sdr_white";
    static final String ADAPTIVE = "adaptive_generation";
    static final String TARGET_FPS = "target_output_fps";
    static final String VSYNC = "force_vsync";
    static final String SPATIAL_SR = "spatial_sr_preview";
    // Retained preference key keeps RC opt-outs compatible with the stable release.
    static final String EXPERIMENTAL_ENGINE = "experimental_motionfg_engine_14";
    static final boolean DEFAULT_ENGINE_ENABLED = true;
    static final int DEFAULT_WHITE = 203;
    static final int DEFAULT_TARGET_FPS = 120;
    static final int MIN_TARGET_FPS = AdaptiveBudgetPolicy.MIN_FPS;
    static final int MAX_TARGET_FPS = AdaptiveBudgetPolicy.MAX_FPS;
    static final int MIN_CANVAS = 160, MAX_CANVAS = 16384;
    static final int MAX_GENERATED_FRAMES = GenerationLimits.MAX_GENERATED_FRAMES;
    static final int MAX_FACTOR = GenerationLimits.MAX_FACTOR;
    static final int LEGACY_FAST = 0, LEGACY_PRECISE = 1;
    static final int SDR = 0, HDR10 = 1;

    final int fps, factor, motion, hdr, sdrWhite, canvasWidth, canvasHeight, targetFps;
    final boolean counter, lowLatency, adaptive, vsync, experimentalEngine, spatialSr;
    final CaptureProfile profile;

    RenderSettings(int fps, int factor, int motion, int hdr,
            boolean counter, CaptureProfile profile, int canvasWidth, int canvasHeight,
            boolean lowLatency, int sdrWhite, boolean adaptive, int targetFps) {
        this(fps, factor, motion, hdr, counter, profile, canvasWidth, canvasHeight,
                lowLatency, sdrWhite, adaptive, targetFps, false, DEFAULT_ENGINE_ENABLED);
    }

    RenderSettings(int fps, int factor, int motion, int hdr,
            boolean counter, CaptureProfile profile, int canvasWidth, int canvasHeight,
            boolean lowLatency, int sdrWhite, boolean adaptive, int targetFps, boolean vsync) {
        this(fps, factor, motion, hdr, counter, profile, canvasWidth, canvasHeight,
                lowLatency, sdrWhite, adaptive, targetFps, vsync, DEFAULT_ENGINE_ENABLED);
    }

    RenderSettings(int fps, int factor, int motion, int hdr,
            boolean counter, CaptureProfile profile, int canvasWidth, int canvasHeight,
            boolean lowLatency, int sdrWhite, boolean adaptive, int targetFps,
            boolean vsync, boolean experimentalEngine) {
        this(fps,factor,motion,hdr,counter,profile,canvasWidth,canvasHeight,lowLatency,sdrWhite,adaptive,targetFps,
                vsync,experimentalEngine,false);
    }

    RenderSettings(int fps, int factor, int motion, int hdr,
            boolean counter, CaptureProfile profile, int canvasWidth, int canvasHeight,
            boolean lowLatency, int sdrWhite, boolean adaptive, int targetFps,
            boolean vsync, boolean experimentalEngine, boolean spatialSr) {
        this.spatialSr=spatialSr;
        this.fps = fps == 0 || fps == 24 || fps == 30 || fps == 45
                || fps == 60 || fps == 90 || fps == 120 ? fps : 30;
        this.factor = Math.max(1, Math.min(MAX_FACTOR, factor));
        this.profile = profile == null ? CaptureProfile.NATIVE : profile;
        // The user selects one integrated mode. Motion-analysis complexity is derived
        // from it so stale/legacy FAST-vs-Precise preferences cannot contradict the mode.
        this.motion = GenerationModePolicy.motionQuality(this.profile);
        this.hdr = hdr == HDR10 ? HDR10 : SDR;
        this.counter = counter;
        boolean custom = legalDimension(canvasWidth) && legalDimension(canvasHeight);
        this.canvasWidth = custom ? canvasWidth : 0;
        this.canvasHeight = custom ? canvasHeight : 0;
        this.lowLatency = lowLatency;
        this.sdrWhite = Math.max(100, Math.min(300, sdrWhite));
        this.adaptive = adaptive;
        this.targetFps = legalTarget(targetFps) ? targetFps : DEFAULT_TARGET_FPS;
        this.vsync = vsync;
        this.experimentalEngine = experimentalEngine;
    }

    int profileId() { return profile.persistedId(); }

    static boolean legalDimension(int value) { return value >= MIN_CANVAS && value <= MAX_CANVAS; }
    /** Adaptive targets accept every integer rate in range, not a fixed product menu. */
    static boolean legalTarget(int value) {
        return value >= MIN_TARGET_FPS && value <= MAX_TARGET_FPS;
    }

    static RenderSettings read(SharedPreferences p) {
        int fallback = CaptureProfile.NATIVE_ID;
        CaptureProfile profile = CaptureProfile.at(p.getInt(PROFILE, fallback));
        return new RenderSettings(p.getInt(CaptureService.FPS, 0), p.getInt(FACTOR, 2),
                p.getInt(MOTION, LEGACY_PRECISE), p.getInt(HDR, SDR),
                p.getBoolean(CaptureService.COUNTER, true), profile, p.getInt(CANVAS_WIDTH, 0),
                p.getInt(CANVAS_HEIGHT, 0), p.getBoolean(LOW_LATENCY, true),
                p.getInt(SDR_WHITE, DEFAULT_WHITE), p.getBoolean(ADAPTIVE, true),
                p.getInt(TARGET_FPS, DEFAULT_TARGET_FPS), p.getBoolean(VSYNC, false),
                p.getBoolean(EXPERIMENTAL_ENGINE, DEFAULT_ENGINE_ENABLED), p.getBoolean(SPATIAL_SR,false));
    }

    static RenderSettings fromIntent(Intent i) {
        CaptureProfile profile = CaptureProfile.at(i.getIntExtra(PROFILE, CaptureProfile.NATIVE_ID));
        return new RenderSettings(i.getIntExtra(CaptureService.FPS, 0), i.getIntExtra(FACTOR, 2),
                i.getIntExtra(MOTION, LEGACY_PRECISE), i.getIntExtra(HDR, SDR),
                i.getBooleanExtra(CaptureService.COUNTER, true), profile,
                i.getIntExtra(CANVAS_WIDTH, 0), i.getIntExtra(CANVAS_HEIGHT, 0),
                i.getBooleanExtra(LOW_LATENCY, true), i.getIntExtra(SDR_WHITE, DEFAULT_WHITE),
                i.getBooleanExtra(ADAPTIVE, true), i.getIntExtra(TARGET_FPS, DEFAULT_TARGET_FPS),
                i.getBooleanExtra(VSYNC, false), i.getBooleanExtra(EXPERIMENTAL_ENGINE, DEFAULT_ENGINE_ENABLED), i.getBooleanExtra(SPATIAL_SR,false));
    }

    Intent put(Intent i) {
        return i.putExtra(CaptureService.FPS, fps).putExtra(FACTOR, factor).putExtra(MOTION, motion)
                .putExtra(HDR, hdr).putExtra(CaptureService.COUNTER, counter)
                .putExtra(PROFILE, profile.persistedId()).putExtra(CANVAS_WIDTH, canvasWidth)
                .putExtra(CANVAS_HEIGHT, canvasHeight).putExtra(LOW_LATENCY, lowLatency)
                .putExtra(SDR_WHITE, sdrWhite).putExtra(ADAPTIVE, adaptive).putExtra(TARGET_FPS, targetFps)
                .putExtra(VSYNC, vsync).putExtra(EXPERIMENTAL_ENGINE, experimentalEngine).putExtra(SPATIAL_SR,spatialSr);
    }

    static String meter(int game, int output) {
        return game + " / " + output + " FPS";
    }
}
