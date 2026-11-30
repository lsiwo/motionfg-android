from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
activity = (ROOT / "app/java/dev/lsiwo/motionfg/RootAccess.java").read_text()
screen = (ROOT / "app/java/dev/lsiwo/motionfg/RootDiagnosticsActivity.java").read_text()
manifest = (ROOT / "app/AndroidManifest.xml").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()

assert 'new ProcessBuilder("su", "-c", DIAGNOSTIC_SCRIPT)' in activity
assert "uid=0" in activity
assert "scaling_cur_freq" in activity and "thermal_zone" in activity
assert "gpuclk" in activity and "cur_freq" in activity
assert "REQUEST ROOT / REFRESH" in screen
assert "Read-only system diagnostics" in screen
assert "RootDiagnosticsActivity" in manifest
assert 'applicationId = "dev.lsiwo.motionfg.root"' in gradle
assert 'versionName = "0.1.1"' in gradle
print("Root Edition Magisk source smoke test passed")
