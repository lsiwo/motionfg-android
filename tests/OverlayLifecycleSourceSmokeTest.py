#!/usr/bin/env python3
"""Source regression checks for AccessibilityService reference/lifecycle safety."""
from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
overlay_path = root / "app/java/dev/lsiwo/motionfg/MotionOverlay.java"
overlay = overlay_path.read_text(encoding="utf-8")
errors = []
if re.search(r"(?m)^\s*static\s+MotionOverlay\s+active\s*;", overlay):
    errors.append("static strong AccessibilityService field remains")
if "WeakReference<MotionOverlay> active" not in overlay:
    errors.append("active service lookup is not weakly referenced")
if "private boolean clearActiveReference()" not in overlay:
    errors.append("service disconnect does not conditionally clear its own reference")
if "void hide()" not in overlay or "windows.removeViewImmediate(screen)" not in overlay:
    errors.append("overlay hide path does not detach the presentation window")
for path in (root / "app/java").rglob("*.java"):
    if "MotionOverlay.active" in path.read_text(encoding="utf-8"):
        errors.append(f"legacy static service access remains in {path.relative_to(root)}")
if errors:
    raise SystemExit("\n".join("FAIL: " + item for item in errors))
print("Overlay lifecycle source checks passed")
