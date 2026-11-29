#!/usr/bin/env python3
"""Guards retryable immutable-texture allocation and context-local memory accounting."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO_PATH = ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java"
SIZE_PATH = ROOT / "app/java/dev/lsiwo/motionfg/GlTextureSizeState.java"
MEMORY_PATH = ROOT / "app/java/dev/lsiwo/motionfg/GlTextureMemoryStats.java"
VIDEO = VIDEO_PATH.read_text(encoding="utf-8")
SIZE = SIZE_PATH.read_text(encoding="utf-8")
MEMORY = MEMORY_PATH.read_text(encoding="utf-8")


def method_body(source: str, signature: str) -> str:
    start = source.index(signature)
    opening = source.index("{", start)
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[opening + 1:index]
    raise SystemExit(f"Unterminated method: {signature}")


# The resource dimension key must be a success-only commit, never an attempted size.
for token in ("boolean matches(int requestedWidth, int requestedHeight)",
              "void commit(int allocatedWidth, int allocatedHeight)",
              "void invalidate()", "width = allocatedWidth;", "height = allocatedHeight;"):
    if token not in SIZE:
        raise SystemExit(f"Texture size state missing {token!r}")
if "width = requestedWidth" in SIZE or "height = requestedHeight" in SIZE:
    raise SystemExit("A size lookup must not mutate allocation state")

stage = method_body(VIDEO, "boolean ensureStage(")
if "discardStage();" not in stage or "stageSize.commit(w, h)" not in stage:
    raise SystemExit("Presentation-stage resize must discard stale storage and commit only on success")
if "glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE" not in stage:
    raise SystemExit("Presentation stage must be framebuffer-validated before its dimensions commit")
if "stageSize.invalidate();" not in method_body(VIDEO, "void discardStage()"):
    raise SystemExit("Discarding presentation storage must invalidate its dimensions")
if "ensureFsrTexture" in VIDEO or "ensureHistory" in VIDEO or "ensureGsr2Textures" in VIDEO:
    raise SystemExit("Retired upscaler/history texture allocators must not remain in GlVideo")

# 2D storage accounting is attached to the single immutable-allocation path.
texture = method_body(VIDEO, "int texture(int format, int w, int h)")
if texture.index("glTexStorage2D(GL_TEXTURE_2D, 1, format, w, h)") > texture.index("textureMemoryStats.allocated2d(id, w, h, bytesPerPixel)"):
    raise SystemExit("2D memory accounting must follow immutable storage creation")
for token in ("case GL_R8: return 1;", "case GL_RG8: return 2;", "case GL_RGBA8:",
              "case GL_RGB10_A2: return 4;", "case GL_RGBA16F: return 8;"):
    if token not in VIDEO:
        raise SystemExit(f"Texture memory format table missing {token!r}")
if "textureMemoryStats.allocatedExternal(externalTexture);" not in VIDEO:
    raise SystemExit("External SurfaceTexture GL name must be tracked separately from estimated 2D storage")
if "appendSummary(summary, memorySummary);" not in method_body(VIDEO, "String drainTextureStateSummary()"):
    raise SystemExit("Texture memory snapshot must be included in periodic renderer diagnostics")
delete = method_body(VIDEO, "private void deleteTextures(int[] ids)")
if delete.index("glDeleteTextures(ids.length, ids, 0)") > delete.index("textureMemoryStats.deleted(id)"):
    raise SystemExit("Texture memory release must be committed after glDeleteTextures")
if "textureMemoryStats.invalidateAll();" not in method_body(VIDEO, "@Override public void close()"):
    raise SystemExit("Context teardown must clear tracked live texture names")

for token in ("liveBytes=", "peakBytes=", "live2d=", "externalNames=", "unknownFormats=", "unknownDeletes="):
    if token not in MEMORY:
        raise SystemExit(f"Texture memory diagnostics missing {token!r}")
for token in ("saturatedMultiply", "saturatedAdd", "void invalidateAll()", "allocatedExternal", "unknownFormatAllocation"):
    if token not in MEMORY:
        raise SystemExit(f"Texture memory tracker missing {token!r}")

# No CPU uploads, texture copies, or GPU readbacks were found in the renderer.
for forbidden in ("glTexSubImage2D(", "glCopyTexImage2D(", "glCopyTexSubImage2D(", "glReadPixels("):
    if forbidden in VIDEO:
        raise SystemExit(f"Unexpected texture upload/copy/readback path found: {forbidden}")
if VIDEO.count("glGenTextures(") != 2:
    raise SystemExit("Texture creation path changed; re-audit app-owned 2D vs external texture accounting")

print("Texture allocation lifecycle source guard passed: retryable size commits, validated FBO allocations, context-local estimated storage, and no hidden upload/copy/readback path.")
