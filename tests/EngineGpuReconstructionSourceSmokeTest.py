#!/usr/bin/env python3
"""Source guards for the reusable GLES reconstruction resource owner."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuReconstruction.java").read_text(encoding="utf-8")
BUILD_START = SOURCE.index("    int build(")
BUILD_END = SOURCE.index("    int outputTexture()", BUILD_START)
BUILD = SOURCE[BUILD_START:BUILD_END]

for token in (
    "textureState.unitCount() <= CONSISTENCY_B_UNIT",
    "supportsRenderableFormat(GL_RGBA16F)",
    "supportsRenderableFormat(GL_RGBA8)",
    "glTexStorage2D(GL_TEXTURE_2D, 1, format, requestedWidth, requestedHeight)",
    'reconstructionProgram.texture("frameA", FRAME_A_UNIT',
    'reconstructionProgram.texture("frameB", FRAME_B_UNIT',
    'reconstructionProgram.texture("forwardFlow", FORWARD_UNIT',
    'reconstructionProgram.texture("backwardFlow", BACKWARD_UNIT',
    'reconstructionProgram.texture("consistencyA", CONSISTENCY_A_UNIT',
    'reconstructionProgram.texture("consistencyB", CONSISTENCY_B_UNIT',
    "reconstructionProgram.vector(\"imageSize\", width, height)",
    "reconstructionProgram.integer(\"tileSize\", tileSize)",
    'reconstructionProgram.integer("hdr", hdrOutput ? 1 : 0)',
    'reconstructionProgram.integer("hudProtection", hudProtection)',
    "int hudProtection)",
    "hudProtection < 0 || hudProtection > 2",
    "boolean hdrOutput",
    "return outputTexture;",
    "void releaseOutput()",
):
    if token not in SOURCE:
        raise SystemExit(f"FAIL: GPU reconstruction owner missing: {token}")

for forbidden in (
    "glGenTextures", "glTexStorage2D", "glDeleteTextures",
    "glReadPixels", "glFinish", "glClientWaitSync", "new int[",
):
    if forbidden in BUILD:
        raise SystemExit(f"FAIL: per-frame allocation/readback/wait in build(): {forbidden}")

if "int... inputs" in SOURCE:
    raise SystemExit("FAIL: varargs allocation must not be used in the frame path")

print("Engine GPU reconstruction owner source checks passed.")
