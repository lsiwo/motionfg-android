#!/usr/bin/env python3
"""New installs default to native capture detail; saved choices remain respected."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]
checks = {
    "app/java/dev/lsiwo/motionfg/CaptureProfile.java": "storedValue == PERFORMANCE_ID ? PERFORMANCE : NATIVE",
    "app/java/dev/lsiwo/motionfg/RenderSettings.java": "int fallback = CaptureProfile.NATIVE_ID;",
    "app/java/dev/lsiwo/motionfg/RenderSettings.java#intent": "CaptureProfile.NATIVE_ID",
    "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt": "val profile: Int = CaptureProfile.NATIVE_ID,",
}
for item, token in checks.items():
    path, _, marker = item.partition("#")
    source = (root / path).read_text(encoding="utf-8")
    if token not in source:
        raise SystemExit(f"Native capture default missing in {item}: {token}")
settings = (root / "app/java/dev/lsiwo/motionfg/RenderSettings.java").read_text(encoding="utf-8")
assert "p.getInt(PROFILE, fallback)" in settings
assert "this.profile = profile == null ? CaptureProfile.NATIVE : profile;" in settings
assert "this.motion = GenerationModePolicy.motionQuality(this.profile);" in settings
print("Native capture default passed: new/invalid settings use native detail; persisted explicit profiles are retained.")
