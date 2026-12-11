#!/usr/bin/env python3
"""Source guards for the isolated, asynchronous GLES golden-frame output adapter."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/java/dev/lsiwo/motionfg"
TEST_APP = ROOT / "app/src/test/java/dev/lsiwo/motionfg"
adapter_path = TEST_APP / "EngineGlesOutputCaptureAdapter.java"
if not adapter_path.is_file():
    raise SystemExit("GLES output capture adapter must stay in the local test source set")
if (APP / "EngineGlesOutputCaptureAdapter.java").exists():
    raise SystemExit("GLES output capture adapter must not be packaged in the production APK")
adapter = adapter_path.read_text(encoding="utf-8")
gl_video = (APP / "GlVideo.java").read_text(encoding="utf-8")
motion_engine = (APP / "MotionEngine.java").read_text(encoding="utf-8")
verify_sh = (ROOT / "verify.sh").read_text(encoding="utf-8")
verify_ps1 = (ROOT / "tools/verify.ps1").read_text(encoding="utf-8")

required = (
    "GL_PIXEL_PACK_BUFFER",
    "GL_DRAW_FRAMEBUFFER_BINDING",
    "GL_READ_FRAMEBUFFER_BINDING",
    "GL_PACK_ROW_LENGTH",
    "GL_PACK_SKIP_ROWS",
    "GL_PACK_SKIP_PIXELS",
    "GL_STREAM_READ",
    "glReadPixels(0, 0, width, height, GL_RGBA, format.type, 0)",
    "glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0)",
    "glClientWaitSync(slot.fence, 0, 0L)",
    "glMapBufferRange(",
    "GL_PIXEL_PACK_BUFFER, 0, byteCount, GL_MAP_READ_BIT",
    "glUnmapBuffer(GL_PIXEL_PACK_BUFFER)",
    "output capture texture detach",
    "GL_TEXTURE_2D, 0, 0",
    "GlContext.ensureCurrent(context",
    "void abandonContext()",
    "rowOriginBottomLeft = true",
    "boolean submitTexture(",
    "List<CapturedFrame> pollCompleted()",
    "releaseSlot(slot);",
    "output capture fence polling",
)
failure_cleanup = (
    "int pollError = glGetError();",
    "releaseSlot(slot);",
    "GlContext.checkGlError(pollError, \"output capture fence polling\");",
)
positions = [adapter.find(token) for token in failure_cleanup]
if any(position < 0 for position in positions) or positions != sorted(positions):
    raise SystemExit("Failed fence polling must release its PBO slot before surfacing the GL error")

for token in required:
    if token not in adapter:
        raise SystemExit(f"GLES output capture adapter is missing required async/lifecycle contract: {token}")

if "glFinish()" in adapter:
    close_start = adapter.index("@Override public void close()")
    if "glFinish()" not in adapter[close_start:]:
        raise SystemExit("Unexpected blocking GPU completion call outside adapter cleanup")
    if "glFinish()" in adapter[:close_start]:
        raise SystemExit("Output capture submit/poll path must not block on GPU completion")

if "EngineGlesOutputCaptureAdapter" in gl_video or "EngineGlesOutputCaptureAdapter" in motion_engine:
    raise SystemExit("Test-only output capture adapter must not be wired into production rendering")

# Cleanup invariants: caller GL state is restored even if texture detach fails,
# a failed PBO map/copy/unmap cannot permanently consume a ring slot, and
# partially allocated constructor resources are fully released.
constructor = adapter[adapter.index("EngineGlesOutputCaptureAdapter(GlContext"):adapter.index("boolean submitTexture(")]
if "glDeleteBuffers(slotCount, buffers, 0);" not in constructor:
    raise SystemExit("Partial initialization must delete every generated PBO name")
if constructor.index("GlContext.checkGlError(framebufferError") > constructor.index("glDeleteFramebuffers(1, handles, 0);"):
    raise SystemExit("Context loss must be surfaced before framebuffer cleanup")
if "boolean previousPackBufferCaptured = false;" not in constructor:
    raise SystemExit("Constructor must track whether the caller PBO binding was captured")
if constructor.index("try {") > constructor.index("glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING"):
    raise SystemExit("Initialization GL state query must be covered by constructor cleanup")
submit_cleanup = adapter[adapter.index("boolean submitTexture("):adapter.index("List<CapturedFrame> pollCompleted()")]
if "try {" not in submit_cleanup or "glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0," not in submit_cleanup:
    raise SystemExit("Texture detach must be isolated from the unconditional GL state restore")
if "finally {" not in submit_cleanup or "Restore every caller-owned binding/state" not in submit_cleanup:
    raise SystemExit("Submit cleanup must restore caller GL state from a finally block")
poll_cleanup = adapter[adapter.index("List<CapturedFrame> pollCompleted()"):adapter.index("long droppedSamples()")]
for token in (
    "ByteBuffer mapped = null;",
    "catch (RuntimeException failure)",
    "if (mapped != null && !context.isContextLost())",
    "catch (RuntimeException unmapFailure)",
    "finally {",
    "releaseSlot(slot);",
):
    if token not in poll_cleanup:
        raise SystemExit(f"PBO polling failure recovery is missing: {token}")
recovery_start = poll_cleanup.index("catch (RuntimeException failure)")
recovery_end = poll_cleanup.index("throw failure;", recovery_start)
recovery = poll_cleanup[recovery_start:recovery_end]
if recovery.index("catch (RuntimeException unmapFailure)") > recovery.index("releaseSlot(slot);"):
    raise SystemExit("PBO slot release must still run after recovery unmap failure")
release_cleanup = adapter[adapter.index("private void releaseSlot(Slot slot)"):adapter.index("private void ensureOpen()")]
if release_cleanup.index("slot.inFlight = false;") > release_cleanup.index("GlContext.checkGlError"):
    raise SystemExit("PBO slot state must be reset before fence cleanup can throw")

if "EngineGlesOutputCaptureAdapterSourceSmokeTest.py" not in verify_sh:
    raise SystemExit("Linux verify.sh does not register the output capture adapter source test")
if "EngineGlesOutputCaptureAdapterSourceSmokeTest.py" not in verify_ps1:
    raise SystemExit("Windows verify.ps1 does not register the output capture adapter source test")

print("GLES output capture adapter source checks passed: bounded PBO ring, zero-timeout fences, no hot-path readback wait, context-loss cleanup and production isolation.")

# Java GLES20/30 glTexSubImage2D accepts Buffer, not a numeric offset.
# Offset zero must be represented by null with a verified nonzero unpack PBO.
upload_path = TEST_APP / "EngineGlesPboUploadAdapter.java"
upload = upload_path.read_text(encoding="utf-8")
submit = upload[upload.index("Lease submit("):upload.index("int textureIfReady(")]
tokens = (
    "glBindBuffer(GL_PIXEL_UNPACK_BUFFER,pbo[k]);",
    "glBufferSubData(GL_PIXEL_UNPACK_BUFFER,0,w*h*4,staging);",
    "glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING,boundUnpack,0);",
    'if(pbo[k]==0||boundUnpack[0]!=pbo[k])',
    "glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,(java.nio.Buffer)null);",
    'check("PBO 2D slot upload");fence(k);',
)
positions = [submit.find(token) for token in tokens]
if any(p < 0 for p in positions) or positions != sorted(positions):
    raise SystemExit("2D PBO upload must validate binding before null Buffer offset and fence after upload")
if "glTexSubImage3D(" in submit or "glFinish(" in submit:
    raise SystemExit("2D PBO path must remain independent of arrays and blocking GL completion")
if (APP / upload_path.name).exists():
    raise SystemExit("Research upload adapter must remain isolated from the production renderer")
print("GLES 2D upload Java API and PBO binding guards passed.")
