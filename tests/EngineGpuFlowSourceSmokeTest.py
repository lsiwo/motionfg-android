#!/usr/bin/env python3
"""Source guards for the bounded flow planner and GLES flow owner."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PLAN = (ROOT / "app/java/dev/lsiwo/motionfg/EngineFlowPlan.java").read_text(encoding="utf-8")
OWNER = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFlow.java").read_text(encoding="utf-8")

for token in ("BYTES_PER_CELL = 8", "MIN_TILE_SIZE = 8", "MAX_TILE_SIZE = 64",
              "pyramid.levelCount() + 1",
              "cells > maxCells - totalCells || bytes > maxBytes - totalBytes",
              "1 << index"):
    if token not in PLAN:
        raise SystemExit(f"FAIL: flow plan missing bound: {token}")

for token in ("final class EngineGpuFlow implements AutoCloseable",
              "void configure(EngineFlowPlan nextPlan)",
              "void build(int[] previousLuma, int[] currentLuma",
              "GL_RGBA16F", "GL_RGBA8", "supportsRenderableFormat(GL_RGBA16F)",
              "supportsRenderableFormat(GL_RGBA8)", "glTexStorage2D(GL_TEXTURE_2D, 1, internalFormat",
              "flowEncoding = selectedFormat == GL_RGBA8 ? 1 : 0;",
              'flowProgram.location("previousLuma")', 'flowProgram.location("currentLuma")',
              'flowProgram.location("coarseFlow")', 'flowProgram.location("flowGridSize")',
              "flowProgram.integer(flowEncodingLocation, flowEncoding)",
              "flowProgram.integer(tileSizeLocation, nextPlan.tileSize)",
              "flowProgram.integer(patchRadiusLocation, patchRadius)",
              "flowProgram.integer(maxBaseDisplacementLocation, maxBaseDisplacement)",
              "flowProgram.bindTexture(PREVIOUS_UNIT, GL_TEXTURE_2D, previousLuma[i])",
              "flowProgram.bindTexture(CURRENT_UNIT, GL_TEXTURE_2D, currentLuma[i])",
              "flowProgram.bindTexture(COARSE_UNIT, GL_TEXTURE_2D, priorTexture)",
              "flowProgram.vector(flowGridSizeLocation, level.gridWidth, level.gridHeight)",
              "flowProgram.integer(levelScaleLocation, level.levelScale)",
              "glCheckFramebufferStatus(GL_FRAMEBUFFER)", "GL_FRAMEBUFFER_COMPLETE",
              "GlVideo.draw();",
              'checkGlError("flow build");', "framebufferState.invalidateAll();",
              "textureState.invalidateTexture(texture);", "void close()"):
    if token not in OWNER:
        raise SystemExit(f"FAIL: GPU flow owner missing operation: {token}")

start = OWNER.index("void build(int[] previousLuma")
end = OWNER.index("int textureAt(", start)
build = OWNER[start:end]
if "glCheckFramebufferStatus" in build:
    raise SystemExit("FAIL: framebuffer checks must remain outside the flow hot path")
if build.count('checkGlError("flow build")') != 1:
    raise SystemExit("FAIL: one GL error poll must follow all flow levels")
if build.count("flowProgram.use();") != 1 or build.index("flowProgram.use();") > build.index("for (int i = flowTextures.length - 1"):
    raise SystemExit("FAIL: flow program must be bound once before the level loop")
configure_start = OWNER.index("void configure(")
configure_end = OWNER.index("void build(", configure_start)
configure = OWNER[configure_start:configure_end]
for token in ("flowProgram.integer(previousLumaLocation, PREVIOUS_UNIT)",
              "flowProgram.integer(currentLumaLocation, CURRENT_UNIT)",
              "flowProgram.integer(coarseFlowLocation, COARSE_UNIT)",
              "flowProgram.integer(flowEncodingLocation, flowEncoding)",
              "flowProgram.integer(tileSizeLocation, nextPlan.tileSize)"):
    if token not in configure:
        raise SystemExit(f"FAIL: invariant flow uniforms must be uploaded during configure(): {token}")
for token in ("flowProgram.integer(patchRadiusLocation, patchRadius)",
              "flowProgram.integer(maxBaseDisplacementLocation, maxBaseDisplacement)"):
    if token not in build:
        raise SystemExit(f"FAIL: per-build flow controls must remain dynamic: {token}")
if any(f'flowProgram.{method}("' in build for method in ("texture", "integer", "vector")):
    raise SystemExit("FAIL: flow hot path must use pre-resolved integer uniform locations")
start = OWNER.index("private int allocateLevel(")
end = OWNER.index("private void bindTexture(", start)
if "glCheckFramebufferStatus" not in OWNER[start:end]:
    raise SystemExit("FAIL: flow target completeness must be checked during allocation")
probe_start = OWNER.index("private boolean supportsRenderableFormat(")
if "glCheckFramebufferStatus" not in OWNER[probe_start:start]:
    raise SystemExit("FAIL: format probes must test actual framebuffer completeness")
if "GL_FRAMEBUFFER_COMPLETE" not in OWNER[probe_start:start]:
    raise SystemExit("FAIL: format probes must require a complete framebuffer")

for forbidden in ("glReadPixels", "glFinish", "glClientWaitSync", "glWaitSync"):
    if forbidden in OWNER:
        raise SystemExit(f"FAIL: flow owner must not block or read back pixels: {forbidden}")
print("Engine GPU flow plan/resource-owner source checks passed.")
