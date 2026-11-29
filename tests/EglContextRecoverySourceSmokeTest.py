#!/usr/bin/env python3
"""Source regression for EGL_CONTEXT_LOST recovery and surface-loss handling."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
engine = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
context = (ROOT / "app/java/dev/lsiwo/motionfg/GlContext.java").read_text(encoding="utf-8")
video = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
errors = []


def method_body(source: str, signature: str) -> str:
    start = source.find(signature)
    if start < 0:
        errors.append(f"missing method: {signature}")
        return ""
    opening = source.find("{", start)
    if opening < 0:
        errors.append(f"missing method body: {signature}")
        return ""
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[opening + 1:index]
    errors.append(f"unterminated method: {signature}")
    return ""


swap = method_body(context, "boolean swap(long presentationNs)")
close_context = method_body(context, "void close()")
close_video = method_body(video, "@Override public void close()")
clear_errors = method_body(video, "private void clearGlErrors()")
recover = method_body(engine, "private boolean recoverEglContext(GlContext.EglException cause)")
swap_window = method_body(engine, "private boolean swapWindow()")

if "static final class EglException" not in context or "final int errorCode" not in context:
    errors.append("EGL failures are not represented by a typed exception with the numeric code")
if "EGL_CONTEXT_LOST" not in context or "EGL_BAD_SURFACE" not in context or "EGL_BAD_NATIVE_WINDOW" not in context:
    errors.append("EGL context-loss and surface-loss codes are not distinguished")
if "throw error(AppText.get(R.string.egl_could_not_present_the_frame))" not in swap:
    errors.append("eglSwapBuffers failure is not surfaced with its EGL error code")
if "if (!contextLost && current != EGL_NO_SURFACE)" not in close_context:
    errors.append("EGL close still tries to unbind a context already reported lost")
if "error == GlContext.GL_CONTEXT_LOST" not in clear_errors or "egl.contextLostFromGl()" not in clear_errors:
    errors.append("GL_CONTEXT_LOST is silently drained instead of triggering EGL recovery")
if "glGetError() == GlContext.GL_CONTEXT_LOST" not in close_video or "markContextLostFromGl()" not in close_video:
    errors.append("close does not detect a pending asynchronous GL_CONTEXT_LOST before resource deletion")
if "if (egl.isContextLost())" not in close_video or "input.release()" not in close_video or "stream.release()" not in close_video:
    errors.append("lost-context close does not release Surface wrappers without issuing GL deletes")
if "finally" not in close_video or "egl.close()" not in close_video:
    errors.append("GlVideo close does not guarantee EGL display/context cleanup")
if "discardStage()" in close_video.split("else", 1)[0]:
    errors.append("lost-context close still issues GL texture deletion commands")
if "new GlVideo(" not in recover or "configureSource()" not in recover:
    errors.append("recovery does not recreate GL resources and rebind the capture input surface")
if "gpu.egl.attach(desired)" not in recover or "restartStream()" not in recover:
    errors.append("recovery does not reattach the current output Surface and reset temporal history")
if "Output Surface was lost during EGL recovery" not in recover or "surfaceError.isSurfaceLost()" not in recover:
    errors.append("a lost output Surface during recovery is not handled independently of EGL context loss")
if "requestedWidth > 0 ? requestedWidth : outputWidth" not in recover or "requestedHeight > 0 ? requestedHeight : outputHeight" not in recover:
    errors.append("recovery does not preserve the last known output size if a resize callback has not arrived")
if "MAX_CONTEXT_RECOVERY_ATTEMPTS" not in engine or "contextRecoveryAttempts" not in recover:
    errors.append("EGL recovery attempts are not bounded")
if "requestedOutput = surface" not in engine or "requestedOutput = null" not in engine:
    errors.append("current Surface intent is not tracked across asynchronous EGL recovery")
if "recoverEglContext(error)" not in swap_window or "error.isSurfaceLost()" not in swap_window:
    errors.append("swap path does not distinguish context loss from native surface loss")
if "contextRecoveryAttempts = 0;" not in swap_window:
    errors.append("successful presentation does not reset the consecutive-recovery counter")
if "handleFailure(e);" not in engine:
    errors.append("render-loop failures do not pass through EGL recovery handling")

if errors:
    raise SystemExit("\n".join("FAIL: " + error for error in errors))
print("EGL context recovery source checks passed")
