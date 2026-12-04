#!/usr/bin/env python3
"""Source guards for full-resolution color-to-R8 luma extraction."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuLumaPair.java").read_text(
    encoding="utf-8"
)
MEMORY = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFrameMemoryPlan.java").read_text(
    encoding="utf-8"
)
SHADER = (ROOT / "app/assets/shaders/luma.frag").read_text(encoding="utf-8")

for token in (
    "private final int[] textures = new int[2]",
    "EngineGpuFrameMemoryPlan memoryPlan",
    "void configure(EngineGpuFrameMemoryPlan nextPlan)",
    "GL_R8, width, height",
    "void build(int frameA, int frameB)",
    "drawLuma(textures[0], frameA)",
    "drawLuma(textures[1], frameB)",
    "private boolean textureBAliasesA;",
    "if (frameA == frameB)",
    "textureBAliasesA = true;",
    "return textureBAliasesA ? textures[0] : textures[1];",
    'lumaProgram.location("source")',
    'lumaProgram.location("tap")',
    'lumaProgram.location("monochrome")',
    'lumaProgram.location("engineHdr")',
    "lumaProgram.integer(sourceLocation, SOURCE_UNIT)",
    "lumaProgram.vector(tapLocation, 0.23f / width, 0.23f / height)",
    "lumaProgram.integer(monochromeLocation, 0)",
    "lumaProgram.integer(engineHdrLocation, pqInput ? 1 : 0)",
    "lumaProgram.bindTexture(SOURCE_UNIT, GL_TEXTURE_2D, source)",
    "private final boolean pqInput",
    "GlVideo.draw()",
    "GL_FRAMEBUFFER_COMPLETE",
    "boolean isConfiguredFor(EngineGpuFrameMemoryPlan expectedPlan)",
    "void close()",
):
    if token not in SOURCE:
        raise SystemExit(f"Full-resolution luma-pair guard failed: missing {token!r}")

build_start = SOURCE.index("void build(int frameA, int frameB)")
build_end = SOURCE.index("int textureA()", build_start)
build = SOURCE[build_start:build_end]
for forbidden in ("new int[", "new long[", "glReadPixels(", "glFinish(", "glClientWaitSync("):
    if forbidden in build:
        raise SystemExit(f"Luma extraction hot path must not allocate, read back or wait: {forbidden}")
if build.index("drawLuma(textures[0], frameA)") > build.index("drawLuma(textures[1], frameB)"):
    raise SystemExit("Both luma sources must be refreshed in deterministic pair order")

if build.count("lumaProgram.use();") != 1 or build.index("lumaProgram.use();") > build.index("drawLuma(textures[0], frameA)"):
    raise SystemExit("Luma program must be bound once before the paired extraction passes")
configure_start = SOURCE.index("void configure(")
configure_end = SOURCE.index("void build(", configure_start)
configure = SOURCE[configure_start:configure_end]
if configure.count("uploadStaticUniforms();") != 2:
    raise SystemExit("Both the same-size and allocation configure paths must upload pair-constant uniforms")
uniforms_start = SOURCE.index("private void uploadStaticUniforms()")
uniforms_end = SOURCE.index("    /**", uniforms_start)
uniform_setup = SOURCE[uniforms_start:uniforms_end]
for uniform_write in (
    "lumaProgram.integer(sourceLocation, SOURCE_UNIT);",
    "lumaProgram.vector(tapLocation, 0.23f / width, 0.23f / height);",
    "lumaProgram.integer(monochromeLocation, 0);",
    "lumaProgram.integer(engineHdrLocation, pqInput ? 1 : 0);",
):
    if uniform_setup.count(uniform_write) != 1:
        raise SystemExit(f"Pair-constant uniform must be uploaded once during configuration: {uniform_write}")
    if uniform_write in build:
        raise SystemExit(f"Pair-constant uniform must not be sent from the per-frame build path: {uniform_write}")
if build.count("drawLuma(textures[0], frameA)") != 1 or "if (frameA == frameB)" not in build:
    raise SystemExit("Identical source texture handles must use the single-extraction path")
if build.index("textureBAliasesA = true;") > build.index("checkGlError("):
    raise SystemExit("Luma alias state must be set before the completed pair is consumed")
draw_start = SOURCE.index("private void drawLuma(")
draw_end = SOURCE.index("private int allocateTexture(", draw_start)
draw_luma = SOURCE[draw_start:draw_end]
if "lumaProgram.use();" in draw_luma:
    raise SystemExit("The luma program must not be rebound by each draw helper")
if "lumaProgram.bindTexture(SOURCE_UNIT, GL_TEXTURE_2D, source);" not in draw_luma:
    raise SystemExit("Each extraction pass must only rebind the source texture")
for forbidden_uniform_name_call in ('.texture("', '.integer("', '.scalar("', '.vector("', '.matrix4("'):
    if forbidden_uniform_name_call in draw_luma:
        raise SystemExit(f"Uniform names must not be looked up in the draw helper: {forbidden_uniform_name_call}")

if "SOURCE_LUMA_COUNT = 2" not in MEMORY or "SOURCE_LUMA_COUNT" not in MEMORY:
    raise SystemExit("Memory plan must reserve exactly two full-resolution luma sources")
for token in (
    "uniform int monochrome",
    "uniform int engineHdr",
    "/* COLOR_FUNCTIONS */",
    "pqLinear(a)",
    "luminance2020(average)",
    "dot(average, vec3(0.299, 0.587, 0.114))",
):
    if token not in SHADER:
        raise SystemExit(f"Luma shader is missing its SDR/PQ luminance path: {token}")

print("GPU luma-pair source checks passed: two full-resolution R8 targets, color conversion shader, preflight memory identity, no hot-path allocation/readback/wait.")
