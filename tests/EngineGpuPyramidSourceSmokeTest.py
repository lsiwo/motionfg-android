#!/usr/bin/env python3
"""Source guard for the isolated 1.4.0 GLES pyramid resource owner."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuPyramid.java").read_text(encoding="utf-8")
SHADER = (ROOT / "app/assets/shaders/engine_pyramid.frag").read_text(encoding="utf-8")

for token in (
    "final class EngineGpuPyramid implements AutoCloseable",
    "void configure(EnginePyramidPlan nextPlan)",
    "void build(int sourceTexture)",
    "glGenFramebuffers",
    "glGenTextures",
    "glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8",
    "glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0",
    "glCheckFramebufferStatus(GL_FRAMEBUFFER)",
    "GL_FRAMEBUFFER_COMPLETE",
    "glViewport(0, 0, size.width, size.height)",
    'reductionProgram.location("source")',
    'reductionProgram.integer(sourceLocation, TEXTURE_UNIT)',
    'reductionProgram.bindTexture(TEXTURE_UNIT, GL_TEXTURE_2D, input)',
    "GlVideo.draw();",
    "framebufferState.invalidateAll();",
    "textureState.invalidateTexture(texture);",
    "void close()",
):
    if token not in SOURCE:
        raise SystemExit(f"FAIL: GPU pyramid owner missing required operation: {token}")

build_start = SOURCE.index("void build(int sourceTexture)")
build_end = SOURCE.index("int levelCount()", build_start)
build_body = SOURCE[build_start:build_end]
allocation_start = SOURCE.index("private int allocateLevel(")
allocation_end = SOURCE.index("private void bindTexture(", allocation_start)
allocation_body = SOURCE[allocation_start:allocation_end]
if "glCheckFramebufferStatus" in build_body:
    raise SystemExit("FAIL: framebuffer completeness must not be queried in the per-frame pyramid pass")
if 'checkGlError("pyramid build")' not in build_body or 'checkGlError("pyramid level " + i)' in build_body:
    raise SystemExit("FAIL: pyramid build must poll GL errors once after submitting all levels")
if build_body.count("reductionProgram.use();") != 1 or build_body.index("reductionProgram.use();") > build_body.index("for (int i = 0; i < levels.length"):
    raise SystemExit("FAIL: reduction program must be bound once before the pyramid level loop")
configure_start = SOURCE.index("void configure(")
configure_end = SOURCE.index("void build(", configure_start)
configure_body = SOURCE[configure_start:configure_end]
if "reductionProgram.integer(sourceLocation, TEXTURE_UNIT);" not in configure_body:
    raise SystemExit("FAIL: pyramid sampler unit must be uploaded during configuration")
if "reductionProgram.integer(sourceLocation, TEXTURE_UNIT);" in build_body:
    raise SystemExit("FAIL: invariant pyramid sampler must not be re-uploaded per frame")
if 'reductionProgram.texture("' in build_body:
    raise SystemExit("FAIL: pyramid hot path must avoid string-based uniform lookup")
if "glCheckFramebufferStatus" not in allocation_body or "GL_FRAMEBUFFER_COMPLETE" not in allocation_body:
    raise SystemExit("FAIL: each R8 target must be framebuffer-validated during allocation")

for forbidden in ("glReadPixels", "glFinish", "glClientWaitSync", "glWaitSync"):
    if forbidden in SOURCE:
        raise SystemExit(f"FAIL: pyramid pass must not block or read back pixels: {forbidden}")

if "GL_NEAREST" not in SOURCE or "GL_CLAMP_TO_EDGE" not in SOURCE:
    raise SystemExit("FAIL: pyramid texture state must be explicit and deterministic")
if "texelFetch(source" not in SHADER or SHADER.count("texelFetch(source") != 9:
    raise SystemExit("FAIL: GPU pyramid must execute the fixed 3x3 integer-fetch reduction")

print("Engine GPU pyramid resource-owner source checks passed.")
