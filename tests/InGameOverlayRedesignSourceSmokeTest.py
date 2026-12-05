#!/usr/bin/env python3
"""Regressions for the Motion FG 1.5.0 in-game overlay and live settings."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
UI = (ROOT / "app/java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
SERVICE = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
EN = (ROOT / "app/res/values/strings.xml").read_text(encoding="utf-8")
RU = (ROOT / "app/res/values-ru/strings.xml").read_text(encoding="utf-8")


def require(ok: bool, message: str) -> None:
    if not ok:
        raise AssertionError(message)


for token in (
    "quickStatus", "inputRateValue", "outputRateValue", "displayRateValue",
    "R.string.game_panel_input", "R.string.game_panel_output", "R.string.game_panel_display",
    "gameFps > 0", "outputFps > 0", "d.getRefreshRate()",
):
    require(token in OVERLAY, f"Live game-panel metric is missing: {token}")
meter_update = OVERLAY.split("private void updateMeter()", 1)[1].split(
    "private static void setTextIfChanged", 1
)[0]
counter_guard = meter_update.index("if (meter != null && profile.counter")
input_update = meter_update.index("if (inputRateValue != null)")
require(counter_guard < input_update,
        "Input/output panel metrics must update outside the optional floating-counter guard")
require("comparing ? AppText.get(R.string.original_game)" in meter_update
        and "outputReady ? AppText.get(R.string.status_live)" in meter_update,
        "Session state must distinguish comparison, live output and waiting-for-first-frame")

require("static LinearLayout pillGrid(" in UI, "An inline FPS choice grid must exist")
populate = OVERLAY.split("private void populatePanelContents(Context c)", 1)[1].split(
    "private void stopCaptureNow()", 1
)[0]
require("Ui.pillGrid(" in populate and "Ui.choice(" not in populate,
        "Target FPS selection must remain inline and non-modal")
require("FLAG_WATCH_OUTSIDE_TOUCH" in OVERLAY and "MotionEvent.ACTION_OUTSIDE" in OVERLAY,
        "The panel must dismiss on an outside tap")
require("panel.setFillViewport(true)" in OVERLAY,
        "The panel scroll container must fill its available viewport")

require("stopConfirmationVisible" in OVERLAY
        and "game_panel_stop_confirm_title" in OVERLAY
        and "game_panel_keep_running" in OVERLAY
        and "game_panel_stop_now" in OVERLAY,
        "Stopping capture must have a clear confirmation and cancel action")
require("stopService(new Intent(this, CaptureService.class))" in OVERLAY,
        "Confirmed stop must terminate the capture service")
require("private void beginStopping(String reason)" in SERVICE
        and "oldEngine.close()" in SERVICE,
        "Capture service must keep its single cleanup path when stopped from the overlay")

constructors = OVERLAY.split("new RenderSettings(")[1:]
require(len(constructors) == 4,
        f"Expected four overlay RenderSettings snapshots, found {len(constructors)}")
for index, source in enumerate(constructors, start=1):
    snippet = source.split(");", 1)[0]
    require("profile.experimentalEngine" in snippet,
            f"Overlay settings snapshot {index} drops experimentalEngine preference")

sync = OVERLAY.split("void syncSettings(RenderSettings current, boolean refreshPanel)", 1)[1].split(
    "private static boolean sameSettings", 1
)[0]
require("modelChanged = !sameSettings(profile, current)" in sync
        and "refreshPanel || modelChanged" in sync,
        "Open overlay must reconcile external settings without rebuilding on every local click")
same = OVERLAY.split("private static boolean sameSettings", 1)[1].split(
    "void updateCaptureSize", 1
)[0]
require("left.experimentalEngine == right.experimentalEngine" in same
        and "left.vsync == right.vsync" in same,
        "Settings reconciliation must compare every persisted engine and pacing option")

for key in (
    "game_panel_input", "game_panel_output", "game_panel_display",
    "game_panel_stop_action", "game_panel_stop_confirm_title",
    "game_panel_stop_confirm_message", "game_panel_stop_now",
    "game_panel_keep_running", "game_panel_low_latency_hint",
):
    require(f'name="{key}"' in EN and f'name="{key}"' in RU,
            f"English/Russian game panel string is missing: {key}")

print("InGameOverlayRedesignSourceSmokeTest: PASS")
