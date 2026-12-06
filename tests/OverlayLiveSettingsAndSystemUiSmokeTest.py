#!/usr/bin/env python3
"""Source-level guard for in-game live settings and system-window coexistence."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
SERVICE = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


# The overlay must use the effective settings snapshot from the capture service.
require(
    "overlay.show(engine, settings, changed -> updateLiveSettings(changed, true));" in SERVICE,
    "In-game controls must request a service-to-overlay settings sync",
)
require("RenderSettings effectiveSettings = settings;" in SERVICE,
        "CaptureService must snapshot the effective settings before posting to the overlay")
require("boolean rebuildPanel = resourceChange;" in SERVICE,
        "Only deferred resource-layout changes should rebuild quick settings")
require("current.syncSettings(effectiveSettings, rebuildPanel);" in SERVICE,
        "CaptureService must sync the effective settings back to the active overlay")
require("current == overlay" in SERVICE,
        "A delayed settings sync must not update a replacement accessibility service")

# Avoid destroying/recreating the overlay or EGL surface on every settings tap.
sync_start = OVERLAY.index("void syncSettings(RenderSettings current, boolean refreshPanel)")
sync_end = OVERLAY.index("void updateCaptureSize", sync_start)
sync = OVERLAY[sync_start:sync_end]
require("profile = current;" in sync, "Overlay settings snapshot must be refreshed")
require("updateGenerationControls();" in sync, "Adaptive controls must reflect the active state")
require("if (panel != null && (refreshPanel || modelChanged)) rebuildPanelContents();" in sync,
        "Panel reconstruction must be limited to deferred resource changes or a different effective settings snapshot")

# Full-screen rendering stays click-through. The draggable FPS counter must be
# a separate small touchable window; a child of the host cannot receive input.
require("FLAG_NOT_TOUCHABLE" in OVERLAY and "if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;" in OVERLAY,
        "The presentation window must remain non-touchable")
require("meterLayout = layout(-2, -2, true, \"Motion FG FPS counter\");" in OVERLAY
        and "windows.addView(meter, meterLayout);" in OVERLAY,
        "The FPS counter must use its own touchable accessibility window")
require("startX = meterLayout.x;" in OVERLAY and "startY = meterLayout.y;" in OVERLAY,
        "FPS dragging must track window coordinates rather than child margins")
require("FLAG_NOT_FOCUSABLE" in OVERLAY and "FLAG_NOT_TOUCH_MODAL" in OVERLAY,
        "Overlay controls must not steal keyboard focus or consume outside touches")
require("WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY" in OVERLAY,
        "Overlay windows must use the accessibility overlay permission path")
require("bubbleLayout.y = clamp(bubbleY < 0 ? top + Ui.dp(this, 54) : bubbleY, top, bottom);" in OVERLAY,
        "The draggable bubble must be constrained below system-bar insets")

# System UI visibility is checked only after a debounced accessibility event.
# The renderer must yield its pixels without suspending capture or the GPU worker.
require("performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)" in OVERLAY,
        "The quick panel must preserve an explicit notification-shade action")
require("engine.setSuspended(comparing);" in OVERLAY,
        "Only explicit original-frame comparison may suspend rendering")
require("void reassertComparisonSuspension()" in OVERLAY
        and "if (comparing && engine != null) engine.setSuspended(true);" in OVERLAY,
        "The overlay must re-assert its comparison hold after a service suspension change")
require("overlay.reassertComparisonSuspension();" in SERVICE,
        "Capture visibility/resize updates must not resume interpolation during original-frame comparison")
require("main.postDelayed(inspectSystemUi, 90L);" in OVERLAY,
        "System UI window inspection must be debounced instead of running for every event")
require("hasBlockingSystemUiWindow()" in OVERLAY and "AccessibilityWindowInfo.TYPE_SYSTEM" in OVERLAY,
        "System UI overlays must be identified from system windows")
window_probe_start = OVERLAY.index("private boolean hasBlockingSystemUiWindow()")
window_probe_end = OVERLAY.index("\n    void hide()", window_probe_start)
window_probe = OVERLAY[window_probe_start:window_probe_end]
require("item.isActive()" not in window_probe and "item.isFocused()" not in window_probe,
        "Persistent focused status/navigation bars must not be mistaken for transient panels")
require("bounds.height() >= displayHeight * 0.30f" in window_probe,
        "Generic System UI windows must cover a substantial display area before hiding output")
require("bubble.setVisibility(shadeOpening || systemUiVisible ? View.GONE : View.VISIBLE);" in OVERLAY,
        "The touchable in-game bubble must yield to System UI and be restored afterwards")
require("systemUiVisible = visible;" in OVERLAY,
        "Detected System UI visibility must be applied to the overlay state")
visibility_start = OVERLAY.index("private void applyOutputVisibility()")
visibility_end = OVERLAY.index("@Override public void onAccessibilityEvent", visibility_start)
visibility = OVERLAY[visibility_start:visibility_end]
require("int dimension = outputReady && captureSafe" in visibility,
        "The EGL host must keep its existing readiness-based size policy")
require("boolean show = !comparing && !systemUiVisible;" in visibility,
        "Generated output must yield while Android System UI is visible")
require("excludedOutput.setVisible(show);" in visibility,
        "Android 13 child SurfaceControl must also yield to System UI")
require("surface.setAlpha(show ? 1f : 0f);" in visibility,
        "Explicit comparison must hide generated output through compositor alpha without detaching EGL")

print("OverlayLiveSettingsAndSystemUiSmokeTest: PASS")

require("isHomeLauncher(event.getPackageName())" in OVERLAY
        and "isHomeLauncher(topApplicationPackage())" in OVERLAY
        and "Intent.CATEGORY_HOME" in OVERLAY,
        "Home must hide the game overlay immediately and keep it hidden during window inspection")
