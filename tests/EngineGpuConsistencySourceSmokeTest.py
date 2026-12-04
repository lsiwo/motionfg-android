#!/usr/bin/env python3
"""Source and numerical guards for the GLES forward/backward consistency pass."""
from pathlib import Path
import math

ROOT = Path(__file__).resolve().parents[1]
OWNER = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuConsistency.java").read_text(encoding="utf-8")
PLAN = (ROOT / "app/java/dev/lsiwo/motionfg/EngineConsistencyPlan.java").read_text(encoding="utf-8")
SHADER = (ROOT / "app/assets/shaders/engine_consistency.frag").read_text(encoding="utf-8")

for token in (
    "final class EngineConsistencyPlan",
    "MASK_BYTES_PER_CELL = 4",
    "DIRECTION_COUNT = 2",
    "long bytesPerCell = (long) MASK_BYTES_PER_CELL * DIRECTION_COUNT",
    "flowPlan.totalBytes * 2L + maskBytes",
    "totalBytes > maxBytes",
):
    if token not in PLAN:
        raise SystemExit(f"FAIL: bidirectional memory plan missing: {token}")

for token in (
    "final class EngineGpuConsistency implements AutoCloseable",
    "void configure(EngineConsistencyPlan nextPlan)",
    "void build(int[] forwardFlows, int[] backwardFlows",
    "private int[] forwardMasks",
    "private int[] backwardMasks",
    "int reverseTextureAt(int level)",
    "drawMask(forwardMasks[i], level, forwardFlows[i], backwardFlows[i]",
    "drawMask(backwardMasks[i], level, backwardFlows[i], forwardFlows[i]",
    "GL_RGBA8",
    "glCheckFramebufferStatus(GL_FRAMEBUFFER)",
    "GL_FRAMEBUFFER_COMPLETE",
    'consistencyProgram.location("forwardFlow"',
    'consistencyProgram.location("backwardFlow"',
    'consistencyProgram.integer(forwardFlowLocation, FORWARD_UNIT)',
    'consistencyProgram.integer(backwardFlowLocation, BACKWARD_UNIT)',
    'consistencyProgram.bindTexture(FORWARD_UNIT, GL_TEXTURE_2D, firstFlow)',
    'consistencyProgram.bindTexture(BACKWARD_UNIT, GL_TEXTURE_2D, secondFlow)',
    'consistencyProgram.scalar(forwardRangeLocation, range)',
    'consistencyProgram.scalar(backwardRangeLocation, range)',
    'consistencyProgram.scalar(alphaLocation, alpha)',
    'consistencyProgram.scalar(betaLocation, beta)',
    'consistencyProgram.scalar(minimumConfidenceLocation, minimumConfidence)',
    "GlVideo.draw();",
    'checkGlError("bidirectional consistency build");',
    "framebufferState.invalidateAll();",
    "textureState.invalidateTexture(texture);",
    "reservedBytes()",
    "void close()",
):
    if token not in OWNER:
        raise SystemExit(f"FAIL: GPU consistency owner missing: {token}")

build_start = OWNER.index("void build(int[] forwardFlows")
build_end = OWNER.index("int textureAt(", build_start)
build = OWNER[build_start:build_end]
if "glCheckFramebufferStatus" in build:
    raise SystemExit("FAIL: framebuffer checks must stay outside the consistency hot path")
if build.count('checkGlError("bidirectional consistency build")') != 1:
    raise SystemExit("FAIL: expected one GL error poll after all consistency levels")
if build.count("consistencyProgram.use();") != 1 or build.index("consistencyProgram.use();") > build.index("for (int i = forwardMasks.length - 1"):
    raise SystemExit("FAIL: consistency program must be bound once before the level loop")
configure_start = OWNER.index("void configure(")
configure_end = OWNER.index("private void drawMask(", configure_start)
configure = OWNER[configure_start:configure_end]
for token in ("consistencyProgram.integer(forwardFlowLocation, FORWARD_UNIT)",
              "consistencyProgram.integer(backwardFlowLocation, BACKWARD_UNIT)",
              "consistencyProgram.integer(tileSizeLocation, nextPlan.flowPlan.tileSize)"):
    if token not in configure:
        raise SystemExit(f"FAIL: invariant consistency uniforms must be uploaded during configure(): {token}")
for token in ("consistencyProgram.scalar(alphaLocation, alpha)",
              "consistencyProgram.scalar(betaLocation, beta)",
              "consistencyProgram.scalar(minimumConfidenceLocation, minimumConfidence)"):
    if token not in build:
        raise SystemExit(f"FAIL: per-build consistency thresholds must remain dynamic: {token}")
if "boolean sharedEncoding = forwardEncoding == backwardEncoding;" not in build:
    raise SystemExit("FAIL: consistency build must detect matching flow codecs")
if build.count("consistencyProgram.integer(forwardEncodingLocation, forwardEncoding);") != 1:
    raise SystemExit("FAIL: matching forward codec must be uploaded once per build")
if build.count("consistencyProgram.integer(backwardEncodingLocation, backwardEncoding);") != 1:
    raise SystemExit("FAIL: matching backward codec must be uploaded once per build")
shared_start = build.index("if (sharedEncoding) {")
shared_branch = build.split("if (sharedEncoding) {", 1)[1].split("}", 1)[0]
for token in ("consistencyProgram.integer(forwardEncodingLocation, forwardEncoding);",
              "consistencyProgram.integer(backwardEncodingLocation, backwardEncoding);"):
    if token not in shared_branch:
        raise SystemExit(f"FAIL: matching codecs must be set inside shared branch: {token}")
for token in (
    "consistencyProgram.vector(gridSizeLocation, level.gridWidth, level.gridHeight)",
    "consistencyProgram.vector(imageSizeLocation, level.imageWidth, level.imageHeight)",
    "consistencyProgram.scalar(forwardRangeLocation, range)",
    "consistencyProgram.scalar(backwardRangeLocation, range)",
):
    if build.count(token) != 1:
        raise SystemExit(f"FAIL: level-shared consistency uniform must be set once per level: {token}")
draw_mask_start = OWNER.index("private void drawMask(")
draw_mask_end = OWNER.index("int textureAt(", draw_mask_start)
draw_mask = OWNER[draw_mask_start:draw_mask_end]
for token in (
    "consistencyProgram.vector(gridSizeLocation, level.gridWidth, level.gridHeight)",
    "consistencyProgram.vector(imageSizeLocation, level.imageWidth, level.imageHeight)",
    "consistencyProgram.scalar(forwardRangeLocation, range)",
    "consistencyProgram.scalar(backwardRangeLocation, range)",
):
    if token in draw_mask:
        raise SystemExit(f"FAIL: level-shared consistency uniform was duplicated per direction: {token}")
if any(f'consistencyProgram.{method}("' in build for method in ("texture", "integer", "vector", "scalar")):
    raise SystemExit("FAIL: consistency hot path must use pre-resolved integer uniform locations")
draw_mask_start = OWNER.index("private void drawMask(")
draw_mask_end = OWNER.index("int textureAt(", draw_mask_start)

if "if (!sharedEncoding)" not in draw_mask:
    raise SystemExit("FAIL: mixed RGBA8/RGBA16F formats must keep per-direction codec updates")
for token in ("consistencyProgram.integer(forwardEncodingLocation, firstEncoding);",
              "consistencyProgram.integer(backwardEncodingLocation, secondEncoding);"):
    if draw_mask.count(token) != 1:
        raise SystemExit(f"FAIL: mixed-codec fallback must set each direction once: {token}")
if "consistencyProgram.use();" in OWNER[draw_mask_start:draw_mask_end]:
    raise SystemExit("FAIL: drawMask must reuse the program bound by build()")

for token in (
    "#version 300 es",
    "uniform sampler2D forwardFlow;",
    "uniform sampler2D backwardFlow;",
    "uniform int forwardEncoding;",
    "uniform int backwardEncoding;",
    "vec2 decodeMotion",
    "vec3 sampleBackward",
    "reverseGridPosition",
    "forwardVector + backward.xy",
    "alpha + beta * motionMagnitude",
    "confidence < minimumConfidence || residual > threshold",
    "rejected ? 1.0 : 0.0",
    "residual / 64.0",
):
    if token not in SHADER:
        raise SystemExit(f"FAIL: consistency shader missing: {token}")

for forbidden in ("glReadPixels", "glFinish", "glClientWaitSync", "glWaitSync", "while ("):
    if forbidden in OWNER or forbidden in SHADER:
        raise SystemExit(f"FAIL: blocking/readback operation is forbidden: {forbidden}")

# Mirror shader bilinear sampling for a non-constant reverse field.
def sample(values, x, y):
    height = len(values)
    width = len(values[0])
    x = min(width - 1.0, max(0.0, x))
    y = min(height - 1.0, max(0.0, y))
    x0, y0 = int(math.floor(x)), int(math.floor(y))
    x1, y1 = min(x0 + 1, width - 1), min(y0 + 1, height - 1)
    fx, fy = x - x0, y - y0
    top = values[y0][x0] * (1.0 - fx) + values[y0][x1] * fx
    bottom = values[y1][x0] * (1.0 - fx) + values[y1][x1] * fx
    return top * (1.0 - fy) + bottom * fy

field = [[0.0, 2.0, 4.0], [10.0, 12.0, 14.0]]
assert abs(sample(field, 0.25, 0.5) - 5.5) < 1.0e-6
assert abs(sample(field, 1.5, 0.0) - 3.0) < 1.0e-6
assert abs(sample(field, -4.0, 50.0) - 10.0) < 1.0e-6

print("Engine GPU consistency source and bilinear checks passed.")
