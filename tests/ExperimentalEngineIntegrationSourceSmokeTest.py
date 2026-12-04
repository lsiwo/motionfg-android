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
require(ENGINE, "gpu.finishTimingPollCycle()", "per-draw-tick GPU poll lifecycle")
require(VIDEO, "pipeline.finishTimingPollCycle()", "per-draw-tick GPU poll lifecycle bridge")
require(VIDEO, "Math.min(frameArrivalNs[prior], frameArrivalNs[slot])", "source-pair age uses the oldest capture timestamp")
require(VIDEO, "oldestSourceTimestampNs, maxSourceAgeNs", "reject a stale prior frame even when the current slot is fresh")
require(SERVICE, "changed.experimentalEngine", "persist preview state during live settings updates")
require(SERVICE, "settings.vsync, settings.experimentalEngine)", "retain preview setting on counter updates")
require(SERVICE, "changed.vsync,\n                    changed.experimentalEngine)", "retain preview setting when capture resource changes are deferred")
require(SERVICE, ".putBoolean(RenderSettings.EXPERIMENTAL_ENGINE, changed.experimentalEngine)", "persist engine on/off choice for the next session")

# GlVideo owns all experimental GL resources and keeps the 1.3.0 renderer as rollback.
require(VIDEO, "boolean setExperimentalEngineEnabled(boolean enabled)", "GPU-thread-only backend switch")
require(VIDEO, "EngineGpuFrameMemoryPlan.create(", "pre-allocation memory budget")
require(VIDEO, "releaseLegacyLumaTargets();", "free the inactive 1.3 luma cache before 1.4 GPU preflight")
require(VIDEO, "EngineGpuFramePipelineFactory.create(", "all-or-nothing GPU resource construction")

configure_start = VIDEO.index("private boolean configureExperimentalPipeline()")
configure_end = VIDEO.index("private void releaseExperimentalPipeline()", configure_start)
configure = VIDEO[configure_start:configure_end]
if not (configure.index("releaseLegacyLumaTargets();") < configure.index("EngineGpuFrameMemoryPlan.create(")
        < configure.index("EngineGpuFramePipelineFactory.create(")):
    raise SystemExit("Legacy luma storage must be released before experimental GPU resource preflight")

release_start = VIDEO.index("private void releaseLegacyLumaTargets()")
release_end = VIDEO.index("private int targetTexture(", release_start)
release = VIDEO[release_start:release_end]
for token in ("deleteTextures(fineLuma);", "deleteTextures(coarseLuma);",
              "fineLuma[i] = coarseLuma[i] = 0;", "lumaCurrent[i] = false;"):
    if token not in release:
        raise SystemExit(f"Legacy luma release helper is incomplete: {token}")
if "storeLuma(a);" not in VIDEO[VIDEO.index("private void estimateLegacy(int a, int b)"):VIDEO.index("long takeEstimateStageNs(")]:
    raise SystemExit("Legacy fallback must continue to recreate luma on demand")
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
require(VIDEO, "boolean legacyEstimateSubmitted = false;", "track legacy flow refresh before output")
require(VIDEO, "if (legacyEstimateSubmitted)", "restore presentation target after legacy flow refresh")
dispatch_start = VIDEO.index("private void outputInternal(")
dispatch_end = VIDEO.index("private int drawExperimentalSafely(", dispatch_start)
dispatch = VIDEO[dispatch_start:dispatch_end]
refresh = dispatch.index("if (generated && (motionA != frameIds[prior] || motionB != frameIds[slot]))")
legacy = dispatch.index("estimateLegacy(prior, slot);", refresh)
restore = dispatch.index("if (legacyEstimateSubmitted)", legacy)
target = dispatch.index("if (staged) target(stage[0], w, h);", restore)
warp = dispatch.index("drawWarpSafely(colors[prior], colors[slot]", target)
if not (refresh < legacy < restore < target < warp):
    raise SystemExit("Legacy fallback must refresh the exact pair, restore the presentation framebuffer, then draw the warp")
require(VIDEO, "frameArrivalNs[slot] = System.nanoTime()", "monotonic source timestamp")
require(VIDEO, "releaseExperimentalPipeline();", "resource teardown on resize/close")

# No GPU wait is permitted in live engine submission. Blocking is kept out of its hot path.
live_start = VIDEO.index("private int drawExperimentalSafely(")
live_end = VIDEO.index("boolean ensureStage(", live_start)
live_output = VIDEO[live_start:live_end]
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
require(LUMA_PAIR, "lumaProgram.integer(engineHdrLocation, pqInput ? 1 : 0)", "PQ luma mode")

# The active 1.4 backend owns its R8 luma extraction; keep legacy prefetch lazy
# and preserve the 1.3 fallback's on-demand build after an opt-out or failure.
prefetch_start = VIDEO.index("void prefetchLuma(int slot)")
prefetch_end = VIDEO.index("void estimate(int a, int b)", prefetch_start)
prefetch = VIDEO[prefetch_start:prefetch_end]
active_engine_skip = "if (experimentalEngineRequested && experimentalPipeline != null) return;"
if active_engine_skip not in prefetch:
    raise SystemExit("Active MotionFG 1.4 must skip redundant legacy luma prefetch")
if prefetch.index(active_engine_skip) > prefetch.index("storeLuma(slot)"):
    raise SystemExit("Legacy luma prefetch must be skipped before any allocation or downsample pass")
legacy_start = VIDEO.index("private void estimateLegacy(int a, int b)")
legacy_end = VIDEO.index("long takeEstimateStageNs(", legacy_start)
legacy = VIDEO[legacy_start:legacy_end]
if "storeLuma(a);" not in legacy or "storeLuma(b);" not in legacy:
    raise SystemExit("The stable legacy renderer must retain its on-demand luma fallback")
disable_start = VIDEO.index("private void disableExperimentalEngine(")
disable_end = VIDEO.index("void setDeviceBudget(", disable_start)
if "experimentalEngineRequested = false;" not in VIDEO[disable_start:disable_end]:
    raise SystemExit("Experimental failure must release the active-engine guard before legacy fallback")
require(LUMA_SHADER, "pqLinear(a)", "PQ decoding before flow estimation")
require(LUMA_SHADER, "luminance2020(average)", "linear BT.2020 luma")
require(VIDEO, 'luma.integer(lumaEngineHdrLocation, 0)', "legacy luma state reset")
require(FACTORY, "context.mode == GlContext.PQ", "PQ transfer selection")

print("Motion FG 1.4 production-engine source checks passed: default-on persistence, startup/live/recovery wiring, deadline gate, non-blocking hot path, automatic legacy fallback and PQ luminance.")
