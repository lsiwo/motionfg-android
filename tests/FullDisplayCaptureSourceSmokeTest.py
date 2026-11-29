#!/usr/bin/env python3
"""Regression guards for full-display capture and the secure-window black-screen bug."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
service = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
overlay = (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
scope = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureScope.java").read_text(encoding="utf-8")

pass_through = overlay.split("private static final int PASS_THROUGH", 1)[1].split(";", 1)[0]
visibility = service.split("@Override public void onCapturedContentVisibilityChanged(boolean shown)", 1)[1].split("\n    };", 1)[0]
checks = {
    "Android 14+ always uses the system user-choice flow":
        "if (sdkInt < 34) return FULL_DISPLAY;" in scope and "return USER_CHOICE;" in scope,
    "Android 13 is normalized to full-display capture":
        "if (sdkInt < 34) return FULL_DISPLAY;" in scope,
    "Android 17 disables display-wide projection and enables app capture":
        "setSourceEnabled(" in (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
        and "PROJECTION_SOURCE_DISPLAY, false" in (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
        and "val appSource = android.media.projection.MediaProjectionConfig.PROJECTION_SOURCE_APP" in (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
        and ".setSourceEnabled(appSource, true)" in (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8"),
    "Full-screen host window is not marked secure":
        "FLAG_SECURE" not in pass_through,
    "The transparent presentation host is non-secure":
        'screenLayout = layout(-1, -1, false, false, "Motion FG presentation")' in overlay,
    "Output SurfaceView is capturable and cannot black out the full-display source":
        "surface.setSecure(false);" in overlay and "surface.setSecure(true);" not in overlay,
    "Quick settings retain their independent secure-window option":
        "if (secure) flags |= WindowManager.LayoutParams.FLAG_SECURE;" in overlay,
    "Explicit full-display sessions ignore app visibility callbacks":
        "if (fullDisplayCapture)" in visibility and "whole-display capture ignores app visibility" in visibility,
    "Fullscreen sessions keep the renderer and overlay alive":
        "engine.setSuspended(false)" in visibility and "visible = true;" in visibility,
    "System app-selection mode keeps capture alive under Motion FG when selected app is still foreground":
        "isSelectedAppStillForeground(capturedAppPackage, foregroundPackage)" in visibility and
        "selected app remains foreground under Motion FG accessibility overlay" in visibility and
        "engine.setSuspended(true)" in visibility and "captured content hidden" in visibility,
    "Foreground package is read from the highest application window, not the overlay":
        "item.getType() != AccessibilityWindowInfo.TYPE_APPLICATION" in overlay and
        "item.getLayer()" in overlay and "item.getRoot()" in overlay and "root.getPackageName()" in overlay,
    "Whole-display source mode is read before projection callbacks":
        "CaptureScope.isFullDisplay(Build.VERSION.SDK_INT" in service,
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Full-display capture source regression failed: " + "; ".join(failed))
print("Full-display source and secure-overlay regressions passed.")
