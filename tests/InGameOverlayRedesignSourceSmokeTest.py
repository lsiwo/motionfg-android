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
    "gameFps > 0", "swapMetrics.rate()", "stats_scanout_unavailable", "d.getRefreshRate()",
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

# 1.5.1: panel diagnostics must not depend on the optional floating FPS counter.
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
require("reportFps = showFps || panelMetrics;" in ENGINE,
        "Engine meter must stay alive for an open panel when the floating counter is disabled")
require("void setPanelMetricsEnabled(boolean enabled)" in ENGINE,
        "Engine must expose an explicit panel-metrics switch")
require("engine.setPanelMetricsEnabled(true)" in OVERLAY
        and "engine.setPanelMetricsEnabled(false)" in OVERLAY,
        "Opening/closing the panel must enable/disable panel diagnostics")

# 1.5.1: the target-FPS heading must hide together with its inline grid.
generation_controls = OVERLAY.split("private void updateGenerationControls()", 1)[1].split(
    "private void selectTargetFps", 1
)[0]
require("targetLabel" in generation_controls
        and "targetLabel.setVisibility(profile.adaptive ? View.VISIBLE : View.GONE)" in generation_controls,
        "Fixed-multiplier mode must not leave an orphaned output-target heading")
require("targetLabel = Ui.text(c, AppText.get(R.string.output_fps_target)" in OVERLAY,
        "The output-target heading must be retained so its visibility can be controlled")

# 1.5.1: an external counter change reconciles an already-open panel.
counter_sync = OVERLAY.split("void setCounterEnabled(boolean enabled)", 1)[1].split(
    "private void updateMeter()", 1
)[0]
require("if (panel != null) rebuildPanelContents();" in counter_sync,
        "An external FPS-counter change must refresh the open panel controls")

# 1.5.1: the draggable counter has a real tap action for touch and accessibility.
require("meter.setOnClickListener(view -> togglePanel());" in OVERLAY
        and "meter.setContentDescription(AppText.get(R.string.fps_counter));" in OVERLAY,
        "The FPS counter must expose a click action and an accessible label")

# 1.5.1: a failed switch apply must keep the same rollback protection on every retry.
switcher = UI.split("static Switch switcher(", 1)[1].split("static LinearLayout switchRow(", 1)[0]
require("s.setOnCheckedChangeListener(listener[0]);" in switcher
        and "Switch retry failed" not in switcher,
        "Switch rollback must re-install the identical listener instead of a weaker replacement")

print("InGameOverlayRedesignSourceSmokeTest: PASS")
