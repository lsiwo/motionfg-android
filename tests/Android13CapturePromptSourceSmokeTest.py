#!/usr/bin/env python3
"""Regression tests for Android 13 full-screen capture and Android 14+ source selection."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
main = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
scope = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureScope.java").read_text(encoding="utf-8")
compose = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8")
en = (ROOT / "app/res/values/strings.xml").read_text(encoding="utf-8")
ru = (ROOT / "app/res/values-ru/strings.xml").read_text(encoding="utf-8")

checks = {
    "API 34 can explicitly force the primary display":
        "MediaProjectionConfig.createConfigForDefaultDisplay()" in main,
    "API 34 retains the Android app/display chooser":
        "MediaProjectionConfig.createConfigForUserChoice()" in main,
    "Android 13 always uses the standard full-screen consent intent":
        "else manager.createScreenCaptureIntent()" in main and "sdkInt < 34" in scope,
    "Android 14+ defaults to the system source chooser":
        "return sdkInt >= 34 ? USER_CHOICE : FULL_DISPLAY;" in scope,
    "Android 13 defaults to full display":
        "if (sdkInt < 34) return FULL_DISPLAY;" in scope,
    "Consent result carries the selected capture source":
        "putExtra(CaptureService.CAPTURE_SCOPE, captureScope)" in main,
    "Compose exposes the source selector on API 34+":
        "captureScopeSelectable = Build.VERSION.SDK_INT >= 34" in main and
        "CaptureScope.PREFERENCE" in compose,
    "English resources explain Android 13 full-screen capture":
        "Android 13 uses full-screen capture" in en and "App-only selection" in en,
    "Russian resources explain Android 13 full-screen capture":
        "Android 13 использует захват всего экрана" in ru and "Выбор только одного приложения" in ru,
    "Display-rate display note does not force a 60 Hz minimum":
        "DemoActivity.rateLimit(display).toInt().coerceAtLeast(15)" in main,
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Capture source prompt regression failed: " + "; ".join(failed))
print("Capture source prompt regression passed: API 33 full screen; API 34+ defaults to Android's app/display chooser.")
