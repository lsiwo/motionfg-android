#!/usr/bin/env python3
"""Source contract for the 1.4.7 normal UI and in-game overlay redesign."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
COMPOSE = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8")
MAIN = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
OVERLAY = (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
GRADLE = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
STRINGS_EN = (ROOT / "app/res/values/strings.xml").read_text(encoding="utf-8")
STRINGS_RU = (ROOT / "app/res/values-ru/strings.xml").read_text(encoding="utf-8")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


# Normal UI must have independent keyed lazy rows, rather than a LazyColumn
# containing one giant Column as a single item.
require("content: LazyListScope.() -> Unit" in COMPOSE,
        "AppFrame must expose LazyListScope so screens can declare independent items")
require("LazyColumn(" in COMPOSE and "content = content" in COMPOSE,
        "AppFrame must render the supplied keyed lazy content directly")
require("item { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }" not in COMPOSE,
        "A single monolithic column must not defeat LazyColumn virtualization")
for key in (
    "session-heading", "session-hero", "generation-controls", "quality-controls",
    "advanced-controls", "app-preferences", "video-heading", "video-source",
    "video-quality", "video-output", "video-export",
):
    require(f'item(key = "{key}")' in COMPOSE, f"Stable lazy item key missing: {key}")

# Critical session controls remain visible; diagnostic and infrequent options
# are kept in the expandable section.
main_screen = COMPOSE.split("internal fun MainScreen(", 1)[1].split(
    "private fun CanvasDialog(", 1)[0]
hero = main_screen.split('item(key = "session-hero")', 1)[1].split(
    'item(key = "generation-controls")', 1)[0]
advanced = main_screen.split('item(key = "advanced-controls")', 1)[1].split(
    'item(key = "app-preferences")', 1)[0]
launcher_frame = COMPOSE.split("private fun LauncherFrame(", 1)[1].split(
    "private fun LauncherMetric(", 1)[0]
require("LauncherFrame(page, { page = it }, onOpenVideo, state, onCaptureAction)" in main_screen,
        "MainScreen must pass the existing capture action to the launcher")
require("Button(onClick = onCaptureAction" in launcher_frame
        and "Text(state.launchLabel" in launcher_frame,
        "The persistent launch button must invoke the original start/stop action and label")
dock = launcher_frame.split("bottomBar = {", 1)[1].split(") { padding ->", 1)[0]
require("if (compactDock)" in dock
        and "launch(Modifier.weight(1f))" in dock
        and "launch(Modifier.fillMaxWidth())" in dock,
        "Both responsive docks must retain the launch action on every page")
require("state.goalText" in hero and "state.lastStatus" in hero,
        "Session output target and failure status must stay visible")
require("rememberSaveable { mutableStateOf(false) }" in main_screen,
        "Advanced section expansion must survive Activity recreation")
for token in (
    "CaptureService.FPS", "RenderSettings.VSYNC", "RenderSettings.HDR",
    "RenderSettings.EXPERIMENTAL_ENGINE", "showCanvas = true",
):
    require(token in advanced, f"Advanced control missing from expandable section: {token}")
require('Text(stringResource(R.string.app_release_version)' in COMPOSE,
        "The header must show the current app version from localized resources")
require("1.2.2" not in COMPOSE and "beta_label" not in COMPOSE,
        "The old hard-coded beta version badge must not remain")
require("name=\"app_release_version\"" in STRINGS_EN
        and "name=\"app_release_version\"" in STRINGS_RU,
        "English and Russian version labels must both exist")
# The displayed version must not drift from the packaged versionName.
RELEASE_VERSION = re.search(r'versionName\s*=\s*"([^"]+)"', GRADLE).group(1)
for label, resource in (("English", STRINGS_EN), ("Russian", STRINGS_RU)):
    shown = re.search(r'name="app_release_version"[^>]*>([^<]+)<', resource)
    require(shown is not None and shown.group(1) == RELEASE_VERSION,
            f"{label} app_release_version must equal the Gradle versionName {RELEASE_VERSION}")
require("name=\"advanced_controls_hint\"" in STRINGS_EN
        and "name=\"advanced_controls_hint\"" in STRINGS_RU,
        "Advanced controls helper copy must be localized")

# Keep the persisted theme system, apply the theme only to UI and do not
# restart the MediaProjection/GL pipeline when appearance changes.
require("MotionFgTheme(uiState.themeMode)" in MAIN,
        "Saved theme must reach the Compose UI")
require("R.string.quality_resolution_changes_apply_next_session" in advanced,
        "HDR and canvas controls must disclose that they only apply next session")
require('if (key == "theme_mode") MotionOverlay.getActive()?.refreshTheme()' in MAIN,
        "Theme changes must refresh the overlay without restarting capture")

# The in-game presentation stays pass-through. The touchable controls are
# separate; no visual UI refresh may detach the GPU output.
require("FLAG_NOT_TOUCHABLE" in OVERLAY and "if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;" in OVERLAY,
        "The fullscreen presentation must remain click-through")
require('layout(-1, -1, false, "Motion FG presentation")' in OVERLAY,
        "The fullscreen presentation must be a non-touchable overlay window")
require("panelAdvancedExpanded" in OVERLAY,
        "The in-game panel must keep a separate advanced-controls state")
populate = OVERLAY.split("private void populatePanelContents(Context c)", 1)[1].split(
    "private void selectFactor(", 1)[0]
advanced_block = populate.split("if (panelAdvancedExpanded)", 1)[1]
for token in (
    "Ui.switchRow(c, AppText.get(R.string.show_original)",
    "this::selectAdaptive", "this::selectFactor", "this::selectTargetFps",
    "AppText.get(R.string.profile_live_hint)",
):
    require(token in populate, f"Quick in-game controls missing: {token}")
for token in (
    "R.string.capture_fps_limit", "profile.fps", "profile.vsync",
    "profile.hdr == RenderSettings.HDR10", "profile.canvasWidth",
    "R.string.force_vsync", "this::selectCounter",
    "R.string.fps_counter", "R.string.quality_resolution_changes_apply_next_session",
):
    require(token in advanced_block,
            f"Advanced in-game option must stay behind the disclosure: {token}")
require('TextView advancedToggle = Ui.button(c' in populate
        and "panelAdvancedExpanded = !panelAdvancedExpanded" in populate,
        "In-game panel must expose an explicit Advanced toggle")
require("if (panel == target && target.isAttachedToWindow())" in OVERLAY,
        "A delayed scroll restore must never mutate a replacement panel")
require("bubble.setVisibility(shadeOpening || systemUiVisible ? View.GONE : View.VISIBLE);" in OVERLAY
        and "bubble.getVisibility()" in OVERLAY,
        "The FG touch bubble must yield to Android System UI without redundant visibility writes")
require("if (shadeOpening || systemUiVisible) return;" in OVERLAY,
        "The quick panel must not reopen above transient Android System UI")
require('getInt("bubble_x", -1)' in OVERLAY and 'getInt("bubble_y", -1)' in OVERLAY,
        "The draggable bubble position must be restored between service sessions")
require('putInt("bubble_x", bubbleX)' in OVERLAY and 'putInt("bubble_y", bubbleY)' in OVERLAY,
        "The draggable bubble position must be persisted")
drag_button = OVERLAY.split("private final class DragButton", 1)[1]
require("else persistBubblePosition();" in drag_button and "if (moving) persistBubblePosition();" in drag_button,
        "Bubble drag completion and cancellation must both preserve its last position")
configuration = OVERLAY.split("@Override public void onConfigurationChanged", 1)[1].split(
    "@Override public void onInterrupt", 1)[0]
for token in ("placeBubble();", "safeUpdateWindow(bubble, bubbleLayout", "placeMeter();",
              "placePanel();", "safeUpdateWindow(panel, panelLayout"):
    require(token in configuration, f"Overlay must re-place active windows after configuration change: {token}")
require("boolean show = !comparing && !systemUiVisible;" in OVERLAY
        and "surface.getVisibility() != View.VISIBLE" in OVERLAY
        and "surface.setVisibility(View.VISIBLE);" in OVERLAY
        and "surface.getAlpha() != (show ? 1f : 0f)" in OVERLAY
        and "surface.setAlpha(show ? 1f : 0f);" in OVERLAY,
        "Overlay visibility must stay idempotent and must not detach the EGL SurfaceView")

require('versionCode = 20001' in GRADLE and 'versionName = "2.0.0-alpha.1"' in GRADLE,
        "App build metadata must identify Motion FG 2.0.0 Alpha 1")

print("InterfaceRedesignSourceSmokeTest: PASS")
