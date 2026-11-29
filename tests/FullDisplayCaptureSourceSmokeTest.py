#!/usr/bin/env python3
"""Regression guards for Android 13 secure-layer black capture and self-capture."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
service = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
overlay = (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
scope = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureScope.java").read_text(encoding="utf-8")
exclusion = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureSurfaceExclusion.java").read_text(encoding="utf-8")
activity = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")

visibility = service.split("@Override public void onCapturedContentVisibilityChanged(boolean shown)", 1)[1].split("\n    };", 1)[0]
checks = {
    "Android 13 remains on full-display MediaProjection":
        "if (sdkInt < 34) return FULL_DISPLAY;" in scope,
    "Android 14+ keeps the system source chooser":
        "return USER_CHOICE;" in scope and "MediaProjectionConfig.createConfigForUserChoice()" in activity,
    "Android 17 restricts capture to an app source":
        "PROJECTION_SOURCE_DISPLAY, false" in activity and
        "val appSource = android.media.projection.MediaProjectionConfig.PROJECTION_SOURCE_APP" in activity and
        ".setSourceEnabled(appSource, true)" in activity,
    "No Motion FG accessibility window is FLAG_SECURE":
        "flags |= WindowManager.LayoutParams.FLAG_SECURE" not in overlay,
    "Presentation host remains a non-secure transparent overlay":
        'screenLayout = layout(-1, -1, false, "Motion FG presentation")' in overlay,
    "Output SurfaceView itself remains non-secure":
        "surface.setSecure(false);" in overlay and "surface.setSecure(true);" not in overlay,
    "Quick-settings bubble and panel are not created as secure windows":
        'layout(bubbleSize, bubbleSize, true, "Motion FG controls")' in overlay and
        'layout(0, 0, true, "Motion FG quick settings")' in overlay and
        "if (secure) flags |= WindowManager.LayoutParams.FLAG_SECURE;" not in overlay,
    "Android 13 creates an excluded child layer before attaching EGL output":
        "CaptureSurfaceExclusion.create(surface," in overlay and
        "outputSurface = excludedOutput == null ? null : excludedOutput.surface();" in overlay and
        overlay.index("CaptureSurfaceExclusion.create(surface,") < overlay.index("render.setOutput(outputSurface,"),
    "The output is expanded only after capture exclusion succeeds":
        "outputReady && captureSafe" in overlay and
        "Build.VERSION.SDK_INT >= 34 || outputExcludedFromCapture" in overlay,
    "SurfaceFlinger output exclusion is applied to Motion FG's own child, not the read-only SurfaceView parent":
        ".setParent(parent)" in exclusion and "new Surface(child)" in exclusion and
        "setSkipScreenshot" in exclusion and "setSkipScreenshot.invoke(transaction, child, true)" in exclusion and
        'invoke(transaction, "show", new Class<?>[] { SurfaceControl.class }, child)' in exclusion and "transaction.apply()" in exclusion,
    "Android 13 EGL child resizes through SurfaceControl buffer sizing without hidden Surface geometry calls":
        "transaction.setBufferSize(currentControl, width, height)" in exclusion and
        'invoke(currentSurface, "setBuffersGeometry"' not in exclusion,
    "Unavailable OEM exclusion fails closed instead of self-capturing":
        "outputExcludedFromCapture = outputSurface != null;" in overlay and
        "outputReady && captureSafe" in overlay and
        "capture_output_exclusion_unavailable" in overlay,
    "The API 33 SurfaceView parent is transparent and is not the EGL target":
        "setFormat(PixelFormat.TRANSLUCENT)" in overlay and
        "clearTransparentHost(holder.getSurface())" in overlay and
        "render.setOutput(outputSurface" in overlay and "render.setOutput(holder.getSurface()" not in overlay,
    "Fullscreen sessions keep the renderer alive for full-display mode":
        "if (fullDisplayCapture)" in visibility and
        "whole-display capture ignores app visibility" in visibility,
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Android capture source regression failed: " + "; ".join(failed))
print("Android 13 secure-layer and self-capture regressions passed.")
