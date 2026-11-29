#!/usr/bin/env python3
"""Source regression for non-blocking Surface destruction and GL-thread cleanup."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
source = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
errors = []


def method_body(signature: str) -> str:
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


detach = method_body("void detachOutput()")
close = method_body("void close()")
output_usable = method_body("boolean outputUsable()")
restart = method_body("private void restartStream()")
consume = method_body("private void consumeInput()")
if "&& sourceFrameUsable" not in output_usable:
    errors.append("fullscreen output can expand before a source frame is validated")
if "sourceFrameUsable = false;" not in restart:
    errors.append("stream reset does not clear captured-source readiness")
if "sourceFrameUsable = false;" not in consume or "sourceFrameUsable = true;" not in consume:
    errors.append("black/new-frame probe results do not gate source readiness")
if "if (!canProbe) sourceFrameUsable = true;" not in consume:
    errors.append("devices without the optional probe cannot mark a received frame ready")
if "CountDownLatch" in source or "TimeUnit" in source or ".await(" in detach:
    errors.append("Surface detach still contains a blocking wait")
if "surfaceActive = false;" not in detach:
    errors.append("detach does not disable output immediately")
if "handler.post(" not in detach or "detach();" not in detach:
    errors.append("EGL detach is not queued to the GPU worker")
if "if (closed) return;" not in detach:
    errors.append("queued detach does not ignore a closed engine")
if "surfaceActive = false;" not in close:
    errors.append("close does not disable output before queuing resource cleanup")
if "handler.post(" not in close or "gpu.close()" not in close:
    errors.append("GPU resources are not closed through the worker handler")
if "finally" not in close or "worker.quitSafely()" not in close:
    errors.append("GPU worker shutdown is not guaranteed by finally")
if "sourceReady = null;" not in close:
    errors.append("close does not clear the pending capture callback reference")

if errors:
    raise SystemExit("\n".join("FAIL: " + error for error in errors))
print("MotionEngine detach and verified-source readiness checks passed")
