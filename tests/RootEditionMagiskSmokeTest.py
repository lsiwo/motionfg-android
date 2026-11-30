from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
activity = (ROOT / "app/java/dev/lsiwo/motionfg/RootAccess.java").read_text()
screen = (ROOT / "app/java/dev/lsiwo/motionfg/RootDiagnosticsActivity.java").read_text()
overlay = (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text()
service = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureService.java").read_text()
engine = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text()
manifest = (ROOT / "app/AndroidManifest.xml").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()

assert 'new ProcessBuilder("su", "-c", script)' in activity
assert "uid=0" in activity
assert "scaling_cur_freq" in activity and "cpuinfo_max_freq" in activity
assert "CPU POLICIES" in activity and "thermal_zone" in activity
assert "gpu_busy_percentage" in activity and "DEVFREQ_NAME" in activity
assert "MotionFG GPU" in activity
assert "renice -n -4" in activity and "RESTORED=1" in activity
assert "-gt -4 ]; then" in activity
assert "root_render_priority" in screen
assert "REQUEST ROOT / REFRESH" in screen
assert "Root diagnostics are read-only" in screen
assert "saveRootBenchmarkSample(false)" in overlay and "saveRootBenchmarkSample(true)" in overlay
assert '"dev.lsiwo.motionfg.root".equals(getPackageName())' in overlay
assert "showComparison()" in screen and "NOT MATCHED" in screen
assert "root_ab_save_stock" in overlay and "root_ab_save_root" in overlay
assert "root_ab_overlay_hint" in screen and "root_ab_compare" in screen
assert "root_render_priority" in service and "restoreRootRenderPriority" in service
assert service.index("restoreRootRenderPriority();") < service.index("oldEngine.close()")
assert "gpuWorkerThreadId()" in engine
assert "android:name=\"dev.lsiwo.motionfg.MainActivity\"" in manifest
assert 'applicationId = "dev.lsiwo.motionfg.root"' in gradle
assert 'versionName = "0.1.1"' in gradle
print("Root Edition Magisk source smoke test passed")
