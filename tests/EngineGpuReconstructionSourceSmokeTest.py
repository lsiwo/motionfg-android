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
    'reconstructionProgram.location("frameA")',
    'reconstructionProgram.location("frameB")',
    'reconstructionProgram.location("forwardFlow")',
    'reconstructionProgram.location("backwardFlow")',
    'reconstructionProgram.location("consistencyA")',
    'reconstructionProgram.location("consistencyB")',
    "reconstructionProgram.integer(frameALocation, FRAME_A_UNIT)",
    "reconstructionProgram.integer(frameBLocation, FRAME_B_UNIT)",
    "reconstructionProgram.integer(forwardFlowLocation, FORWARD_UNIT)",
    "reconstructionProgram.integer(backwardFlowLocation, BACKWARD_UNIT)",
    "reconstructionProgram.integer(consistencyALocation, CONSISTENCY_A_UNIT)",
    "reconstructionProgram.integer(consistencyBLocation, CONSISTENCY_B_UNIT)",
    "reconstructionProgram.vector(imageSizeLocation, width, height)",
    "reconstructionProgram.integer(tileSizeLocation, tileSize)",
    "reconstructionProgram.bindTexture(FRAME_A_UNIT, GL_TEXTURE_2D, frameA)",
    "reconstructionProgram.bindTexture(FRAME_B_UNIT, GL_TEXTURE_2D, frameB)",
    "reconstructionProgram.bindTexture(FORWARD_UNIT, GL_TEXTURE_2D, forwardFlow)",
    "reconstructionProgram.bindTexture(BACKWARD_UNIT, GL_TEXTURE_2D, backwardFlow)",
    "reconstructionProgram.bindTexture(CONSISTENCY_A_UNIT, GL_TEXTURE_2D, consistencyMaskA)",
    "reconstructionProgram.bindTexture(CONSISTENCY_B_UNIT, GL_TEXTURE_2D, consistencyMaskB)",
    "reconstructionProgram.scalar(forwardRangeLocation, forwardRange)",
    "reconstructionProgram.scalar(backwardRangeLocation, backwardRange)",
    "reconstructionProgram.scalar(phaseLocation, phase)",
    "reconstructionProgram.integer(hdrLocation, hdrOutput ? 1 : 0)",
    "boolean hdrOutput",
    "return outputTexture;",
    "void releaseOutput()",
):
    if token not in SOURCE:
        raise SystemExit(f"FAIL: GPU reconstruction owner missing: {token}")

configure_start = SOURCE.index("    void configure(")
configure_end = SOURCE.index("    int build(", configure_start)
configure = SOURCE[configure_start:configure_end]
for token in (
    "reconstructionProgram.integer(frameALocation, FRAME_A_UNIT)",
    "reconstructionProgram.integer(frameBLocation, FRAME_B_UNIT)",
    "reconstructionProgram.integer(forwardFlowLocation, FORWARD_UNIT)",
    "reconstructionProgram.integer(backwardFlowLocation, BACKWARD_UNIT)",
    "reconstructionProgram.integer(consistencyALocation, CONSISTENCY_A_UNIT)",
    "reconstructionProgram.integer(consistencyBLocation, CONSISTENCY_B_UNIT)",
    "reconstructionProgram.vector(imageSizeLocation, width, height)",
    "reconstructionProgram.integer(tileSizeLocation, tileSize)",
):
    if token not in configure:
        raise SystemExit(f"FAIL: invariant reconstruction uniform must be uploaded during configure(): {token}")
if any(token in BUILD for token in (
    "reconstructionProgram.integer(frameALocation, FRAME_A_UNIT)",
    "reconstructionProgram.integer(frameBLocation, FRAME_B_UNIT)",
    "reconstructionProgram.integer(forwardFlowLocation, FORWARD_UNIT)",
    "reconstructionProgram.integer(backwardFlowLocation, BACKWARD_UNIT)",
    "reconstructionProgram.integer(consistencyALocation, CONSISTENCY_A_UNIT)",
    "reconstructionProgram.integer(consistencyBLocation, CONSISTENCY_B_UNIT)",
    "reconstructionProgram.vector(imageSizeLocation, width, height)",
    "reconstructionProgram.integer(tileSizeLocation, tileSize)",
)):
    raise SystemExit("FAIL: invariant reconstruction uniforms must not be re-uploaded per frame")

for forbidden in (
    "glGenTextures", "glTexStorage2D", "glDeleteTextures",
    "glReadPixels", "glFinish", "glClientWaitSync", "new int[",
):
    if forbidden in BUILD:
        raise SystemExit(f"FAIL: per-frame allocation/readback/wait in build(): {forbidden}")

if any(f'reconstructionProgram.{method}("' in BUILD for method in ("texture", "integer", "scalar", "vector")):
    raise SystemExit("FAIL: reconstruction build must use cached integer uniform locations")
if "int... inputs" in SOURCE:
    raise SystemExit("FAIL: varargs allocation must not be used in the frame path")

print("Engine GPU reconstruction owner source checks passed.")
