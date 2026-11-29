#!/usr/bin/env python3
"""Guard the M2.5 Compose screen migration without requiring an Android SDK."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
PKG = APP / "kotlin/dev/lsiwo/motionfg"
MAIN = (PKG / "MainActivity.kt").read_text(encoding="utf-8")
VIDEO = (PKG / "VideoActivity.kt").read_text(encoding="utf-8")
DEMO = (PKG / "DemoActivity.kt").read_text(encoding="utf-8")
UI = (PKG / "MotionComposeUi.kt").read_text(encoding="utf-8")
GRADLE = (APP / "build.gradle.kts").read_text(encoding="utf-8")
LINT_CONFIG = ET.parse(ROOT / "lint.xml").getroot()
MANIFEST = ET.parse(APP / "AndroidManifest.xml").getroot()

for label, source in (("Main", MAIN), ("Video", VIDEO), ("Demo", DEMO)):
    if "ComponentActivity" not in source or "setContent" not in source or "MotionFgTheme" not in source:
        raise SystemExit(f"Compose migration guard failed: {label} activity is not hosted by ComponentActivity/Compose")

if "getSharedPreferences(\"settings\"" not in MAIN or "refreshUi()" not in MAIN:
    raise SystemExit("Main screen settings must be restored from the existing SharedPreferences contract")
if "registerForActivityResult(ActivityResultContracts.StartActivityForResult())" not in MAIN:
    raise SystemExit("Main screen must preserve the MediaProjection consent Activity Result flow")
if "setAction(CaptureService.COUNTER_CHANGED)" not in MAIN:
    raise SystemExit("Main screen must preserve live FPS counter updates to CaptureService")
if "rememberSaveable" not in UI or "advancedExpanded" not in UI:
    raise SystemExit("Compose screen-local settings dialogs/expanded UI must survive configuration recreation")

if "import android.os.Bundle" not in VIDEO:
    raise SystemExit("VideoActivity must import Bundle for the ComponentActivity.onCreate signature")
if not re.search(r"(?m)^\s*override fun onCreate\(savedInstanceState: Bundle\?\)", VIDEO):
    raise SystemExit("VideoActivity must override ComponentActivity.onCreate(Bundle?)")
if "AndroidViewModel" not in VIDEO or "ViewModelProvider(this)" not in VIDEO:
    raise SystemExit("Video export must be retained in a ViewModel across Activity recreation")
if "ActivityResultContracts.OpenDocument()" not in VIDEO or 'CreateDocument("video/mp4")' not in VIDEO:
    raise SystemExit("Video screen must preserve SAF OpenDocument/CreateDocument contracts")
if "takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)" not in VIDEO:
    raise SystemExit("Video source URI read grant must be persisted explicitly")
if "input_uri" not in VIDEO or "export_in_progress" not in VIDEO or "onCleared()" not in VIDEO:
    raise SystemExit("Video ViewModel must persist source selection and handle interrupted export lifecycle")
if "worker.shutdownNow()" not in VIDEO or "cancelled.set(true)" not in VIDEO:
    raise SystemExit("Video ViewModel must cancel background export work when permanently cleared")
if "cacheDir.listFiles" not in VIDEO or 'file.name.startsWith("motionfg-")' not in VIDEO:
    raise SystemExit("An interrupted video export must clean only its own stale cache MP4 files")
if "could_not_keep_access_to_selected_video" not in VIDEO:
    raise SystemExit("Video selection must not save a URI when the persistable read grant cannot be retained")
if "mainHandler.removeCallbacksAndMessages(null)" not in MAIN or "override fun onDestroy()" not in MAIN:
    raise SystemExit("Main Activity must remove pending Handler callbacks when destroyed")

if "AndroidView(" not in UI or "SurfaceView" not in UI:
    raise SystemExit("Demo SurfaceView must remain hosted by AndroidView rather than replacing the renderer")
if "onSurfaceCreated" not in UI or "onSurfaceDestroyed" not in UI:
    raise SystemExit("Demo SurfaceView lifecycle callbacks are not connected to the existing engine")
if "engine?.close()" not in DEMO or "engine?.detachOutput()" not in DEMO:
    raise SystemExit("Demo Activity must detach its output surface and close the Java MotionEngine")
if "engine?.setDemoSettings(value)" not in DEMO or "engine?.setDemoOutputMode(enabled, state.targetFps)" not in DEMO:
    raise SystemExit("Demo frame multiplier must update the existing Java MotionEngine without a retired scaler argument")

if not re.search(r"(?m)^\s*compileSdk\s*=\s*37\s*$", GRADLE):
    raise SystemExit("Compose 1.12.1 requires compileSdk 37")
if "sourceCompatibility = JavaVersion.VERSION_11" not in GRADLE or "targetCompatibility = JavaVersion.VERSION_11" not in GRADLE:
    raise SystemExit("Compose dependencies require Java and AGP built-in Kotlin bytecode targets aligned to JVM 11")
if "VERSION_1_8" in GRADLE:
    raise SystemExit("Obsolete JVM 1.8 target causes Compose inline bytecode compilation failures")
if "targetSdk = if (android13CompatBuild) 31 else 35" not in GRADLE \
        or "maxSdk = if (android13CompatBuild) 33 else null" not in GRADLE:
    raise SystemExit("M2.5.1 must keep targetSdk 35 for normal builds and isolate API 33 compatibility to targetSdk 31")
if 'id("org.jetbrains.kotlin.plugin.compose")' not in GRADLE or "compose = true" not in GRADLE:
    raise SystemExit("Compose compiler plugin/build feature configuration is missing")
if 'lintConfig = rootProject.file("lint.xml")' not in GRADLE:
    raise SystemExit("Gradle must load the root lint.xml configuration")
property_escape = LINT_CONFIG.find("issue[@id='PropertyEscape']")
if property_escape is None:
    raise SystemExit("PropertyEscape must remain configured in lint.xml")
ignored_paths = [node.attrib.get("path") for node in property_escape.findall("ignore")]
if ignored_paths != ["local.properties"]:
    raise SystemExit("Only the machine-local root local.properties may be excluded from PropertyEscape")
if "enableKotlin = true" not in GRADLE or 'kotlin.directories.add("kotlin")' not in GRADLE:
    raise SystemExit("AGP built-in Kotlin source set must include the isolated app/kotlin directory")
if 'java.directories.add("java")' not in GRADLE:
    raise SystemExit("Java render-core source directory must remain unchanged")

for old in ("MainActivity", "VideoActivity", "DemoActivity"):
    old_app = APP / f"java/dev/lsiwo/motionfg/{old}.java"
    legacy = ROOT / f"legacy/java/dev/lsiwo/motionfg/{old}.java"
    if old_app.exists() or not legacy.is_file():
        raise SystemExit(f"Legacy parity source migration is inconsistent for {old}")

build_sh = (ROOT / "build.sh").read_text(encoding="utf-8")
build_ps1 = (ROOT / "tools/build_legacy.ps1").read_text(encoding="utf-8")
if "find app/java legacy/java" not in build_sh:
    raise SystemExit("Legacy bash build must compile shared Java core and retained legacy Activities")
if "Join-Path $ProjectRoot 'legacy/java'" not in build_ps1:
    raise SystemExit("Legacy Windows build must compile retained Java Activities")

for activity_name in ("MainActivity", "VideoActivity", "DemoActivity"):
    activities = [node for node in MANIFEST.iter("activity") if node.attrib.get("{http://schemas.android.com/apk/res/android}name") == f".{activity_name}"]
    if len(activities) != 1:
        raise SystemExit(f"Manifest activity declaration missing or duplicated: {activity_name}")
    if "screenOrientation" in activities[0].attrib or "configChanges" in activities[0].attrib:
        raise SystemExit(f"{activity_name} must let Android/Compose handle configuration recreation")

if not (APP / "java/dev/lsiwo/motionfg/Ui.java").is_file() or not (APP / "java/dev/lsiwo/motionfg/MotionOverlay.java").is_file():
    raise SystemExit("Legacy Views UI helpers and the WindowManager overlay must remain available")

print("Compose migration source guard passed: 3 Compose Activities, SAF/ViewModel retention, SurfaceView handoff, Java renderer/overlay and legacy parity path.")
