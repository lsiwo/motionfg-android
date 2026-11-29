#!/usr/bin/env python3
"""Source regression for serialized CaptureService lifecycle and teardown."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
service = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
state = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureSessionState.java").read_text(encoding="utf-8")
errors = []


def method_body(source: str, signature: str) -> str:
    start = source.find(signature)
    if start < 0:
        errors.append(f"missing method: {signature}")
        return ""
    opening = source.find("{", start)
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


on_start = method_body(service, "public int onStartCommand(Intent request, int flags, int startId)")
resize = method_body(service, "private void configureCapture(int width, int height)")
visibility = method_body(service, "@Override public void onCapturedContentVisibilityChanged(boolean shown)")
stop = method_body(service, "private void requestStop(String message)")
begin_stop = method_body(service, "private void beginStopping(String reason)")
destroy = method_body(service, "public void onDestroy()")

for name in ("IDLE", "CONSENT", "CAPTURING", "RESIZING", "SUSPENDED", "STOPPING"):
    if f"{name}," not in state and f"{name};" not in state:
        errors.append(f"state machine is missing {name}")
if "session.current() != CaptureSessionState.State.IDLE" not in on_start:
    errors.append("duplicate service starts are not rejected after the first session transition")
if "transitionTo(CaptureSessionState.State.CONSENT" not in on_start or "transitionTo(CaptureSessionState.State.RESIZING" not in on_start:
    errors.append("initial start does not pass through CONSENT and RESIZING")
if "request != sizeRequest" not in resize or "surface.isValid()" not in resize:
    errors.append("resize callback does not reject stale requests or invalid input surfaces")
if "transitionTo(settled" not in resize or "engine.setSuspended(!visible)" not in resize:
    errors.append("successful VirtualDisplay attachment does not settle into CAPTURING/SUSPENDED")
if "isSelectedAppStillForeground(capturedAppPackage, foregroundPackage)" not in visibility or "engine.setSuspended(true)" not in visibility or "engine.setSuspended(false)" not in visibility:
    errors.append("MediaProjection visibility callback must preserve capture when the selected app remains foreground and suspend only after navigation away")
if "topApplicationPackage()" not in visibility or "selected app remains foreground under Motion FG accessibility overlay" not in visibility:
    errors.append("MediaProjection visibility callback does not distinguish overlay occlusion from leaving the selected app")
if "session.current() != CaptureSessionState.State.RESIZING" not in visibility:
    errors.append("visibility changes must not overwrite an in-flight RESIZING state")
if "beginStopping(" not in stop or "stopSelf();" not in stop:
    errors.append("all stop requests must use the centralized stop transition")
if "++sizeRequest" not in begin_stop or "closing = true" not in begin_stop or "running = false" not in begin_stop:
    errors.append("STOPPING does not invalidate outstanding resize callbacks and close the session")
if destroy.find("oldCapture.release()") > destroy.find("oldProjection.stop()"):
    errors.append("VirtualDisplay must be released before MediaProjection.stop")
if destroy.find("oldProjection.stop()") > destroy.find("oldEngine.close()"):
    errors.append("MediaProjection must stop before the GL engine is closed")
if "unregisterCallback(projectionEvents)" not in destroy:
    errors.append("MediaProjection callback is not unregistered during teardown")

if errors:
    raise SystemExit("\n".join("FAIL: " + error for error in errors))
print("CaptureService state-machine source checks passed")
