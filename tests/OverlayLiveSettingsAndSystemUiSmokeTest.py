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
require("if (refreshPanel && panel != null) rebuildPanelContents();" in sync,
        "Panel reconstruction must be conditional, not part of every live update")

# Full-screen rendering is click-through; only the bubble and compact control panel are touchable.
require("FLAG_NOT_TOUCHABLE" in OVERLAY and "if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;" in OVERLAY,
        "The presentation window must remain non-touchable")
require("FLAG_NOT_FOCUSABLE" in OVERLAY and "FLAG_NOT_TOUCH_MODAL" in OVERLAY,
        "Overlay controls must not steal keyboard focus or consume outside touches")
require("WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY" in OVERLAY,
        "Overlay windows must use the accessibility overlay permission path")
require("bubbleLayout.y = clamp(bubbleY < 0 ? top + Ui.dp(this, 54) : bubbleY, top, bottom);" in OVERLAY,
        "The draggable bubble must be constrained below system-bar insets")

# System UI transitions are coalesced on the main thread; notification shade is exposed via system action.
require("main.postDelayed(inspectWindows, 80L);" in OVERLAY,
        "Window-change bursts must be debounced")
require("performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)" in OVERLAY,
        "The quick panel must preserve an explicit notification-shade action")
require("boolean hidden = comparing || systemCovered || shadeOpening;" in OVERLAY,
        "Rendering must suspend while a system shade fully covers the game")
visibility_start = OVERLAY.index("private void applyOutputVisibility()")
visibility_end = OVERLAY.index("@Override public void onAccessibilityEvent", visibility_start)
visibility = OVERLAY[visibility_start:visibility_end]
require("int dimension = outputReady && captureSafe" in visibility,
        "System UI visibility must not resize the EGL host surface")
require("surface.setAlpha(show ? 1f : 0f);" in visibility,
        "System UI must hide generated output through compositor alpha without detaching EGL")

print("OverlayLiveSettingsAndSystemUiSmokeTest: PASS")
