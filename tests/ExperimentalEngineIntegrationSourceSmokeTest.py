#!/usr/bin/env python3
"""Source contract for the default-on Motion FG 1.4 renderer integration."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
def read(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")

SETTINGS = read("app/java/dev/lsiwo/motionfg/RenderSettings.java")
ACTIVITY = read("app/kotlin/dev/lsiwo/motionfg/MainActivity.kt")
UI = read("app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt")
ENGINE = read("app/java/dev/lsiwo/motionfg/MotionEngine.java")
SERVICE = read("app/java/dev/lsiwo/motionfg/CaptureService.java")
VIDEO = read("app/java/dev/lsiwo/motionfg/GlVideo.java")
PIPELINE = read("app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java")
FACTORY = read("app/java/dev/lsiwo/motionfg/EngineGpuFramePipelineFactory.java")
LUMA_PAIR = read("app/java/dev/lsiwo/motionfg/EngineGpuLumaPair.java")
LUMA_SHADER = read("app/assets/shaders/luma.frag")

def require(source: str, token: str, description: str) -> None:
    if token not in source:
        raise SystemExit(f"Experimental engine integration guard failed: {description}; missing {token!r}")

# The production backend defaults on and its setting survives preferences/service intent round-trips.
require(SETTINGS, 'static final String EXPERIMENTAL_ENGINE = "experimental_motionfg_engine_14"', "preference key")
require(SETTINGS, "static final boolean DEFAULT_ENGINE_ENABLED = true", "production engine default is enabled")
require(SETTINGS, "p.getBoolean(EXPERIMENTAL_ENGINE, DEFAULT_ENGINE_ENABLED)", "preferences default to the production engine")
require(SETTINGS, "i.getBooleanExtra(EXPERIMENTAL_ENGINE, DEFAULT_ENGINE_ENABLED)", "service intents default to the production engine")
require(SETTINGS, "targetFps, false, DEFAULT_ENGINE_ENABLED);", "legacy constructor defaults to the production engine")
require(SETTINGS, "targetFps, vsync, DEFAULT_ENGINE_ENABLED);", "VSync constructor defaults to the production engine")
require(SETTINGS, ".putExtra(VSYNC, vsync).putExtra(EXPERIMENTAL_ENGINE, experimentalEngine)", "engine setting intent round-trip")
require(ACTIVITY, "experimentalEngine = settings.experimentalEngine", "activity state binding")
require(UI, "RenderSettings.EXPERIMENTAL_ENGINE", "user-facing engine switch")
require(UI, "state.experimentalEngine", "controlled switch state")

# Both cold start and active-session preference changes must reach the GPU thread.
require(ENGINE, "experimentalEngineEnabled = settings.experimentalEngine && !demo", "session startup setting")
require(ENGINE, "if (experimentalEngineEnabled && !gpu.setExperimentalEngineEnabled(true))", "initial EGL context setup")
require(ENGINE, "changed.experimentalEngine && !demo", "live settings update")
require(ENGINE, "gpu.setExperimentalEngineEnabled(experimentalEngineEnabled)", "live backend switch")
require(ENGINE, "GPU context recovered", "context recovery path")
require(ENGINE, "presentStartedNs + frameBudgetNs, maxSourceAgeNs", "absolute output deadline propagation")
require(VIDEO, "Math.min(frameArrivalNs[prior], frameArrivalNs[slot])", "source-pair age uses the oldest capture timestamp")
require(VIDEO, "oldestSourceTimestampNs, maxSourceAgeNs", "reject a stale prior frame even when the current slot is fresh")
require(SERVICE, "changed.experimentalEngine", "persist preview state during live settings updates")
require(SERVICE, "settings.vsync, settings.experimentalEngine, settings.spatialSr)", "retain preview setting on counter updates")
require(SERVICE, "changed.vsync,\n                    changed.experimentalEngine, changed.spatialSr)", "retain preview setting when capture resource changes are deferred")
require(SERVICE, ".putBoolean(RenderSettings.EXPERIMENTAL_ENGINE, changed.experimentalEngine)", "persist engine on/off choice for the next session")

# GlVideo owns all experimental GL resources and keeps the 1.3.0 renderer as rollback.
require(VIDEO, "boolean setExperimentalEngineEnabled(boolean enabled)", "GPU-thread-only backend switch")
require(VIDEO, "EngineGpuFrameMemoryPlan.create(", "pre-allocation memory budget")
require(VIDEO, "EngineQualityPolicy.forProfile(processingProfile)", "central profile quality policy")
require(VIDEO, "quality.pyramidLevels, quality.preferredTileSize", "policy-driven pyramid and tile preflight")
require(VIDEO, "EngineQualityPolicy.forProfile(processingProfile), 0.5f", "policy-driven warm-up")
require(VIDEO, "EngineQualityPolicy.forProfile(processingProfile), phase", "policy-driven realtime generation")
require(PIPELINE, "EngineQualityPolicy.Settings quality", "pipeline consumes validated policy settings")
if "? 32 : 48" in VIDEO:
    raise SystemExit("GlVideo must not hard-code the retired Native/Performance search settings")
require(VIDEO, "EngineGpuFramePipelineFactory.create(", "all-or-nothing GPU resource construction")
require(VIDEO, "experimentalPipeline.canWarmupWithoutBlocking()", "non-blocking query support gate")
require(PIPELINE, "boolean canWarmupWithoutBlocking()", "GLES3 core synchronization fallback")
require(PIPELINE, "glClientWaitSync(aggregateWarmupFence, 0, 0L)", "zero-timeout aggregate timer fallback")
require(PIPELINE, "pollAggregateWarmupFence()", "asynchronous fence harvesting")
require(VIDEO, "calibratePairAndDiscardSynthetic(", "source-pair calibration")
require(VIDEO, "private int drawExperimentalSafely(", "deadline-gated frame output")
require(VIDEO, "return 0;", "source-frame fallback while warming or missing a deadline")
require(VIDEO, "return -1;", "legacy renderer fallback after a backend fault")
require(VIDEO, "estimateLegacy(prior, slot)", "legacy flow reconstruction remains available")
require(VIDEO, "motionA != frameIds[prior] || motionB != frameIds[slot]", "rebuild legacy flow after opt-out or preview fallback")
require(VIDEO, "estimateLegacy(prior, slot);", "refresh exact source pair before legacy reconstruction")
dispatch_start = VIDEO.index("private void outputInternal(")
dispatch_end = VIDEO.index("void setSpatialSrEnabled(", dispatch_start)
dispatch = VIDEO[dispatch_start:dispatch_end]
experimental = dispatch.index("int engineResult = drawExperimentalSafely(")
prefix = dispatch[:experimental]
assert "target(stage[0]" not in prefix and "bindDefaultFramebuffer(" not in prefix
fallback = dispatch.index("if (engineResult == 0)")
fallback_bind = dispatch.index("if (staged) target(stage[0], w, h);", fallback)
fallback_image = dispatch.index("prepareImage(colors[slot], egl.mode);", fallback_bind)
assert fallback < fallback_bind < fallback_image
refresh = dispatch.index("if (generated && (motionA != frameIds[prior] || motionB != frameIds[slot]))")
legacy = dispatch.index("estimateLegacy(prior, slot);", refresh)
target = dispatch.index("if (staged) target(stage[0], w, h);", legacy)
warp = dispatch.index("drawWarpSafely(colors[prior], colors[slot]", target)
source = dispatch.index("int source=spatialSource(", warp)
source_target = dispatch.index("if(staged)target(stage[0],w,h);else bindDefaultFramebuffer(w,h);", source)
source_draw = dispatch.index("prepareImage(source, egl.mode);", source_target)
assert refresh < legacy < target < warp < source < source_target < source_draw
require(VIDEO, "frameArrivalNs[slot] = System.nanoTime()", "monotonic source timestamp")
require(VIDEO, "releaseExperimentalPipeline();", "resource teardown on resize/close")

# No GPU wait is permitted in live engine submission. Blocking is kept out of its hot path.
live_start = VIDEO.index("private int drawExperimentalSafely(")
live_end = VIDEO.index("boolean ensureStage(", live_start)
live_output = VIDEO[live_start:live_end]
# Check the actual final draw path, not merely an isolated scheduler helper.
prepare = live_output.index("prepareImage(result.outputTexture(), egl.mode);")
recheck = live_output.index("EngineDeadlineScheduler.presentationStillAdmissible(", prepare)
withhold = live_output.index("return 0;", recheck)
submit = live_output.index("draw();", withhold)
assert prepare < recheck < withhold < submit, "Late synthetic output must be withheld before its draw"
require(live_output, "1_500_000L, presentationReserveNs,", "shared presentation reserve")
require(live_output, "presentationDeadlineNs, oldestSourceTimestampNs, maxSourceAgeNs,", "same deadline and oldest source")
require(live_output[recheck:withhold], "throwIfContextLost(preparationError)", "late fallback must surface preparation context loss")
for forbidden in ("glClientWaitSync(", "glFinish(", "glFenceSync("):
    if forbidden in live_output:
        raise SystemExit(f"Live MotionFG 1.4 output must not block on GPU completion: {forbidden}")
realtime_start = PIPELINE.index("Result buildRealtime(")
realtime_end = PIPELINE.index("private int runMeasuredStages(", realtime_start)
realtime = PIPELINE[realtime_start:realtime_end]
for forbidden in ("glClientWaitSync(", "glFinish(", "glFenceSync("):
    if forbidden in realtime:
        raise SystemExit(f"Realtime frame pipeline must not wait on GPU: {forbidden}")

# PQ motion extraction uses decoded linear BT.2020; legacy 1.3.0 resets the shader mode.
require(LUMA_PAIR, "private final boolean pqInput", "source transfer metadata")
require(LUMA_PAIR, 'lumaProgram.integer("engineHdr", pqInput ? 1 : 0)', "PQ luma mode")
require(LUMA_SHADER, "pqLinear(a)", "PQ decoding before flow estimation")
require(LUMA_SHADER, "luminance2020(average)", "linear BT.2020 luma")
require(VIDEO, 'luma.integer("engineHdr", 0)', "legacy luma state reset")
require(FACTORY, "context.mode == GlContext.PQ", "PQ transfer selection")

print("Motion FG 1.4 production-engine source checks passed: default-on persistence, startup/live/recovery wiring, deadline gate, non-blocking hot path, automatic legacy fallback and PQ luminance.")

# Deadline fallback after submitted GPU work must restore the real output target.
source_fallback = dispatch.split("if (engineResult == 0) {", 1)[1].split("return;", 1)[0]
ordered_fallback = ("if (staged) target(stage[0], w, h);", "else bindDefaultFramebuffer(w, h);", "prepareImage(colors[slot], egl.mode);", "draw();")
positions = [source_fallback.index(token) for token in ordered_fallback]
assert positions == sorted(positions), "Late generated output fallback must draw the real source into the actual presentation target"
