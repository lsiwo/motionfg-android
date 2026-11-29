#!/usr/bin/env python3
"""Guards transactional shared texture binding and sampler-state caching."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
PROGRAM = (ROOT / "app/java/dev/lsiwo/motionfg/GlProgram.java").read_text(encoding="utf-8")
STATE = (ROOT / "app/java/dev/lsiwo/motionfg/GlTextureState.java").read_text(encoding="utf-8")
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")

if "private final GlTextureState textureState;" not in VIDEO:
    raise SystemExit("GlVideo must own one shared per-context texture cache")
if "GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS" not in VIDEO or "new GlTextureState(scratch[0])" not in VIDEO:
    raise SystemExit("Texture cache must be sized from the current GL context's supported units")
if VIDEO.count("new GlProgram(") != 1:
    raise SystemExit("All remaining GLES 3.0 programs must use the single shared program factory")
if VIDEO.count("glBindTexture(") != 1 or VIDEO.count("glActiveTexture(") != 1:
    raise SystemExit("GlVideo texture allocation binds must be centralized through the shared cache")

for source, start_token, end_token, ordered in (
    (PROGRAM, "    void texture(String name, int unit, int target, int id)", "\n    void integer(",
     ("textureState.needsActivate(unit)", "glActiveTexture(GL_TEXTURE0 + unit)",
      "textureState.markActivated(unit)", "textureState.needsBind(unit, target, id)",
      "glBindTexture(target, id)", "textureState.markBound(unit, target, id)", "integer(name, unit)")),
    (VIDEO, "private void parameters(", "private void deleteTextures(",
     ("textureState.needsActivate(0)", "glActiveTexture(GL_TEXTURE0)",
      "textureState.markActivated(0)", "textureState.needsBind(0, type, id)",
      "glBindTexture(type, id)", "textureState.markBound(0, type, id)")),
):
    start = source.index(start_token)
    end = source.index(end_token, start)
    body = source[start:end]
    positions = [body.index(token) for token in ordered]
    if positions != sorted(positions):
        raise SystemExit(f"Texture state transition must commit after GLES calls: {ordered}")

if PROGRAM.count("glBindTexture(") != 1 or PROGRAM.count("glActiveTexture(") != 1:
    raise SystemExit("GlProgram must not issue uncached texture state calls")
if "uniformState.needsIntWrite(uniformLocation, value)" not in PROGRAM or "glUniform1i(uniformLocation, value)" not in PROGRAM:
    raise SystemExit("Sampler units must use the same per-program integer uniform cache")

allocation = VIDEO[VIDEO.index("private void parameters("):VIDEO.index("private void deleteTextures(")]
if "glTexParameteri(type, GL_TEXTURE_MIN_FILTER, GL_LINEAR)" not in allocation:
    raise SystemExit("New texture objects must retain explicit linear filter initialization")
if "glTexParameteri(type, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)" not in allocation:
    raise SystemExit("New texture objects must retain explicit clamp initialization")

delete_start = VIDEO.index("private void deleteTextures(int[] ids)")
delete_end = VIDEO.index("private static int ceil(", delete_start)
delete = VIDEO[delete_start:delete_end]
if "textureState.invalidateTexture(id)" not in delete:
    raise SystemExit("Deleting a texture must invalidate every cached unit binding")
if delete.index("textureState.invalidateTexture(id)") > delete.index("glDeleteTextures("):
    raise SystemExit("Texture-cache invalidation must precede GL deletion")

for token in ("boolean needsActivate(int unit)", "void markActivated(int unit)",
              "boolean needsBind(int unit, int target, int texture)",
              "void markBound(int unit, int target, int texture)",
              "void invalidateTexture(int texture)", "void invalidateAll()",
              "TARGET_2D", "TARGET_EXTERNAL_OES", "String drainSummary()"):
    if token not in STATE:
        raise SystemExit(f"Texture state helper is missing {token!r}")
if "drainTextureStateSummary()" not in VIDEO or "gpu.drainTextureStateSummary()" not in ENGINE:
    raise SystemExit("Texture-cache suppression counters must be connected to the existing 5-second diagnostic")
if "finally {\n            textureState.invalidateAll();" not in VIDEO:
    raise SystemExit("Texture cache must be invalidated as part of context teardown")

print("GL texture state source guard passed: transactional shared unit/target cache, sampler reuse, deletion invalidation and interval diagnostics.")
