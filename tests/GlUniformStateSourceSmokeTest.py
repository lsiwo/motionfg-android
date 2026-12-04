#!/usr/bin/env python3
"""Guards safe, per-program uniform caching and centralized GLES uniform writes."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
VIDEO_PATH = ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java"
PROGRAM_PATH = ROOT / "app/java/dev/lsiwo/motionfg/GlProgram.java"
STATE_PATH = ROOT / "app/java/dev/lsiwo/motionfg/GlUniformState.java"
VIDEO = VIDEO_PATH.read_text(encoding="utf-8")
PROGRAM = PROGRAM_PATH.read_text(encoding="utf-8")
STATE = STATE_PATH.read_text(encoding="utf-8")

if "private final GlUniformState.Counters uniformCounters;" not in VIDEO:
    raise SystemExit("GlVideo must own one diagnostic counter set per EGL context")
if "uniformCounters = new GlUniformState.Counters();" not in VIDEO:
    raise SystemExit("GlVideo must initialize uniform diagnostics before creating programs")
if VIDEO.count("new GlProgram(") != 1 or VIDEO.count("textureState, programState, uniformCounters") != 1:
    raise SystemExit("All remaining programs must share the context-level diagnostics through the program factory")
if "private final GlUniformState uniformState;" not in PROGRAM or "new GlUniformState(uniformCounters)" not in PROGRAM:
    raise SystemExit("Each GlProgram must own an independent uniform-value cache")

# All GLES uniform writes must be centralized in GlProgram's guarded wrappers.
for path in (ROOT / "app/java/dev/lsiwo/motionfg").rglob("*.java"):
    source = path.read_text(encoding="utf-8")
    if path != PROGRAM_PATH and re.search(r"\bglUniform[A-Za-z0-9_]*\s*\(", source):
        raise SystemExit(f"Raw GLES uniform update escaped GlProgram: {path.relative_to(ROOT)}")
for token in ("glUniform1i(uniformLocation, value)", "glUniform1f(uniformLocation, value)",
              "glUniform2f(uniformLocation, x, y)",
              "glUniformMatrix4fv(uniformLocation, 1, false, values, offset)"):
    if token not in PROGRAM:
        raise SystemExit(f"Central uniform writer is missing {token!r}")
for token in ("needsIntWrite", "markIntWritten", "needsFloatWrite", "markFloatWritten",
              "needsVec2Write", "markVec2Written", "needsMat4Write", "markMat4Written"):
    if token not in PROGRAM:
        raise SystemExit(f"GlProgram must use uniform cache operation {token!r}")

# Every GLES write must be followed by a commit; cache candidates are never committed first.
for gl_call, commit in (("glUniform1i(uniformLocation, value)", "markIntWritten(uniformLocation, value)"),
                        ("glUniform1f(uniformLocation, value)", "markFloatWritten(uniformLocation, value)"),
                        ("glUniform2f(uniformLocation, x, y)", "markVec2Written(uniformLocation, x, y)"),
                        ("glUniformMatrix4fv(uniformLocation, 1, false, values, offset)",
                         "markMat4Written(uniformLocation, values, offset)")):
    if PROGRAM.index(gl_call) > PROGRAM.index(commit):
        raise SystemExit(f"Uniform cache must commit only after {gl_call}")
if "samplerUnits" in PROGRAM:
    raise SystemExit("Sampler uniform caching must use the shared per-program integer uniform cache")
if "p.matrix4(locations.transform, matrix, 0);" not in VIDEO or "signature.matrix4(signatureTransformLocation, matrix, 0);" not in VIDEO:
    raise SystemExit("Both capture and signature transform matrix updates must use the uniform cache")
if "glUniformMatrix4fv" in VIDEO:
    raise SystemExit("GlVideo must not write matrix uniforms outside GlProgram")
if "uniformCounters.drainSummary()" not in VIDEO or "gpu.drainTextureStateSummary()" not in (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8"):
    raise SystemExit("Uniform suppression diagnostics must join the existing periodic renderer report")
for token in ("Float.floatToRawIntBits", "ValueTable", "MatrixTable", "TYPE_INT", "TYPE_FLOAT", "TYPE_VEC2",
              "void invalidateAll()", "location < 0", "intSkipped=", "floatSkipped=", "vec2Skipped=", "mat4Skipped="):
    if token not in STATE:
        raise SystemExit(f"Uniform state helper is missing {token!r}")

print("GL uniform state source guard passed: per-program caches, guarded int/float/vec2/mat4 writes and interval diagnostics.")
