#!/usr/bin/env python3
"""Ensure Android 13 receives full-screen capture guidance, not API-34-only instructions."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
main = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
en = (ROOT / "app/res/values/strings.xml").read_text(encoding="utf-8")
ru = (ROOT / "app/res/values-ru/strings.xml").read_text(encoding="utf-8")

checks = {
    "API 34 single-app picker guidance must be gated":
        "if (Build.VERSION.SDK_INT >= 34)" in main and
        "R.string.in_android_s_prompt_select_a_single_app_and_choose_the_game" in main,
    "API 34 capture config helper must be version-annotated":
        "@androidx.annotation.RequiresApi(34)" in main,
    "Android 13 must use the full-screen capture guidance":
        "R.string.android_13_screen_capture_note" in main,
    "English guidance must explain Android 13's full-screen consent":
        "On Android 13, confirm screen capture" in en and "Android 14 and newer" in en,
    "Russian guidance must explain Android 13's full-screen consent":
        "В Android 13 подтверди запись экрана" in ru and "Android 14" in ru,
    "Display-rate note must not impose an incorrect 60 Hz floor":
        "DemoActivity.rateLimit(display).toInt().coerceAtLeast(15)" in main,
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Android 13 capture prompt guard failed: " + "; ".join(failed))
print("Android 13 capture prompt source guard passed: API 33 full-screen prompt and API 34+ single-app guidance are distinct.")
