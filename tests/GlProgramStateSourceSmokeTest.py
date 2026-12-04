#!/usr/bin/env python3
"""Guards shared active shader-program state caching and lifecycle integration."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
PROGRAM = (ROOT / "app/java/dev/lsiwo/motionfg/GlProgram.java").read_text(encoding="utf-8")
STATE = (ROOT / "app/java/dev/lsiwo/motionfg/GlProgramState.java").read_text(encoding="utf-8")

if "private final GlProgramState programState;" not in VIDEO or "programState = new GlProgramState();" not in VIDEO:
    raise SystemExit("GlVideo must own one active-program cache per EGL context")
if VIDEO.count("new GlProgram(") != 1 or VIDEO.count("textureState, programState, uniformCounters") != 1:
    raise SystemExit("All GLES 3.0 programs must be created through the same state-aware factory")
if "GlProgramState programState" not in PROGRAM or "this.programState = programState;" not in PROGRAM:
    raise SystemExit("GlProgram must retain the shared active-program tracker")
use_start = PROGRAM.index("    void use()")
use_end = PROGRAM.index("\n    int location(", use_start)
use_method = PROGRAM[use_start:use_end]
if "programState.needsUse(program)" not in use_method or "glUseProgram(program)" not in use_method or "programState.markUsed(program)" not in use_method or use_method.index("glUseProgram(program)") > use_method.index("programState.markUsed(program)"):
    raise SystemExit("GlProgram.use must suppress only redundant active-program switches")
if PROGRAM.count("glUseProgram(") != 1:
    raise SystemExit("All renderer glUseProgram calls must remain centralized in GlProgram.use")
for token in ("void texture(int uniformLocation, int unit, int target, int id)",
              "void bindTexture(int unit, int target, int id)",
              "void integer(int uniformLocation, int value)",
              "void scalar(int uniformLocation, float value)",
              "void vector(int uniformLocation, float x, float y)",
              "void matrix4(int uniformLocation, float[] values, int offset)",
              "integer(location(name), value);",
              "scalar(location(name), value);",
              "vector(location(name), x, y);",
              "matrix4(location(name), values, offset);"):
    if token not in PROGRAM:
        raise SystemExit(f"GlProgram must expose cached integer-location operations: {token}")
for token in ("boolean needsUse(int program)", "void markUsed(int program)", "invalidateProgram(int program)",
              "void invalidateAll()", "String drainSummary()", "useSkipped="):
    if token not in STATE:
        raise SystemExit(f"Program state helper is missing {token!r}")
if "programState.invalidateAll()" not in VIDEO:
    raise SystemExit("GlVideo close must invalidate the per-context program cache")
if "programState.invalidateProgram(program);" not in PROGRAM or PROGRAM.index("programState.invalidateProgram(program);") > PROGRAM.index("glDeleteProgram(program);"):
    raise SystemExit("A failed/deleted program must invalidate the shared program cache before deletion")
if "programState.drainSummary()" not in VIDEO or "gpu.drainTextureStateSummary()" not in (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8"):
    raise SystemExit("Program-state suppression counters must join existing pipeline diagnostics")

print("GL program state source guard passed: one per-context cache, shared across programs, safe reset and interval diagnostics.")
