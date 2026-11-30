#!/usr/bin/env python3
"""Guard demo GPU lifecycle: render only while DemoActivity is foreground-visible."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
DEMO_PATH = ROOT / "app/kotlin/dev/lsiwo/motionfg/DemoActivity.kt"
ENGINE_PATH = ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java"
DEMO = DEMO_PATH.read_text(encoding="utf-8")
ENGINE = ENGINE_PATH.read_text(encoding="utf-8")


def method_body(source: str, signature: str) -> str:
    match = re.search(signature, source)
    if not match:
        raise SystemExit(f"Demo lifecycle guard failed: missing {signature}")
    start = source.find("{", match.end())
    if start < 0:
        raise SystemExit(f"Demo lifecycle guard failed: no body for {signature}")
    depth = 0
    for index in range(start, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[start + 1:index]
    raise SystemExit(f"Demo lifecycle guard failed: unterminated {signature}")


engine_create = DEMO.find("engine = MotionEngine(")
initial_suspend = DEMO.find("engine?.setSuspended(true)", engine_create)
source_size = DEMO.find("engine?.setSourceSize(", engine_create)
if min(engine_create, initial_suspend, source_size) < 0 or not engine_create < initial_suspend < source_size:
    raise SystemExit("Demo must queue initial suspension before source allocation can schedule rendering")

on_resume = method_body(DEMO, r"override fun onResume\(\)")
on_pause = method_body(DEMO, r"override fun onPause\(\)")
if "controller.hide(WindowInsets.Type.systemBars())" in DEMO or "applyImmersiveMode()" in DEMO:
    raise SystemExit("DemoActivity must keep Android status/navigation bars available during game UI use")
if "WindowInsets.statusBars" not in (ROOT / "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8"):
    raise SystemExit("Demo UI must respect Android status-bar insets")
if "WindowInsets.navigationBars" not in (ROOT / "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8"):
    raise SystemExit("Demo UI must respect Android navigation-bar insets")

if "super.onResume()" not in on_resume or "restoreSurfaceIfAvailable()" not in on_resume or "engine?.setSuspended(false)" not in on_resume:
    raise SystemExit("DemoActivity must restore a retained Surface before resuming the GPU pipeline")
if "engine?.setSuspended(true)" not in on_pause or "engine?.detachOutput()" not in on_pause or "super.onPause()" not in on_pause:
    raise SystemExit("DemoActivity must suspend and immediately gate output before leaving the foreground")
if on_pause.find("engine?.setSuspended(true)") > on_pause.find("super.onPause()") or on_pause.find("engine?.detachOutput()") > on_pause.find("super.onPause()"):
    raise SystemExit("DemoActivity must queue suspension and detach output before calling super.onPause")
restore = method_body(DEMO, r"private fun restoreSurfaceIfAvailable\(\)")
if "surface.isValid" not in restore or "engine?.setOutput(surface" not in restore or "engine?.resizeOutput(surface" not in restore:
    raise SystemExit("DemoActivity must reattach and resize a retained valid Surface on foreground resume")

suspend_body = method_body(ENGINE, r"void setSuspended\(boolean pause\)")
if "if (suspended == pause) return;" not in suspend_body or "restartStream();" not in suspend_body:
    raise SystemExit("MotionEngine suspension must remain idempotent and reset the stream timeline")
if "if (!pause)" not in suspend_body or "requestDraw();" not in suspend_body:
    raise SystemExit("MotionEngine must restart drawing after foreground resume")

if "surfaceActive = false;" not in ENGINE or "void detachOutput()" not in ENGINE:
    raise SystemExit("MotionEngine output detach must synchronously gate frame submission")

print("Demo Activity lifecycle guard passed: initial suspension, foreground Surface restore, immediate background detach and idempotent GPU stream reset.")
