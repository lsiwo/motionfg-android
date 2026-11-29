#!/usr/bin/env python3
"""Regression tests for API 33 full-display and API 34+/37 app-window capture paths."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
main = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
scope = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureScope.java").read_text(encoding="utf-8")
compose = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8")
en = (ROOT / "app/res/values/strings.xml").read_text(encoding="utf-8")
ru = (ROOT / "app/res/values-ru/strings.xml").read_text(encoding="utf-8")

checks = {
    "API 34+ uses the system source chooser":
        "MediaProjectionConfig.createConfigForUserChoice()" in main,
    "Android 17 enables only app-window projection":
        "PROJECTION_SOURCE_DISPLAY, false" in main and
        "PROJECTION_SOURCE_APP, true" in main and
        "PROJECTION_SOURCE_APP_CONTENT, false" in main and
        "setInitiallySelectedSource(appSource)" in main,
    "Android 13 always uses the standard full-screen consent intent":
        "else -> manager.createScreenCaptureIntent()" in main and "sdkInt < 34" in scope,
    "Android 14+ resolves to user-choice, not full-display":
        "if (sdkInt < 34) return FULL_DISPLAY;" in scope and "return USER_CHOICE;" in scope,
    "Consent result retains the effective capture-scope contract":
        "putExtra(CaptureService.CAPTURE_SCOPE, captureScope)" in main,
    "Compose presents API-specific capture guidance without a dangerous full-display switch":
        "Description(state.captureNote)" in compose and "captureScopeSelectable = false" in main,
    "English resources explain the API 33 limitation and app selection":
        "Android 13 supports full-display capture only" in en and
        "choose a single app" in en and "Android 17" in en,
    "Russian resources explain the API 33 limitation and app selection":
        "Android 13 поддерживает только захват всего дисплея" in ru and
        "выбрать одно приложение" in ru and "Android 17" in ru,
    "Display-rate display note does not force a 60 Hz minimum":
        "DemoActivity.rateLimit(display).toInt().coerceAtLeast(15)" in main,
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Capture source prompt regression failed: " + "; ".join(failed))
print("Capture source prompt regression passed: API 33 full display; API 34–36 user choice; API 37 app-only.")
