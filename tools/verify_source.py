#!/usr/bin/env python3
"""Fast structural checks for a Motion FG source checkout (no Android SDK required)."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
errors = []


def fail(message):
    errors.append(message)


def parse(path):
    try:
        return ET.parse(path).getroot()
    except (ET.ParseError, OSError) as exc:
        fail(f"Invalid XML {path.relative_to(ROOT)}: {exc}")
        return None

manifest = parse(APP / "AndroidManifest.xml")
strings_en = parse(APP / "res/values/strings.xml")
strings_ru = parse(APP / "res/values-ru/strings.xml")
base_values = parse(APP / "res/values/values.xml")
app_name = base_values.find("string[@name='app_name']") if base_values is not None else None
if app_name is None or app_name.attrib.get("translatable") != "false":
    fail("The product name app_name must be marked non-translatable in base resources")
for xml_file in (APP / "res").rglob("*.xml"):
    if xml_file in (APP / "AndroidManifest.xml", APP / "res/values/strings.xml", APP / "res/values-ru/strings.xml"):
        continue
    parse(xml_file)

# AGP owns application ID, version and SDK metadata after M1. Keep this
# structural guard aligned with the Gradle DSL rather than the source manifest.
gradle_app = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
verify_script = (ROOT / "verify.sh").read_bytes()
windows_verify_script = (ROOT / "tools/verify.ps1").read_bytes()
context_loss_test_name = b"EngineGpuContextLossSourceSmokeTest.py"
if context_loss_test_name not in verify_script:
    fail("Linux verification suite does not register the EGL context-loss regression test")
if context_loss_test_name not in windows_verify_script:
    fail("Windows verification suite does not register the EGL context-loss regression test")
if b"\r\n" in verify_script:
    fail("verify.sh must use LF line endings so Linux Bash can run the source test suite")

if manifest is not None:
    if "package" in manifest.attrib:
        fail("The source manifest must not declare package; Gradle namespace owns it")
    if manifest.find("uses-sdk") is not None:
        fail("The source manifest must not declare SDK levels; Gradle owns them")
    semver_identifier = r"(?:0|[1-9][0-9]*|[0-9A-Za-z-]*[A-Za-z-][0-9A-Za-z-]*)"
    semver_version = (
        r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)"
        + r"(?:-" + semver_identifier + r"(?:\." + semver_identifier + r")*)?"
    )
    version_name = re.search(r'\bversionName\s*=\s*"(' + semver_version + r')"', gradle_app)
    version_code = re.search(r"\bversionCode\s*=\s*([1-9][0-9]*)\b", gradle_app)
    if version_name is None:
        fail("Gradle versionName must be SemVer X.Y.Z with an optional prerelease identifier")
    if version_code is None:
        fail("Gradle versionCode must be a positive integer")
    if not re.search(r"\bminSdk\s*=\s*34\b", gradle_app):
        fail("Motion FG 1.4.0 must require Android 14 (API 34) or newer")

string_names = []
for root in (strings_en, strings_ru):
    if root is None:
        string_names.append(set())
    else:
        string_names.append({node.attrib.get("name") for node in root.findall("string")})
if string_names[0] != string_names[1]:
    fail("English and Russian string resources have different key sets")

java_test_sources = [path for path in (APP / "java").rglob("*.java")
                     if "tests" in path.relative_to(APP / "java").parts]
if java_test_sources:
    fail("Java smoke tests must live under /tests, not the production app/java source set: "
         + ", ".join(path.relative_to(ROOT).as_posix() for path in java_test_sources))

java_sources = list((APP / "java").rglob("*.java"))
kotlin_sources = list((APP / "kotlin").rglob("*.kt"))
used_strings = set()
for path in java_sources + kotlin_sources:
    content = path.read_text(encoding="utf-8")
    used_strings.update(re.findall(r"(?<!android\.)R\.string\.([A-Za-z0-9_]+)", content))
missing = sorted(used_strings - string_names[0])
if missing:
    fail("Missing string resources: " + ", ".join(missing))

shader_dir = APP / "assets/shaders"
shader_files = {p.name for p in shader_dir.glob("*.frag")}
for path in java_sources:
    content = path.read_text(encoding="utf-8")
    for shader in re.findall(r'program\("([^"/]+\.frag)"\)', content):
        if shader not in shader_files:
            fail(f"Missing shader {shader}, referenced by {path.relative_to(ROOT)}")

for path in shader_dir.glob("*.frag"):
    src = path.read_text(encoding="utf-8")
    if not src.startswith("#version 300 es"):
        fail(f"Runtime shader must remain on the GLES 3.0 baseline: {path.name}")
retired_scaler_assets = (
    "fsr_easu.frag", "fsr_easu_gather.frag", "fsr_rcas.frag", "triangle_310.vert",
    "gsr2_convert.frag", "gsr2_triangle.vert", "gsr2_upscale.frag",
)
for name in retired_scaler_assets:
    if (shader_dir / name).exists():
        fail(f"Retired spatial-upscaler asset must not be shipped: {name}")

# API-level regressions found in earlier beta builds: keep new API calls isolated.
activity = (APP / "kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
glvideo = (APP / "java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
engine = (APP / "java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
reliability_shader = (APP / "assets/shaders/reliability.frag").read_text(encoding="utf-8")
demo = (APP / "kotlin/dev/lsiwo/motionfg/DemoActivity.kt").read_text(encoding="utf-8")
colors = (APP / "java/dev/lsiwo/motionfg/ColorSignal.java").read_text(encoding="utf-8")
if "Build.VERSION.SDK_INT >= 33 ? Api33.getDataSpace(stream) : 0" not in glvideo:
    fail("SurfaceTexture.getDataSpace() is not guarded for API 30-32")
if "Build.VERSION.SDK_INT >= 31" not in engine or "window.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);" not in engine:
    fail("Surface.setFrameRate() does not have an API-30 fallback")
if "Build.VERSION.SDK_INT >= 33 ? Api33.capture(space) : SRGB" not in colors:
    fail("DataSpace API 33 parsing is not guarded for API 30-32")
if "if (capabilities == null) return false;" not in colors:
    fail("HDR display capability lookup is missing its null guard")

# Android 14+ is the supported baseline and uses the system chooser.
# API 37 can additionally restrict its public source filter to an app window.
capture_scope = (APP / "java/dev/lsiwo/motionfg/CaptureScope.java").read_text(encoding="utf-8")
if "Build.VERSION.SDK_INT >= 37 -> Api37.createCaptureIntent(manager)" not in activity \
        or "Build.VERSION.SDK_INT >= 34 -> Api34.createCaptureIntent(manager)" not in activity \
        or "else -> manager.createScreenCaptureIntent()" not in activity:
    fail("Capture intents must be isolated by API level")
if "createConfigForUserChoice()" not in activity:
    fail("API 34+ must use Android's source chooser")
if "PROJECTION_SOURCE_DISPLAY, false" not in activity \
        or "setSourceEnabled(appSource, true)" not in activity:
    fail("API 37 must prevent full-display self-capture and enable app-window projection")
if "if (sdkInt < 34) return FULL_DISPLAY;" not in capture_scope \
        or "return USER_CHOICE;" not in capture_scope:
    fail("CaptureScope must use user-choice capture on every supported Android 14+ release")
capture_overlay = (APP / "java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
capture_exclusion = (APP / "java/dev/lsiwo/motionfg/CaptureSurfaceExclusion.java").read_text(encoding="utf-8")
if "flags |= WindowManager.LayoutParams.FLAG_SECURE" in capture_overlay or 'screenLayout = layout(-1, -1, false, "Motion FG presentation")' not in capture_overlay:
    fail("Motion FG presentation overlay must remain non-secure for system capture")
if "surface.setSecure(false);" not in capture_overlay or "surface.setSecure(true);" in capture_overlay:
    fail("The presentation SurfaceView must remain non-secure")
if ".setParent(parent)" not in capture_exclusion or "new Surface(child)" not in capture_exclusion \
        or "setSkipScreenshot.invoke(transaction, child, true)" not in capture_exclusion \
        or "transaction.apply()" not in capture_exclusion:
    fail("Presentation output must use the app-owned child SurfaceControl excluded from screen mirroring")
if "transaction.setBufferSize(currentControl, width, height)" not in capture_exclusion \
        or 'invoke(currentSurface, "setBuffersGeometry"' in capture_exclusion:
    fail("Presentation output resize must use the public SurfaceControl buffer-size API")
if "CaptureSurfaceExclusion.create(surface," not in capture_overlay \
        or "outputSurface = excludedOutput == null ? null : excludedOutput.surface();" not in capture_overlay \
        or "outputReady && captureSafe" not in capture_overlay:
    fail("EGL output must use the excluded child surface and stay collapsed if exclusion fails")
if "clearTransparentHost(holder.getSurface())" not in capture_overlay \
        or "render.setOutput(holder.getSurface()" in capture_overlay:
    fail("SurfaceView parent must stay transparent and must not receive EGL output")
ui_rates = (APP / "java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
if not re.search(r"OUTPUT_RATES\s*=\s*\{\s*15\s*,", ui_rates):
    fail("The live UI target-FPS presets must expose the 15 FPS floor")
website_js = (ROOT / "website/assets/site.js").read_text(encoding="utf-8")
website_html = (ROOT / "website/index.html").read_text(encoding="utf-8")
if "Android 14+" not in website_js or "Android 14+" not in website_html:
    fail("Public website must advertise Android 14+ as the minimum supported runtime")
if "Android 13" in website_js or "Android 13" in website_html:
    fail("Public website must not advertise unsupported Android 13 behavior")
if "60–240 FPS" in website_js or "60–240 FPS" in website_html:
    fail("Public website target range must include the 15 FPS adaptive floor")
readme_ru = (ROOT / "README.ru.md").read_text(encoding="utf-8")
if "Android 14 (API 34)" not in readme_ru:
    fail("Russian README must document Android 14/API 34 as the minimum supported version")
build_script = (ROOT / "build.sh").read_text(encoding="utf-8")
legacy_windows_build = (ROOT / "tools/build_legacy.ps1").read_text(encoding="utf-8")
if "--min-sdk-version 34" not in build_script or "--min-api 34" not in build_script:
    fail("Legacy Linux build must package API 34 as the minimum SDK")
if "'--min-sdk-version', '34'" not in legacy_windows_build or "'--min-api', '34'" not in legacy_windows_build:
    fail("Legacy Windows build must package API 34 as the minimum SDK")

if 'version_code=$(sed -nE' not in build_script or '--version-code "$version_code" --version-name "$version_name"' not in build_script:
    fail("Legacy Linux build must derive versionCode/versionName from app/build.gradle.kts")
if "$VersionCodeMatch = [regex]::Match" not in legacy_windows_build or "'--version-code', $VersionCode, '--version-name', $VersionName," not in legacy_windows_build:
    fail("Legacy Windows build must derive versionCode/versionName from app/build.gradle.kts")


settings = (APP / "java/dev/lsiwo/motionfg/RenderSettings.java").read_text(encoding="utf-8")
ui = (APP / "java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
compose_ui = (APP / "kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8")
if "MAX_CANVAS = 16384" not in settings or ".take(5)" not in compose_ui:
    fail("Expanded custom canvas range is not wired through settings and Compose input UI")
if "static final int MIN_FPS = 15;" not in (APP / "java/dev/lsiwo/motionfg/AdaptiveBudgetPolicy.java").read_text(encoding="utf-8"):
    fail("Adaptive generation must accept a 15 FPS minimum target")
if "AdaptiveBudgetPolicy.MIN_FPS" not in (APP / "java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8"):
    fail("FramePacer must use the shared adaptive minimum instead of a hard-coded FPS floor")
if "static final int[] OUTPUT_RATES = { 15," not in ui:
    fail("The 15 FPS adaptive target must be selectable in the UI")
if "90 || fps == 120" not in settings or '"90 FPS", "120 FPS"' not in ui:
    fail("High-refresh capture presets are not present")
overlay = (APP / "java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
if re.search(r"(?m)^\s*static\s+MotionOverlay\s+active\s*;", overlay):
    fail("AccessibilityService must not be retained by a static strong reference")
if "WeakReference<MotionOverlay> active" not in overlay or "static MotionOverlay getActive()" not in overlay:
    fail("AccessibilityService lookup must use the weak-reference accessor")
if "private boolean clearActiveReference()" not in overlay or "hide();\n        if (wasActive) stopService" not in overlay:
    fail("AccessibilityService disconnect must clear its weak reference and detach windows idempotently")
for java_file in java_sources:
    if "MotionOverlay.active" in java_file.read_text(encoding="utf-8"):
        fail(f"Strong static AccessibilityService access remains in {java_file.relative_to(ROOT)}")
if '"60", "90", "120"' not in overlay:
    fail("Quick settings do not expose the 90/120 FPS capture presets")
if "new FrameLayout.LayoutParams(1, 1" not in overlay:
    fail("The output surface must start small so it can initialize without covering the game")
if "int dimension = outputReady && captureSafe" not in overlay or "surface.setVisibility(View.VISIBLE);" not in overlay or "surfaceParams.width = dimension;" not in overlay or "surface.setAlpha(show ? 1f : 0f);" not in overlay:
    fail("The presentation host must stay attached, remain EGL-sized across system UI transitions, and hide output through alpha")
if "windows.addView(screen, screenLayout);" not in capture_overlay \
        or 'meterLayout = layout(-2, -2, true, "Motion FG FPS counter");' not in capture_overlay \
        or "windows.addView(meter, meterLayout);" not in capture_overlay:
    fail("The presentation host and draggable FPS counter must use separate touchable/pass-through windows")
if "engine.setSuspended(comparing);" not in capture_overlay \
        or "boolean show = !comparing && !systemUiVisible;" not in capture_overlay \
        or "main.postDelayed(inspectWindows, 80L);" in capture_overlay \
        or "main.postDelayed(inspectSystemUi, 90L);" not in capture_overlay \
        or "private boolean hasBlockingSystemUiWindow()" not in capture_overlay \
        or "item.isActive()" in capture_overlay or "item.isFocused()" in capture_overlay \
        or "bubble.setVisibility(shadeOpening || systemUiVisible ? View.GONE : View.VISIBLE);" not in capture_overlay:
    fail("Transient System UI must be debounced, ignore persistent focused bars, and yield only generated output")
service = (APP / "java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
if "COUNTER_CHANGED.equals(request.getAction())" not in service:
    fail("Live FPS-counter changes are not routed to the capture service")
if "setCounterEnabled(enabled)" not in service:
    fail("Live FPS-counter changes are not applied to the overlay")
if "setAction(CaptureService.COUNTER_CHANGED)" not in activity:
    fail("The main-menu FPS-counter switch does not update the active capture service")
if "outputFrames += completedRenders;" not in engine or "takeCompletedRenderFrames()" not in engine:
    fail("Output FPS must count GPU-completed frames, including staged generation")
if "GL_WAIT_FAILED" not in glvideo or "glFinish();" not in glvideo or "pollCompletedRenderFrames()" not in glvideo:
    fail("GPU fence failures must have a safe completion fallback and completion polling")
if "gpu.egl.swapInterval(vsyncEnabled ? 1 : 0)" not in engine:
    fail("The renderer does not request the configured EGL swap interval")
if "AdaptiveBudgetPolicy.activeTargetFps(targetFps, currentDisplayRefreshFps(), capacity)" not in engine:
    fail("Adaptive scheduler cadence is not bounded by the active display mode")
if "AdaptiveBudgetPolicy.hintFps(targetFps, capacity)" not in engine:
    fail("Surface frame-rate hints must still request a supported higher display mode")
if "if (refreshChanged && adaptive) pacer.setAdaptive(true, effectiveTargetFps())" not in engine:
    fail("Adaptive scheduler is not re-anchored after a dynamic display-mode change")
if "SETTINGS_CHANGED.equals(request.getAction())" not in service:
    fail("Main activity changes are not routed to an active capture service")
if "changed.canvasWidth != settings.canvasWidth" not in service or "quality_resolution_changes_apply_next_session" not in service:
    fail("Custom capture-canvas reallocation is not deferred during an active capture session")
if "void setProcessingMode(int nextQuality, CaptureProfile nextProfile)" not in glvideo or "gpu.setProcessingMode(motionQuality, profile)" not in engine:
    fail("Native/Performance mode changes are not applied live without replacing the capture stream")
if "outputSourceOnly" not in glvideo or "sourceOnlyFallback" not in engine:
    fail("GPU interpolation failure does not fall back to safe source-frame output")
if "outputInternal(prior, slot, phase" not in glvideo or "Frame reconstruction GPU pass failed" not in glvideo:
    fail("GPU output pass does not report GL errors to the safe fallback path")
pacer = (APP / "java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
if "gpu.output(previous, current, phase, outputWidth, outputHeight, staged, false," not in engine \
        or "long deadlineNs = renderStartedNs + frameBudgetNs;" not in engine \
        or "deadlineNs, maxSourceAgeNs);" not in engine \
        or "lowLatency = settings.lowLatency" not in engine \
        or "fresher source supersedes forecasts" not in pacer:
    fail("Low-latency mode must reschedule toward fresher source frames without shader extrapolation")
if "smoothstep(0.024, 0.125, error)" not in reliability_shader:
    fail("Forward/backward validation is not using the conservative anti-ghost threshold")
if "This setting could not be applied" not in (APP / "res/values/strings.xml").read_text(encoding="utf-8"):
    fail("UI setting failures are not reported without crashing the interface")
if "engine?.setDemoOutputMode(enabled, state.targetFps)" not in demo or "engine?.setDemoOutputMode(state.adaptive, value)" not in demo:
    fail("Adaptive FPS controls are not connected to the test scene engine")
if "listener.rates(0, 0);" not in engine:
    fail("The FPS meter does not clear stale rates when input stops or the stream restarts")
app_locale = (APP / "java/dev/lsiwo/motionfg/AppLocale.java").read_text(encoding="utf-8")
localized_sources = {
    "MainActivity.kt": APP / "kotlin/dev/lsiwo/motionfg/MainActivity.kt",
    "VideoActivity.kt": APP / "kotlin/dev/lsiwo/motionfg/VideoActivity.kt",
    "DemoActivity.kt": APP / "kotlin/dev/lsiwo/motionfg/DemoActivity.kt",
    "CaptureService.java": APP / "java/dev/lsiwo/motionfg/CaptureService.java",
}
for activity_name, source_path in localized_sources.items():
    source = source_path.read_text(encoding="utf-8")
    if "AppLocale.wrap(" not in source:
        fail(f"Localized configuration context missing in {activity_name}")
if "Configuration.setLocale" not in app_locale and "configuration.setLocale(locale)" not in app_locale:
    fail("Legacy Android app locale fallback is missing")

compose_main = (APP / "kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
compose_video = (APP / "kotlin/dev/lsiwo/motionfg/VideoActivity.kt").read_text(encoding="utf-8")
if "ComponentActivity" not in compose_main or "setContent" not in compose_main:
    fail("Main Compose Activity is missing its lifecycle/content integration")
if "AndroidViewModel" not in compose_video or "ViewModelProvider(this)" not in compose_video or 'CreateDocument("video/mp4")' not in compose_video:
    fail("Video Compose screen must preserve export state and SAF document creation")
if "AndroidView(" not in compose_ui or "SurfaceView" not in compose_ui or "engine?.close()" not in demo:
    fail("Demo Compose screen must host the existing SurfaceView renderer and close its engine")
for activity_path in (APP / "java/dev/lsiwo/motionfg/MainActivity.java", APP / "java/dev/lsiwo/motionfg/VideoActivity.java", APP / "java/dev/lsiwo/motionfg/DemoActivity.java"):
    if activity_path.exists():
        fail(f"Old Java screen must be moved out of the Gradle app source root: {activity_path.relative_to(ROOT)}")

flow_shader = (APP / "assets/shaders/flow.frag").read_text(encoding="utf-8")
reliability_shader = (APP / "assets/shaders/reliability.frag").read_text(encoding="utf-8")
if "float structureWeight;" not in flow_shader or "structureWeight = 0.72;" not in flow_shader or "structureWeight = 0.72 * smoothstep" not in flow_shader or "return mix(raw, structural, structureWeight);" not in flow_shader or "float errorAtBounded(" not in flow_shader:
    fail("Optical-flow matching is missing adaptive comparison or conservative candidate pruning")
if "float structureWeight = 0.62 * smoothstep" not in reliability_shader or "float error = mix(raw, structural, structureWeight)" not in reliability_shader:
    fail("Forward/backward motion validation is missing exposure-robust patch comparison")
generation_mode_policy = (APP / "java/dev/lsiwo/motionfg/GenerationModePolicy.java").read_text(encoding="utf-8")
if ("boolean performance = profile == CaptureProfile.PERFORMANCE || motionQuality == MOTION_FAST" not in generation_mode_policy
        or "case 0: return 6" not in generation_mode_policy
        or "case 0: return 32" not in generation_mode_policy
        or "case 0: return 16" not in generation_mode_policy
        or "case 0: return 44" not in generation_mode_policy):
    fail("Native/Performance optical-flow sampling grids are missing or not mode-specific")
if "CaptureProfile.values().length == 2" not in (ROOT / "tests/GenerationModePolicySmokeTest.java").read_text(encoding="utf-8"):
    fail("The generation policy must expose only Native and Performance")
motion_rebuild = glvideo.split("private void rebuildMotionAnalysis()", 1)[1].split("private void configureMotionGrid()", 1)[0]
if "deleteTextures(fineLuma)" in motion_rebuild or "deleteTextures(coarseLuma)" in motion_rebuild:
    fail("Live mode changes should retain source luminance textures when their dimensions are unchanged")
if ("float ringThreshold = quality == 0 ? 5.5 : 7.5;" not in flow_shader
        or "float coarseDisplacement = max(abs(best.x / px.x), abs(best.y / px.y));" not in flow_shader
        or "refine == 0 && coarseDisplacement >= ringThreshold" not in flow_shader
        or "edgeBase + vec2(x, y) * px * 8.0" not in flow_shader
        or "coarseDisplacement = max(abs(best.x / px.x), abs(best.y / px.y));" not in flow_shader
        or "if (quality == 0 && score > 0.018 && coarseDisplacement >= ringThreshold)" not in flow_shader):
    fail("Coarse optical-flow search does not expand adaptively when motion reaches its search border")
if "vec2 edgeBaseGrid = edgeBase / (px * 2.0);" not in flow_shader or "vec2 candidateGrid = edgeBaseGrid + vec2(x, y) * 4.0;" not in flow_shader or "> float(radius) + 0.25" not in flow_shader:
    fail("Expanded coarse-flow ring must skip positions already covered by the regular coarse lattice")
if "bool rememberPriorVector(vec2 candidate, inout vec2 seen[10], inout int count)" not in flow_shader or "seenPrior[0] = vec2(0.0);" not in flow_shader or flow_shader.count("if (rememberPriorVector(priorMotion, seenPrior, seenPriorCount))") != 2:
    fail("Prior-guided flow must skip duplicate decoded vectors while retaining the first occurrence")
prior_refine_start = flow_shader.index("        vec2 base = best;\n        int radius = quality == 0 ? 1 : 2;")
prior_refine_end = flow_shader.index("if (score <= 0.0) return clamp(best / span, -1.0, 1.0);", prior_refine_start)
prior_refine = flow_shader[prior_refine_start:prior_refine_end]
if "if (x != 0 || y != 0)" not in prior_refine or prior_refine.count("consider(") != 1:
    fail("Prior-flow local refinement must skip its already-scored center candidate")
if "inout float bestDataError" not in flow_shader or "bestDataError = dataError;" not in flow_shader or "float center = bestDataError;" not in flow_shader:
    fail("Subpixel refinement must reuse the exact unpenalized score of the winning motion vector")
if "float dataError = errorAtBounded(image, uv + test, dx, dy, original,\n                                     centeredOriginal, meanA, contrastA, score, penalty);" not in flow_shader or "float bestDataError = score;" not in flow_shader:
    fail("Optical-flow winner score cache is not initialized or updated transactionally")
if "Neighborhood centerReferenceAroundMean(Neighborhood original, float meanA)" not in flow_shader or "float errorFromNeighborhoodWithCenteredOriginal(" not in flow_shader or "float errorFromNeighborhoodWithCenteredOriginalAndRaw(" not in flow_shader or "float errorAtWithCenteredOriginal(" not in flow_shader:
    fail("Subpixel refinement is missing the shared centered-reference descriptor path")
match_motion_start = flow_shader.index("vec2 matchMotion(")
match_motion_end = flow_shader.index("\nvoid main()", match_motion_start)
match_motion_source = flow_shader[match_motion_start:match_motion_end]
if match_motion_source.count("patchMean(original)") != 1 or match_motion_source.count("patchContrast(original)") != 1 or match_motion_source.count("centerReferenceAroundMean(original, originalMean)") != 1:
    fail("Each motion match must build the immutable source descriptor exactly once")
bounded_start = flow_shader.index("float errorAtBounded(")
bounded_end = flow_shader.index("void consider(", bounded_start)
bounded_source = flow_shader[bounded_start:bounded_end]
if "errorFromNeighborhoodWithCenteredOriginalAndRaw(" not in bounded_source or "rawPartial) + bounds" not in bounded_source or "patchMean(original)" in bounded_source or "patchContrast(original)" in bounded_source:
    fail("Bounded candidate scoring must consume the cached source descriptor")
consider_start = flow_shader.index("void consider(")
consider_end = flow_shader.index("vec2 decodePrior(", consider_start)
consider_source = flow_shader[consider_start:consider_end]
if "centeredOriginal, meanA, contrastA" not in consider_source:
    fail("Candidate evaluation must receive the immutable source descriptor")
subpixel_start = flow_shader.index("float originalMean = patchMean(original);")
subpixel_end = flow_shader.index("consider(b, best + shift * px * 0.5", subpixel_start)
subpixel_block = flow_shader[subpixel_start:subpixel_end]
if subpixel_block.count("float originalMean = patchMean(original);") != 1 or subpixel_block.count("float originalContrast = patchContrast(original);") != 1 or subpixel_block.count("Neighborhood centeredOriginal = centerReferenceAroundMean(original, originalMean);") != 1 or subpixel_block.count("errorAtWithCenteredOriginal(b, at") != 4:
    fail("Subpixel flanks must reuse one exact centered reference patch, mean and contrast")
centered_error_start = flow_shader.index("float errorFromNeighborhoodWithCenteredOriginalAndRaw(")
centered_error_end = flow_shader.index("float errorFromNeighborhoodWithCenteredOriginal(", centered_error_start)
centered_error = flow_shader[centered_error_start:centered_error_end]
if "centeredOriginal.center - (comparison.center - meanB)" not in centered_error or "centeredOriginal.edges - (comparison.edges - vec4(meanB))" not in centered_error or "centeredOriginal.corners - (comparison.corners - vec4(meanB))" not in centered_error:
    fail("Centered reference operands must retain the original structural-error subtraction order")
# M4.12: avoid comparison contrast once reference contrast has saturated the
# smoothstep upper edge, and avoid mean/structural work when detail leaves its
# weight exactly zero. Keep both gates ahead of comparison mean/structure.
if "float structureWeight;" not in centered_error or "if (contrastA >= 0.075)" not in centered_error or "structureWeight = 0.72;" not in centered_error or "float detail = max(contrastA, patchContrast(comparison));" not in centered_error or "if (detail <= 0.012) return raw;" not in centered_error:
    fail("Adaptive structural-error gates or the exact saturated-weight path are missing")
if not (centered_error.index("if (contrastA >= 0.075)") < centered_error.index("float detail = max(contrastA, patchContrast(comparison));") < centered_error.index("if (detail <= 0.012) return raw;") < centered_error.index("float meanB = patchMean(comparison);") < centered_error.index("float structural =")):
    fail("Structural gates must precede comparison mean and structural-error evaluation")
if centered_error.count("smoothstep(0.012, 0.075, detail)") != 1:
    fail("Saturated reference contrast must bypass smoothstep exactly once")
if "if (contrastA >= 0.075)" not in centered_error or "structureWeight = 0.72;" not in centered_error or "structureWeight = 0.72 * smoothstep(0.012, 0.075, detail);" not in centered_error:
    fail("Saturated reference patches must use the exact constant structure weight")
if centered_error.count("patchContrast(comparison)") != 1 or centered_error.count("patchMean(comparison)") != 1:
    fail("Comparison-side contrast and mean must each be evaluated no more than once")
# M4.13: in FAST refinement all four diagonal samples are explicit zero
# placeholders. Their four mean-centered structural residuals are identical,
# so reduce them through one scalar product while preserving the FULL path.
if "float meanA, float contrastA" not in centered_error or "if (quality == 0 && refine != 0)" not in centered_error:
    fail("FAST five-tap structural corner reuse is not guarded by the exact sampling mode")
if "float repeatedCornerTerm = 0.09 * abs(meanB - meanA);" not in centered_error or "float repeatedCornerPair = repeatedCornerTerm + repeatedCornerTerm;" not in centered_error or "structural += repeatedCornerPair + repeatedCornerPair;" not in centered_error:
    fail("FAST five-tap corner residual must use the scalar repeated-lane reduction")
if "structural += dot(abs(centeredOriginal.corners - (comparison.corners - vec4(meanB)))," not in centered_error:
    fail("FULL-neighborhood corner structural scoring must remain unchanged")
if "centeredOriginal, originalMean, originalContrast" not in subpixel_block:
    fail("Subpixel flank calls must share the exact reference mean for FAST corner reuse")
if "quality == 0 && refine != 0 ? vec4(0.0)" not in flow_shader:
    fail("FAST flow neighborhoods must retain their five-tap zero-corner representation")
# M4.14: FAST zero-corner placeholders make both their raw corner dot and
# centered reference-corner vector dead. Keep the FULL expressions intact.
center_descriptor_start = flow_shader.index("Neighborhood centerReferenceAroundMean(")
center_descriptor_end = flow_shader.index("float errorFromNeighborhoodWithCenteredOriginal(", center_descriptor_start)
center_descriptor = flow_shader[center_descriptor_start:center_descriptor_end]
fast_descriptor_start = center_descriptor.index("if (quality == 0 && refine != 0)")
fast_descriptor_end = center_descriptor.index("    }", fast_descriptor_start)
if "original.edges - vec4(meanA), vec4(0.0)" not in center_descriptor[fast_descriptor_start:fast_descriptor_end] or "original.corners - vec4(meanA)" in center_descriptor[fast_descriptor_start:fast_descriptor_end] or "original.corners - vec4(meanA)" not in center_descriptor[fast_descriptor_end:]:
    fail("FAST centered-reference descriptor must skip unused corners while FULL retains centering")
raw_helper_start = flow_shader.index("float errorFromNeighborhoodWithCenteredOriginal(")
raw_helper_end = flow_shader.index("float errorFromNeighborhood(", raw_helper_start)
raw_helper = flow_shader[raw_helper_start:raw_helper_end]
fast_raw_start = raw_helper.index("if (quality == 0 && refine != 0)", raw_helper.index("float raw;"))
fast_raw_end = raw_helper.index("    } else {", fast_raw_start)
full_raw_start = fast_raw_end
full_raw_end = raw_helper.index("    return errorFromNeighborhoodWithCenteredOriginalAndRaw(", full_raw_start)
if "original.corners" in raw_helper[fast_raw_start:fast_raw_end] or "dot(abs(original.corners - comparison.corners), vec4(0.09))" not in raw_helper[full_raw_start:full_raw_end]:
    fail("FAST raw scoring must omit the zero corner dot while FULL raw scoring remains unchanged")
# M4.17: bounded candidates must reuse their accumulated center/edge raw prefix
# and append the FULL-only corner dot before entering the shared score helper.
if "rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));" not in bounded_source or "comparison, meanA, contrastA, rawPartial) + bounds;" not in bounded_source:
    fail("Bounded candidate scoring must reuse the completed raw prefix")
if not (bounded_source.index("rawPartial += dot(abs(original.edges - comparison.edges), vec4(0.11));") < bounded_source.index("comparison.corners =") < bounded_source.index("rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));") < bounded_source.index("errorFromNeighborhoodWithCenteredOriginalAndRaw(")):
    fail("Bounded raw accumulation must preserve center-edge-corner order")
# M4.18: after FULL corners complete the conservative raw prefix, re-check
# the existing lower bound before comparison-side statistics/structure work.
# Keep this third tier inside the existing FULL-corner branch so FAST incurs
# neither an extra check nor another dynamic branch.
full_corner_block = bounded_source[bounded_source.index("if (!(quality == 0 && refine != 0)) {"):bounded_source.index("    }", bounded_source.index("if (!(quality == 0 && refine != 0)) {"))]
if "rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));" not in full_corner_block or "if (0.27 * rawPartial >= remainingBudget) return bestScore;" not in full_corner_block:
    fail("FULL candidates must re-check the completed raw lower bound before structural scoring")
if full_corner_block.index("rawPartial += dot(") > full_corner_block.index("if (0.27 * rawPartial"):
    fail("Post-corner pruning must use the completed center-edge-corner raw prefix")
if not (bounded_source.index("if (0.27 * rawPartial >= remainingBudget)", bounded_source.index("comparison.corners =")) < bounded_source.index("errorFromNeighborhoodWithCenteredOriginalAndRaw(")):
    fail("Post-corner lower bound must precede comparison structural scoring")
# M4.19: reject a non-convex subpixel flank before computing its curvature.
subpixel_start = flow_shader.index("float subpixelOffset(")
subpixel_end = flow_shader.index("vec2 matchMotion(", subpixel_start)
subpixel_source = flow_shader[subpixel_start:subpixel_end]
if not (subpixel_source.index("if (min(left, right) < center) return 0.0;") < subpixel_source.index("float curvature = left + right - 2.0 * center;") < subpixel_source.index("if (curvature < 0.002) return 0.0;")):
    fail("Subpixel curvature must be evaluated only after the flank-minimum gate")
if "return clamp(0.5 * (left - right) / curvature, -0.5, 0.5);" not in subpixel_source:
    fail("Subpixel offset parabola arithmetic must remain unchanged")

interpolation_shader = (APP / "assets/shaders/interpolate.frag").read_text(encoding="utf-8")
if "fromLinearSrgb(mix(toLinearSrgb(a), toLinearSrgb(b), t))" not in interpolation_shader:
    fail("SDR frame interpolation must blend in linear-light rather than gamma-encoded sRGB")

# RC9 edge-aware motion upsampling and occlusion rejection.
if "vec4 decodeFlow(vec4 encoded)" not in interpolation_shader or "vec4 flowAt(vec2 at, bool edgeAware)" not in interpolation_shader:
    fail("Interpolation is missing edge-aware motion-field reconstruction")
if "texelFetch(motion, cell, 0)" not in interpolation_shader or "spread > 1.75 ? bestFlow : filtered" not in interpolation_shader:
    fail("Motion boundaries may still blend incompatible foreground/background vectors")
if "float mismatchLimit = mix(0.22, 0.13, edgeRisk)" not in interpolation_shader:
    fail("High-contrast occlusion boundaries are not using stricter mismatch rejection")

# Keep the independently implemented six-frame generation ceiling, but do not
# redistribute proprietary desktop DLSSG binaries or opaque NRX runtime payloads.
settings = (APP / "java/dev/lsiwo/motionfg/RenderSettings.java").read_text(encoding="utf-8")
limits = (APP / "java/dev/lsiwo/motionfg/GenerationLimits.java").read_text(encoding="utf-8")
pacer = (APP / "java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
ui = (APP / "java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
if "MAX_GENERATED_FRAMES = 5" not in limits or "MAX_FACTOR = MAX_GENERATED_FRAMES + 1" not in limits or "MAX_FACTOR = GenerationLimits.MAX_FACTOR" not in settings:
    fail("The five-generated-frame limit is not mapped to a six-frame total factor")
if "MAX_ADAPTIVE_PHASES = GenerationLimits.MAX_FACTOR" not in pacer:
    fail("Adaptive generation does not observe the six-frame ceiling")
if '"×5", "×6"' not in ui or "high_multiplier_load_warning" not in (APP / "res/values/strings.xml").read_text(encoding="utf-8"):
    fail("The ×5/×6 controls or the mobile-GPU warning are missing")
if (ROOT / "third_party/apex_neural_rendering_fg").exists():
    fail("Proprietary Apex DLSSG reference payload must be absent from the redistributable source tree")
for path in ROOT.rglob("*"):
    if path.is_file() and path.suffix.lower() in {".dll", ".nrx"}:
        if any(part in {".git", ".gradle", "build", "out", "__pycache__"} for part in path.parts):
            continue
        fail(f"Proprietary binary payload is not allowed in the source tree: {path.relative_to(ROOT)}")

# CaptureService state-machine and teardown ordering regression guards.
service = (APP / "java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
session_state_path = APP / "java/dev/lsiwo/motionfg/CaptureSessionState.java"
if not session_state_path.is_file():
    fail("Missing M2.4 dependency app/java/dev/lsiwo/motionfg/CaptureSessionState.java; restore it from the M2.5.1 fix archive or re-extract the full M2.5.1 project")
    session_state = ""
else:
    session_state = session_state_path.read_text(encoding="utf-8")
if "private final CaptureSessionState session = new CaptureSessionState()" not in service:
    fail("CaptureService does not own an explicit per-session state machine")
state_machine_source = session_state_path.read_text(encoding="utf-8") if session_state_path.is_file() else ""
if re.search(r"\bswitch\s*\(\s*current\s*\)", state_machine_source):
    fail("CaptureSessionState must not use an enum switch: javac may emit a compiler-specific synthetic $1 class and break strict build parity")
if "current == State.IDLE" not in state_machine_source or "current == State.SUSPENDED" not in state_machine_source:
    fail("CaptureSessionState must use explicit enum identity branches for compiler-stable class output")
for state_name in ("IDLE", "CONSENT", "CAPTURING", "RESIZING", "SUSPENDED", "STOPPING"):
    if f"{state_name}," not in session_state and f"{state_name};" not in session_state:
        fail(f"CaptureSessionState is missing {state_name}")
if "projection.registerCallback(projectionEvents, main)" not in service:
    fail("MediaProjection callbacks must be serialized on the main service handler")
if "requestStop(null)" not in service.split("@Override public void onStop()", 1)[1].split("@Override public void onCapturedContentResize", 1)[0]:
    fail("MediaProjection onStop must enter the idempotent STOPPING path")
if "isSelectedAppStillForeground(capturedAppPackage, foregroundPackage)" not in service or "topApplicationPackage()" not in service:
    fail("App-window visibility must distinguish overlay occlusion from navigation away")
if "engine.setSuspended(true)" not in service or "engine.setSuspended(false)" not in service:
    fail("Captured-content visibility policy must suspend/resume MotionEngine explicitly")
if "capture != null && session.current() != CaptureSessionState.State.RESIZING" not in service:
    fail("Visibility changes must not hide an in-flight capture resize state")
if "request != sizeRequest" not in service or "++sizeRequest; // invalidate every outstanding InputReady callback" not in service:
    fail("Resize callbacks are not invalidated when a newer resize or stop supersedes them")
if "transitionTo(CaptureSessionState.State.RESIZING" not in service or "CaptureSessionState.State.CAPTURING" not in service or "CaptureSessionState.State.SUSPENDED" not in service:
    fail("CaptureService does not enter resizing, capturing and suspended states")
if "private void beginStopping(String reason)" not in service or "private void requestStop(String message)" not in service:
    fail("CaptureService has no single idempotent stop entry point")
destroy = service.split("public void onDestroy()", 1)[1]
release_order = [destroy.find("oldCapture.release()"), destroy.find("oldProjection.stop()"), destroy.find("oldEngine.close()")]
if any(position < 0 for position in release_order) or release_order != sorted(release_order):
    fail("Capture teardown must release VirtualDisplay, stop MediaProjection, then close MotionEngine")
if "oldCapture.release();" not in destroy or "oldProjection.unregisterCallback(projectionEvents);" not in destroy:
    fail("Capture teardown does not release the display and unregister the projection callback")

# Windows-native build scripts and Android SAF persistable grant regression guards.
video_activity = (APP / "kotlin/dev/lsiwo/motionfg/VideoActivity.kt").read_text(encoding="utf-8")
if "ActivityResultContracts.OpenDocument()" not in video_activity:
    fail("Video picker must use the OpenDocument contract for persistable SAF grants")
if "takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)" not in video_activity:
    fail("Video picker must persist only the explicit READ permission")
if "releasePersistableUriPermission(" not in video_activity:
    fail("Replacing the selected video must release the old persisted URI permission")
for script_name in ("tools/verify.ps1", "tools/build_legacy.ps1"):
    script_text = (ROOT / script_name).read_text(encoding="utf-8")
    if re.search(r"\$code:", script_text):
        fail(f"PowerShell variable interpolation before colon is invalid in {script_name}")
gradle_build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
if not re.search(r"(?m)^\s*compileSdk\s*=\s*37\s*$", gradle_build):
    fail("Compose 1.12.1 / Lifecycle 2.11.1 require compileSdk 37")
if not re.search(r"(?m)^\s*targetSdk\s*=\s*35\s*$", gradle_build):
    fail("M2.5.1 must keep targetSdk 35; compileSdk upgrade must not opt into new runtime behavior")
if ".setSrcDirs(" in gradle_build or re.search(r"\.(?:srcDir|srcDirs)\(", gradle_build):
    fail("Android source sets must use the AGP 9.5 directories mutable set API")
if not re.search(r"(?m)^\s*enableKotlin\s*=\s*true\s*$", gradle_build):
    fail("Compose screens require AGP built-in Kotlin to be enabled")
if 'id("org.jetbrains.kotlin.plugin.compose")' not in gradle_build or "compose = true" not in gradle_build:
    fail("Jetpack Compose Compiler plugin or Compose build feature is missing")
if 'kotlin.directories.add("kotlin")' not in gradle_build:
    fail("Kotlin sources must be registered through AndroidSourceSet.kotlin, not Java source dirs")
if not (ROOT / "legacy/java/dev/lsiwo/motionfg/MainActivity.java").is_file():
    fail("Legacy Java screen sources must remain available to the build.sh parity path")
if not (ROOT / "legacy/java/dev/lsiwo/motionfg/VideoActivity.java").is_file() or not (ROOT / "legacy/java/dev/lsiwo/motionfg/DemoActivity.java").is_file():
    fail("All three retained Java screen sources are required by the legacy parity build")
legacy_java = ROOT / "legacy/java/dev/lsiwo/motionfg"
for source in sorted(legacy_java.glob("*.java")):
    text = source.read_text(encoding="utf-8")
    if any(api in text for api in ("RootAccessController", "RootAccessProbe", "R.string.access_mode")):
        fail(f"Legacy Java parity path must not use removed root-access APIs: {source.name}")
parity_script = (ROOT / "tools/compare_build_parity.py").read_text(encoding="utf-8")
if 'class_stem = path.stem' not in parity_script or 'dex_defined_classes' not in parity_script:
    fail("Build parity must identify Java class files correctly and compare application DEX descriptors")
if "common_core_descriptors" not in parity_script or "MotionComposeUiKt" not in parity_script:
    fail("Build parity must compare shared Java core while verifying Kotlin/Compose screen classes")
if "def comparable_permissions(" not in parity_script or "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" not in parity_script:
    fail("Build parity must normalize only AndroidX's exact package-scoped generated receiver permission")
if not (ROOT / "tests/BuildParityPermissionSmokeTest.py").is_file():
    fail("Build parity permission normalization regression test is missing")
if not (ROOT / "tests/AndroidJdkImageSmokeTest.py").is_file():
    fail("Android JDK system image integration regression test is missing")
if not (ROOT / "tools/build_android_jdk_image.py").is_file():
    fail("Android JDK system image builder is missing")
if "def parse_binary_manifest(" not in parity_script or 'archive.read("AndroidManifest.xml")' not in parity_script:
    fail("Build parity must read SDK/package metadata from the APK binary manifest")
if "subprocess.run(" in parity_script or "--aapt2" in parity_script:
    fail("Build parity must not depend on optional aapt2 badging text lines for SDK metadata")
legacy_windows = (ROOT / "tools/build_legacy.ps1").read_text(encoding="utf-8")
legacy_unix = (ROOT / "build.sh").read_text(encoding="utf-8")
parity_unix = (ROOT / "tools/verify_build_parity.sh").read_text(encoding="utf-8")
if "sourceCompatibility = JavaVersion.VERSION_11" not in gradle_build or "targetCompatibility = JavaVersion.VERSION_11" not in gradle_build:
    fail("Gradle Java source and bytecode targets must remain aligned to JVM 11")
if "'-source', '11', '-target', '11'" not in legacy_windows:
    fail("Windows legacy parity compiler must target JVM 11 like the Gradle Java compiler")
if "'--system', (Get-ProjectRelativePath $AndroidJdkImage)" not in legacy_windows or "'-classpath', $AndroidJar" not in legacy_windows:
    fail("Windows legacy parity compiler must use the Android JDK system image and android.jar classpath")
if "javac -source 11 -target 11 --system" not in legacy_unix or '"$ECJ_JAR" -11 ' not in legacy_unix:
    fail("Unix/ECJ legacy parity compiler must target JVM 11 and use the Android JDK system image")
if '--system "$jdk_image" -classpath "$android_jar"' not in legacy_unix:
    fail("Unix/ECJ legacy parity compiler must use Android system modules plus android.jar")
if "build_android_jdk_image.py" not in legacy_windows or "build_android_jdk_image.py" not in legacy_unix:
    fail("Legacy parity builds must create the Android JDK system image from core-for-system-modules.jar")
if "-bootclasspath" in legacy_windows or "-bootclasspath" in legacy_unix:
    fail("JDK 9+ legacy parity compiler must not use the incompatible -bootclasspath option")
if "ANDROID_API_LEVEL:-37" not in legacy_unix or "$ApiLevel = if ($env:ANDROID_API_LEVEL) { $env:ANDROID_API_LEVEL } else { '37' }" not in legacy_windows or "ANDROID_API_LEVEL=37" not in parity_unix:
    fail("Legacy parity compiler must use the same Android API 37 platform as compileSdk")
if "resolve_android_platform.py" not in legacy_windows or "resolve_android_platform.py" not in legacy_unix:
    fail("Legacy parity scripts must resolve android.jar from installed SDK API metadata, not a hardcoded folder name")
resolver = ROOT / "tools/resolve_android_platform.py"
if not resolver.is_file():
    fail("SDK platform resolver is missing")
else:
    resolver_source = resolver.read_text(encoding="utf-8")
    if "AndroidVersion.ApiLevel" not in resolver_source or "android.jar" not in resolver_source or "source.properties" not in resolver_source:
        fail("SDK platform resolver must select android.jar using source.properties API metadata")
if not (ROOT / "tests/AndroidPlatformResolutionSmokeTest.py").is_file():
    fail("SDK platform folder-name resolution regression test is missing")
if "'-source', '8'" in legacy_windows or "'-target', '8'" in legacy_windows or "javac -source 8 -target 8" in legacy_unix or '"$ECJ_JAR" -8 ' in legacy_unix:
    fail("Legacy parity build still emits JVM 8 class files, unlike the Gradle JVM 11 target")
normalizer_fragments = (
    "ZipArchiveMode]::Update",
    "StartsWith('assets/'",
    "StartsWith('assets\\'",
    "$_.FullName.Contains('\\')",
    ".FullName.Replace('\\', '/')",
    "CreateEntry($NormalizedName",
    "$InputStream.CopyTo($OutputStream)",
    "$AssetEntry.Delete()",
    "Asset path normalization would create a duplicate ZIP entry",
)
for fragment in normalizer_fragments:
    if fragment not in legacy_windows:
        fail(f"Windows legacy APK asset normalizer is missing required operation: {fragment}")
if legacy_windows.find("$AssetEntries = @(") > legacy_windows.find("Invoke-Checked -FilePath $Zipalign"):
    fail("Windows asset ZIP names must be normalized before zipalign and signing")

# Frame generation is the only image-reconstruction algorithm. Keep the final
# presentation pass to a single regular GL_LINEAR sample; no vendor scaler,
# temporal upscale history, or sharpening stage is shipped.
presentation = (shader_dir / "present.frag").read_text(encoding="utf-8")
if "texture(image, uv).rgb" not in presentation:
    fail("Source-frame presentation must sample the captured/interpolated image directly")
for forbidden in ("FSR", "GSR2", "SGSR", "RCAS", "EASU"):
    if forbidden.lower() in presentation.lower() or forbidden.lower() in glvideo.lower():
        fail(f"Spatial upscaler implementation remains active in renderer: {forbidden}")
if "EGL_CONTEXT_CLIENT_VERSION, 3" not in (APP / "java/dev/lsiwo/motionfg/GlContext.java").read_text(encoding="utf-8"):
    fail("Renderer must request the GLES 3.0 baseline only")
if "SCALE" in settings or "upscale" in settings or "FSR" in settings or "GSR2" in settings:
    fail("RenderSettings must not expose an upscaler preference or selector")
for retired_path in (
        APP / "java/dev/lsiwo/motionfg/Gsr2Temporal.java",
        ROOT / "third_party/snapdragon_gsr",
        ROOT / "third_party/snapdragon_gsr/LICENSE"):
    if retired_path.exists():
        fail(f"Retired scaler/vendor source remains in tree: {retired_path.relative_to(ROOT)}")

# Offline render-profile analysis, ADB capture and matched-set evidence gates.
profile_analyzer = ROOT / "tools/analyze_render_profile.py"
profile_capture = ROOT / "tools/Capture-MotionFGProfile.ps1"
profile_set_validator = ROOT / "tools/validate_render_profile_set.py"
runtime_freeze = ROOT / "tools/verify_m4_runtime_freeze.py"
runtime_freeze_manifest = ROOT / "M4.28-RUNTIME-SHA256.txt"
runtime_patch_manifest = ROOT / "POST-M4.28-RUNTIME-SHA256.txt"
runtime_freeze_test = ROOT / "tests/M4_28RuntimeFreezeSmokeTest.py"
for tool in (profile_analyzer, profile_capture, profile_set_validator, runtime_freeze,
             runtime_freeze_manifest, runtime_patch_manifest, runtime_freeze_test):
    if not tool.is_file():
        fail(f"Render-profile workflow tool is missing: {tool.relative_to(ROOT)}")
if profile_analyzer.is_file():
    analyzer_source = profile_analyzer.read_text(encoding="utf-8")
    for token in ("Pipeline profile \\(5s, CPU call times except gpuComplete\\):",
                  "worst_window_p95", "sample-weighted averages", "submit-to-fence completion latency"):
        if token not in analyzer_source:
            fail(f"Render-profile analyzer is missing required parsing/interpretation: {token}")
    if "requests.post" in analyzer_source or "urllib" in analyzer_source:
        fail("Render-profile analyzer must remain offline and dependency-free")
if profile_set_validator.is_file():
    set_source = profile_set_validator.read_text(encoding="utf-8")
    for token in ("IDENTITY_KEYS", "display.peak_refresh_rate", "thermal_review", 'parsed["windows"]',
                  "thermal.snapshot_file", "expected_label", "duration_seconds", "profiler_windows",
                  "orphan_logs", "thermal_path.stat().st_size"):
        if token not in set_source:
            fail(f"Matched capture-set validator is missing required evidence check: {token}")
if runtime_freeze.is_file():
    freeze_source = runtime_freeze.read_text(encoding="utf-8")
    for token in ("TRACKED_DIRS", "BASELINE_MANIFEST", "PATCH_MANIFEST", "hashlib.sha256",
                  "runtime tree differs from the pinned frame-generation runtime",
                  "post-M4.28 patch manifest adds untracked runtime paths", "REMOVED_RUNTIME_PATHS"):
        if token not in freeze_source:
            fail(f"M4 runtime freeze guard is missing required check: {token}")
if profile_capture.is_file():
    capture_source = profile_capture.read_text(encoding="utf-8")
    for token in ("ValidateSet('baseline', 'candidate')", "build.fingerprint",
                  "dumpsys thermalservice", "ProfilerWindows -lt 3", "ThermalExit",
                  "Could not capture thermalservice snapshot", "logcat -d -v threadtime",
                  "FallbackProfilePath", "DiagnosticPath", "FallbackProfileLines"):
        if token not in capture_source:
            fail(f"ADB profile capture utility is missing required operation: {token}")
    if "settings put" in capture_source or "setprop" in capture_source:
        fail("ADB profile capture utility must not change device settings or properties")


# Research-branch golden-frame benchmark must remain runnable and discoverable.

benchmark_tool = ROOT / "tools/motionfg_benchmark.py"
benchmark_smoke = ROOT / "tests/MotionFGBenchmarkHarnessSmokeTest.py"
benchmark_spec = ROOT / "docs/research/BENCHMARK_HARNESS_SPEC.ru.md"

# The golden-frame benchmark must exercise the repository's existing CPU reference,
# not only nearest-frame and pixel-blend controls.
benchmark_cpu_adapter = ROOT / "tools/MotionFGBenchmarkCpuReference.java"
if not benchmark_cpu_adapter.is_file():
    fail("Missing MotionFGBenchmarkCpuReference.java CPU candidate adapter")
if benchmark_tool.is_file():
    benchmark_source = benchmark_tool.read_text(encoding="utf-8")
    if "def render_cpu_reference(" not in benchmark_source or 'commands.add_parser("cpu-reference"' not in benchmark_source:
        fail("Golden-frame benchmark does not expose the MotionFG CPU reference candidate path")
if benchmark_cpu_adapter.is_file():
    adapter_source = benchmark_cpu_adapter.read_text(encoding="utf-8")
    for required_token in ("ReferenceMotionSolver.solve(", "EngineFlowConsistency.evaluate(",
                           "EngineBidirectionalReconstruction.reconstruct(", "resolveSafe(",
                           "hasGlobalPhotometricShift(", "normalizeMeanStd(", "auto-mean-std", "auto-mean-gain", "private static byte[][] normalizePairMean(", "flow-diagnostics.json", "forward_mean_epe_px", "consistency_rejection_ratio", "parseOptionalFloat"):
        if required_token not in adapter_source:
            fail(f"CPU benchmark adapter is missing required MotionFG reference stage or offline experiment hook: {required_token}")

for required_path in (benchmark_tool, benchmark_smoke, benchmark_spec):
    if not required_path.is_file():
        fail(f"Missing research benchmark asset: {required_path.relative_to(ROOT)}")
if benchmark_tool.is_file():
    benchmark_source = benchmark_tool.read_text(encoding="utf-8")
    for required_token in ("def generate_dataset(", "def load_and_verify_dataset(",
                           "def image_metrics(", "def edge_mae(", "def evaluate_dataset(",
                           "def self_test(", "sha256_file", "scene_cut", "occlusion_foreground", "flash_with_motion"):
        if required_token not in benchmark_source:
            fail(f"Golden-frame benchmark is missing required capability: {required_token}")

if errors:
    for error in errors:
        print("FAIL:", error)
    sys.exit(1)
print(f"Structural checks passed: {len(java_sources)} Java files, {len(kotlin_sources)} Kotlin files, "
      f"{len(shader_files)} fragment shaders, {len(used_strings)} referenced string keys.")
