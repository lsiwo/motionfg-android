#!/usr/bin/env python3
"""Regression guards for propagating GL_CONTEXT_LOST through experimental GPU owners."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/java/dev/lsiwo/motionfg"
context = (APP / "GlContext.java").read_text(encoding="utf-8")
factory = (APP / "EngineGpuFramePipelineFactory.java").read_text(encoding="utf-8")
pipeline = (APP / "EngineGpuFramePipeline.java").read_text(encoding="utf-8")

for token in (
    "ThreadLocal<GlContext> CURRENT_CONTEXT",
    "CURRENT_CONTEXT.set(this)",
    "static boolean isCurrentContextLost()",
    "int error = android.opengl.GLES30.glGetError()",
    "currentContext.markContextLostFromGl()",
    "static void throwIfContextLost(int error, String operation)",
    "static void checkGlError(int error, String operation)",
    "static void ensureCurrent(GlContext expected, String operation)",
    "CURRENT_CONTEXT.get() != expected",
    "static void ensureCurrentContextAlive(String operation)",
    "if (isCurrentContextLost())",
):
    if token not in context:
        raise SystemExit(f"GlContext does not propagate GL_CONTEXT_LOST: {token}")

owners = (
    "EngineGpuLumaPair.java",
    "EngineGpuPyramid.java",
    "EngineGpuFlow.java",
    "EngineGpuConsistency.java",
    "EngineGpuReconstruction.java",
)
for filename in owners:
    source = (APP / filename).read_text(encoding="utf-8")
    if "GlContext.checkGlError(glGetError(), operation)" not in source:
        raise SystemExit(f"{filename}: GLES errors do not use the shared EGL-loss conversion")
    delete_start = source.index("private void deleteTexture(int texture)")
    delete_end = source.index("\n    }", delete_start)
    if "GlContext.isCurrentContextLost()" not in source[delete_start:delete_end]:
        raise SystemExit(f"{filename}: texture cleanup can issue GLES deletes after context loss")
    if "abandonContext()" not in source[delete_start:delete_end] or 'GlContext.ensureCurrentContextAlive("texture deletion")' not in source[delete_start:delete_end]:
        raise SystemExit(f"{filename}: texture cleanup must abandon and abort after detecting context loss")
    close_start = source.index("@Override public void close()")
    close_end = source.index("\n    }", close_start)
    if "GlContext.isCurrentContextLost()" not in source[close_start:close_end]:
        raise SystemExit(f"{filename}: close does not abandon a lost context")

flow = (APP / "EngineGpuFlow.java").read_text(encoding="utf-8")
reconstruction = (APP / "EngineGpuReconstruction.java").read_text(encoding="utf-8")
timer = (APP / "EngineGlesTimerQueryAdapter.java").read_text(encoding="utf-8")
for source, token, label in (
    (flow, 'GlContext.throwIfContextLost(error, "flow framebuffer probe")', "flow framebuffer probe"),
    (reconstruction, 'GlContext.throwIfContextLost(error, "reconstruction framebuffer probe")', "reconstruction framebuffer probe"),
    (timer, 'GlContext.throwIfContextLost(queryError, "timer-query capability probe")', "timer-query capability probe"),
    (timer, 'GlContext.throwIfContextLost(allocationError, "timer-query allocation")', "timer-query allocation"),
):
    if token not in source:
        raise SystemExit(f"Missing explicit context-loss propagation for {label}")

timer_methods = (
    ("int poll()", "boolean begin(", "timer-query polling"),
    ("boolean begin(", "void end()", "timer-query begin"),
    ("void end()", "void abandonContext()", "timer-query end"),
    ("private boolean hasTimerQueryExtension()", "private boolean containsZeroQuery()", "timer-query extension"),
)
for start_token, end_token, label in timer_methods:
    start = timer.index(start_token)
    end = timer.index(end_token, start)
    method = timer[start:end]
    if 'GlContext.checkGlError(glGetError(), "' not in method:
        raise SystemExit(f"{label} does not surface GL_CONTEXT_LOST")
    if label != "timer-query extension" and "GlContext.ensureCurrentContextAlive" not in method:
        raise SystemExit(f"{label} does not reject a previously lost EGL context")

if "context.isContextLost() || causedByContextLoss(failure)" not in factory:
    raise SystemExit("Factory rollback misses context loss carried by a typed GL failure")
if "context.markContextLostFromGl()" not in factory:
    raise SystemExit("Factory does not persist GL context loss on its EGL owner")
close_start = pipeline.index("@Override public void close()")
close_end = pipeline.index("\n    }", close_start)
close_body = pipeline[close_start:close_end]
if "if (context.isContextLost())" not in close_body and "if (GlContext.isCurrentContextLost())" not in close_body:
    raise SystemExit("Frame pipeline close must abandon resources before issuing GL calls on a lost context")
if "deleteAggregateWarmupFence(\"aggregate GPU warm-up fence cleanup\")" not in close_body:
    raise SystemExit("Frame pipeline close must release a pending calibration fence on a live context")
if "GlContext.checkGlError(android.opengl.GLES30.glGetError(), operation)" not in pipeline:
    raise SystemExit("Calibration fence deletion must surface EGL loss after glDeleteSync")
if "private final GlContext context" not in pipeline:
    raise SystemExit("Frame pipeline does not retain its owning EGL context")
ensure_start = pipeline.index("private void ensureOpen()")
ensure_end = pipeline.index("\n    }", ensure_start)
if 'GlContext.ensureCurrent(context, "GPU frame pipeline")' not in pipeline[ensure_start:ensure_end]:
    raise SystemExit("Frame pipeline methods do not validate their owning EGL context")
close_start = pipeline.index("@Override public void close()")
close_end = pipeline.index("\n    }", close_start)
if 'GlContext.ensureCurrent(context, "GPU frame pipeline close")' not in pipeline[close_start:close_end]:
    raise SystemExit("Frame pipeline close may release resources from the wrong EGL context")

print("GPU context-loss source checks passed: GL error propagation, early-abandon cleanup and factory rollback.")
