#!/usr/bin/env python3
"""Source contract for the new launcher; not a Compose rendering test."""
from pathlib import Path
import hashlib
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
path = "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt"
ui = (ROOT / path).read_text(encoding="utf-8")
main = ui.split("internal fun MainScreen(", 1)[1].split("private fun CanvasDialog(", 1)[0]
frame = ui.split("private fun LauncherFrame(", 1)[1].split("private fun LauncherMetric(", 1)[0]
expected = ["\"theme_mode\"","CaptureScope.PREFERENCE","CaptureService.COUNTER","CaptureService.FPS","RenderSettings.ADAPTIVE","RenderSettings.EXPERIMENTAL_ENGINE","RenderSettings.FACTOR","RenderSettings.HDR","RenderSettings.LOW_LATENCY","RenderSettings.PROFILE","RenderSettings.SDR_WHITE","RenderSettings.SPATIAL_SR","RenderSettings.TARGET_FPS","RenderSettings.VSYNC"]
actual = sorted(set(re.findall(r"on(?:Int|Boolean)Setting\(([^,\n]+),", main)))
assert actual == expected, (actual, expected)
assert "rememberSaveable { mutableStateOf(0) }" in main
assert "if (page == 0)" in main and "if (page == 1)" in main and "if (page == 3)" in main
assert "onClick = onCaptureAction" in frame and "if (index == 2) onVideo() else onPage(index)" in frame
assert "BackHandler(enabled = page != 0)" in frame
# Accessibility source contract: navigation actions expose localized text labels
# and selected state; custom controls expose a stable visible label and role.
assert "NavigationBarItem(" in frame and "label = { Text(label" in frame
assert "selected = page == index" in frame
assert "NavigationBarItem(" in ui and "label = { Text(stringResource" in ui
assert "FilterChip(" in ui and "label = { Text(label" in ui
assert ".toggleable(value = checked, role = Role.Switch, onValueChange = onChecked)" in ui
assert "Switch(checked = checked, onCheckedChange = null)" in ui
assert "Button(onClick = onCaptureAction" in frame and "Text(state.launchLabel" in frame
assert "contentDescription = null" in ui  # Decorative logo only; visible title follows.
assert "SaveableStateProvider(page)" in frame
assert "maxHeight < 420.dp && maxWidth >= 560.dp" in frame
assert "launch(Modifier.weight(1f))" in frame and "navigation(Modifier.weight(2f))" in frame
assert "launch(Modifier.fillMaxWidth())" in frame and "navigation(Modifier.fillMaxWidth())" in frame
scroll = frame.split("LazyColumn(", 1)[1]
assert 'item(key = "launcher-header") { HeaderBar() }' in scroll and "content()" in scroll
assert frame.count("HeaderBar()") == 1
assert "WindowInsets.navigationBars" in frame and "WindowInsets.systemBars" in frame
for key in ("onCanvas", "onLanguage", "onOpenProject", "onOpenDemo"):
    assert main.count(key) >= 2, key
for folder in ("values", "values-ru"):
    resource = ET.parse(ROOT / "app/res" / folder / "strings.xml").getroot()
    for name in ["launcher_home","launcher_engine","launcher_settings","launcher_display","launcher_session"]:
        assert len(resource.findall(f"string[@name='{name}']")) == 1, name
pins = dict((line.split(None, 1)[1], line.split(None, 1)[0]) for line in
            (ROOT / "POST-M4.28-RUNTIME-SHA256.txt").read_text().splitlines()
            if re.match(r"^[0-9a-f]{64}\s", line))
assert hashlib.sha256((ROOT / path).read_bytes()).hexdigest() == pins[path]
activity_path = "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt"
activity = (ROOT / activity_path).read_text(encoding="utf-8")
poll = activity.split("private val sessionPoll = object : Runnable {", 1)[1].split("override fun attachBaseContext", 1)[0]
resume = activity.split("override fun onResume()", 1)[1].split("override fun onPause()", 1)[0]
pause = activity.split("override fun onPause()", 1)[1].split("private fun refreshUi()", 1)[0]
destroy = activity.split("override fun onDestroy()", 1)[1].split("private object Api33", 1)[0]
assert "if (!launcherResumed) return" in poll
assert "CaptureService.running != uiState.running" in poll
assert "(MotionOverlay.getActive() != null) != uiState.overlayReady" in poll
assert 'sessionPrefs.getString("status", "").orEmpty() != uiState.lastStatus' in poll
assert poll.count("refreshUi()") == 1
assert "if (launcherResumed) mainHandler.postDelayed(this, 500L)" in poll
assert "launcherResumed = true" in resume and "refreshUi()" in resume
assert resume.index("removeCallbacks(sessionPoll)") < resume.index("postDelayed(sessionPoll, 500L)")
assert "launcherResumed = false" in pause and "removeCallbacks(sessionPoll)" in pause
assert "launcherResumed = false" in destroy and "removeCallbacksAndMessages(null)" in destroy
assert 'sessionPrefs = getSharedPreferences("session", MODE_PRIVATE)' in activity
assert "postDelayed(::refreshUi, 180L)" not in activity
assert "RootAccess" not in activity and "onAccessMode" not in main
assert "CaptureService.CONSENT" in activity and "startForegroundService" in activity
assert hashlib.sha256((ROOT / activity_path).read_bytes()).hexdigest() == pins[activity_path]
print("Launcher glass source contract: PASS (settings, navigation, localization, lifecycle, exact pins)")


# All current supported locales must cover the same strings and formatting
# contract. Non-translatable entries retained in both files must agree.
def string_table(folder):
    root = ET.parse(ROOT / "app/res" / folder / "strings.xml").getroot()
    entries = root.findall("string")
    table = {element.attrib["name"]: element for element in entries}
    assert len(table) == len(entries), f"Duplicate resources: {folder}"
    assert all("".join(e.itertext()).strip() for e in entries), folder
    return table


english, russian = string_table("values"), string_table("values-ru")
assert set(english) == set(russian), (sorted(set(english)-set(russian)),
                                    sorted(set(russian)-set(english)))
format_token = re.compile(r"%(?:(\d+)\$)?([sdif])")
for name, original in english.items():
    translated = russian[name]
    assert original.get("formatted", "true") == translated.get("formatted", "true"), name
    assert original.get("translatable", "true") == translated.get("translatable", "true"), name
    a, b = "".join(original.itertext()), "".join(translated.itertext())
    if original.get("translatable") == "false":
        assert a == b, name
    if original.get("formatted") != "false":
        assert sorted(format_token.findall(a)) == sorted(format_token.findall(b)), name
locale_config = ET.parse(ROOT / "app/res/xml/app_languages.xml").getroot()
locales = [e.get("{http://schemas.android.com/apk/res/android}name")
           for e in locale_config.findall("locale")]
assert sorted(locales) == ["en", "ru"], locales
for source in (ui, activity):
    assert set(re.findall(r"(?<!android\.)\bR\.string\.(\w+)", source)) <= set(english)
print(f"Launcher localization: {len(english)} matched resources, format tokens and locale configuration passed.")
