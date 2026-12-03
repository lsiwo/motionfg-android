#!/usr/bin/env python3
from pathlib import Path
root = Path(__file__).resolve().parents[1]
engine = (root / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
gpu = (root / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
policy = (root / "app/java/dev/lsiwo/motionfg/GenerationModePolicy.java").read_text(encoding="utf-8")
service = (root / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text(encoding="utf-8")
overlay = (root / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8")
demo = (root / "app/kotlin/dev/lsiwo/motionfg/DemoActivity.kt").read_text(encoding="utf-8")
checks = [
    ("live processing mode", "void setProcessingMode(int nextQuality, CaptureProfile nextProfile)", gpu, True),
    ("native profile grid", "case 0: return 6", policy, True),
    ("performance profile grid", "case 0: return 16", policy, True),
    ("engine forwards live profile with deferred grid rebuild", "gpu.setProcessingMode(motionQuality, profile, sourceWidth <= 0)", engine, True),
    ("profile and canvas changes reconfigure capture geometry", "(profileChanged || canvasChanged)", engine, True),
    
    ("profile no longer forces capture restart", "changed.profile != settings.profile", service, False),
    ("profile update is kept in active settings", "changed.motion, settings.hdr, changed.counter, changed.profile", service, True),
    ("adaptive controls update in place", "updateGenerationControls();", overlay, True),
    ("live profile resolution behavior is disclosed", "R.string.profile_live_hint", overlay, True),
    ("demo adaptive switch updates engine", "engine?.setDemoOutputMode(enabled, state.targetFps)", demo, True),
    ("demo has one switch listener", "setOnCheckedChangeListener", demo, False),
    ("SurfaceView stays visible", "surface.setVisibility(View.VISIBLE);", overlay, True),
    ("SurfaceView no longer becomes invisible", "surface.setVisibility(show ? View.VISIBLE : View.INVISIBLE)", overlay, False),
    ("external setting changes refresh panel contents in place", "rebuildPanelContents();", overlay, True),
    ("live panel root is preserved", "target.removeAllViews();", overlay, True),
    ("live settings are coalesced on GPU thread", "handler.postDelayed(applyPendingLiveSettings, 16L)", engine, True),
    ("independent motion precision selector is removed", "this::selectMotionQuality", overlay, False),
    ("optional bubble does not abort capture", "Quick-settings bubble unavailable", overlay, True),
]
for name, needle, source, expected in checks:
    if (needle in source) != expected:
        raise SystemExit(f"Live-mode/UI regression guard failed: {name}")
if "closePanel();\n            openPanel();" in overlay:
    raise SystemExit("Settings refresh must not detach/recreate the live settings panel")
if "private void rebuildPanelContents()" not in overlay:
    raise SystemExit("Settings panel refresh must rebuild child controls without replacing the overlay window")
refresh = overlay.split("private void rebuildPanelContents()", 1)[1].split("private void populatePanelContents(Context c)", 1)[0]
if "target.removeAllViews();" not in refresh or "closePanel()" in refresh or "windows.addView(panel" in refresh:
    raise SystemExit("Panel refresh must preserve its attached WindowManager root")
rebuild = gpu.split("private void rebuildMotionAnalysis()", 1)[1].split("private void configureMotionGrid()", 1)[0]
if "deleteTextures(fineLuma)" in rebuild or "deleteTextures(coarseLuma)" in rebuild:
    raise SystemExit("Live mode changes must reuse source luminance textures")
print("Live mode/UI guard passed: runtime quality, adaptive controls, persistent EGL surface, in-place panel refresh and GPU resource reuse")
