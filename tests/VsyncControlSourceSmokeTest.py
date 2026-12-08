#!/usr/bin/env python3
"""Source guards for the persisted, live EGL VSync control."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
def read(path):
    return (ROOT / path).read_text(encoding="utf-8")
SETTINGS = read("app/java/dev/lsiwo/motionfg/RenderSettings.java")
ENGINE = read("app/java/dev/lsiwo/motionfg/MotionEngine.java")
SERVICE = read("app/java/dev/lsiwo/motionfg/CaptureService.java")
OVERLAY = read("app/java/dev/lsiwo/motionfg/MotionOverlay.java")
MAIN = read("app/kotlin/dev/lsiwo/motionfg/MainActivity.kt")
COMPOSE = read("app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt")
EN = read("app/res/values/strings.xml")
RU = read("app/res/values-ru/strings.xml")
def require(condition, message):
    if not condition:
        raise AssertionError(message)
require('static final String VSYNC = "force_vsync";' in SETTINGS, "VSync preference key")
require("final boolean counter, lowLatency, adaptive, vsync, experimentalEngine, spatialSr;" in SETTINGS, "VSync and experimental engine state fields")
require("p.getBoolean(VSYNC, false)" in SETTINGS, "VSync defaults to disabled")
require("i.getBooleanExtra(VSYNC, false)" in SETTINGS and ".putExtra(VSYNC, vsync)" in SETTINGS, "VSync intent round-trip")
require("vsyncEnabled = settings.vsync;" in ENGINE, "engine initializes VSync")
require("gpu.egl.swapInterval(vsyncEnabled ? 1 : 0)" in ENGINE, "engine requests EGL interval 1 or 0")
require("(!vsyncEnabled && !swapIntervalFree)" in ENGINE, "interval-zero fallback respects explicit VSync-on")
require("if (vsyncChanged && gpu != null && window != null)" in ENGINE, "live switch updates EGL")
require("putBoolean(RenderSettings.VSYNC, changed.vsync)" in SERVICE, "service persists VSync")
require("putBoolean(COUNTER, changed.counter)" in SERVICE,
        "service persists the in-game FPS-counter choice for the next session")
require("updateSwapMode();" in ENGINE.split("private boolean recoverEglContext(", 1)[1],
        "EGL context recovery must re-apply the configured VSync swap interval")
require("profile.vsync, this::selectVsync" in OVERLAY, "in-game VSync switch")
require("state.vsync" in COMPOSE and "RenderSettings.VSYNC" in COMPOSE, "main VSync switch")
require("vsync = settings.vsync" in MAIN, "main UI state binding")
require('name="force_vsync"' in EN and 'name="force_vsync_hint"' in EN, "English labels")
require('name="force_vsync"' in RU and 'name="force_vsync_hint"' in RU, "Russian labels")
print("VSync control source guard passed.")
