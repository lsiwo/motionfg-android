#!/usr/bin/env python3
"""Source and numerical guards for the GLES forward/backward consistency pass."""
from pathlib import Path
import math
import re

ROOT = Path(__file__).resolve().parents[1]
OWNER = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuConsistency.java").read_text(encoding="utf-8")
PLAN = (ROOT / "app/java/dev/lsiwo/motionfg/EngineConsistencyPlan.java").read_text(encoding="utf-8")
SHADER = (ROOT / "app/assets/shaders/engine_consistency.frag").read_text(encoding="utf-8")
PIPELINE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java").read_text(encoding="utf-8")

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
    'consistencyProgram.texture("forwardFlow"',
    'consistencyProgram.texture("backwardFlow"',
    'consistencyProgram.scalar("forwardRange"',
    'consistencyProgram.scalar("backwardRange"',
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
    raise SystemExit("FAIL: expected one GL error poll after the dispatched levels")

full, rest = build.split("private void buildThroughLevel(", 1)
draw_levels, measured = rest.split("void buildLevelZeroMeasured(", 1)
if "buildThroughLevel(forwardMasks.length - 1," not in full:
    raise SystemExit("FAIL: standalone diagnostics must still build all mask levels")
if "for (int i = coarsestLevel; i >= 0; i--)" not in draw_levels:
    raise SystemExit("FAIL: consistency dispatch must honor the selected highest level")
if "buildThroughLevel(0," not in measured or "consistency.buildLevelZeroMeasured(" not in PIPELINE:
    raise SystemExit("FAIL: the measured live pipeline must dispatch only level zero")
consumers = re.findall(r"consistency\.(?:reverseTextureAt|textureAt)\(([^)]*)\)", PIPELINE)
if len(consumers) < 3 or any(level.strip() != "0" for level in consumers):
    raise SystemExit("FAIL: live reconstruction and SR history can only consume level-zero masks")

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
