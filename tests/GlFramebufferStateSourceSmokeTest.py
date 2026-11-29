#!/usr/bin/env python3
"""Guards transactional GL framebuffer state caching and interval diagnostics."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
STATE = (ROOT / "app/java/dev/lsiwo/motionfg/GlFramebufferState.java").read_text(encoding="utf-8")

if "private final GlFramebufferState framebufferState = new GlFramebufferState();" not in VIDEO:
    raise SystemExit("GlVideo must own a per-context framebuffer state cache")

target_start = VIDEO.index("void target(int texture, int w, int h)")
target_end = VIDEO.index("/** Return to the EGL window/default framebuffer", target_start)
target = VIDEO[target_start:target_end]
for token in ("framebufferState.needsFramebufferBind(framebuffer)",
              "framebufferState.needsColorAttachment(texture)",
              "framebufferState.needsViewport(w, h)"):
    if token not in target:
        raise SystemExit(f"target() is missing cached GL state transition: {token}")
for ordered in (
    ("framebufferState.needsFramebufferBind(framebuffer)", "glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)",
     "framebufferState.markFramebufferBound(framebuffer)"),
    ("framebufferState.needsColorAttachment(texture)",
     "glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)",
     "framebufferState.markColorAttached(texture)"),
    ("framebufferState.needsViewport(w, h)", "glViewport(0, 0, w, h)",
     "framebufferState.markViewport(w, h)"),
):
    positions = [target.index(token) for token in ordered]
    if positions != sorted(positions):
        raise SystemExit(f"Framebuffer cache must commit after the GLES command: {ordered}")
if target.count("glBindFramebuffer(") != 1 or target.count("glFramebufferTexture2D(") != 1:
    raise SystemExit("target() must issue binds/attachments only behind cache transition checks")

if "private void bindDefaultFramebuffer(int w, int h)" not in VIDEO:
    raise SystemExit("Default framebuffer switches must pass through the state cache")
default_start = VIDEO.index("private void bindDefaultFramebuffer(int w, int h)")
default_end = VIDEO.index("int texture(", default_start)
default = VIDEO[default_start:default_end]
for ordered in (
    ("framebufferState.needsFramebufferBind(0)", "glBindFramebuffer(GL_FRAMEBUFFER, 0)",
     "framebufferState.markFramebufferBound(0)"),
    ("framebufferState.needsViewport(w, h)", "glViewport(0, 0, w, h)",
     "framebufferState.markViewport(w, h)"),
):
    positions = [default.index(token) for token in ordered]
    if positions != sorted(positions):
        raise SystemExit(f"Default framebuffer cache must commit after GLES: {ordered}")
if VIDEO.count("glBindFramebuffer(GL_FRAMEBUFFER, 0)") != 1:
    raise SystemExit("Direct default framebuffer binds must be centralized")
if VIDEO.count("glViewport(0, 0,") != 2:
    raise SystemExit("Viewport changes must be centralized behind the cache")

delete_start = VIDEO.index("private void deleteTextures(int[] ids)")
delete_end = VIDEO.index("private static int ceil(", delete_start)
delete = VIDEO[delete_start:delete_end]
if delete.index("framebufferState.invalidateTexture(id)") > delete.index("glDeleteTextures("):
    raise SystemExit("Texture deletion must invalidate an attached-texture cache before deleting GL storage")

for token in ("private int boundFramebuffer;", "private int colorAttachment = -1;",
              "private int viewportWidth = -1;", "boolean needsFramebufferBind(int framebuffer)",
              "void markFramebufferBound(int framebuffer)", "boolean needsColorAttachment(int texture)",
              "void markColorAttached(int texture)", "boolean needsViewport(int width, int height)",
              "void markViewport(int width, int height)", "String drainSummary()"):
    if token not in STATE:
        raise SystemExit(f"Framebuffer state tracker is missing {token!r}")
if "String framebufferSummary = framebufferState.drainSummary();" not in VIDEO:
    raise SystemExit("Framebuffer suppression counters must be included in renderer diagnostics")
if "framebufferState.invalidateAll();" not in VIDEO:
    raise SystemExit("Framebuffer state cache must be invalidated during teardown")

print("GL framebuffer source guard passed: transactional FBO binds, attachments and viewport reuse, deletion invalidation and diagnostics.")
