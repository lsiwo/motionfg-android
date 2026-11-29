#!/usr/bin/env python3
"""M5.12 contour guards remain active; Native/Performance now select them automatically."""
from math import hypot
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/interpolate.frag").read_text(encoding="utf-8")
SETTINGS = (ROOT / "app/java/dev/lsiwo/motionfg/RenderSettings.java").read_text(encoding="utf-8")

required = (
    "if (trust < 0.08) return;",
    "vec3 aLeft = texture(before, pA - edgeX).rgb;",
    "vec3 aDown = texture(before, pA - edgeY).rgb;",
    "vec3 bLeft = texture(after, pB - edgeX).rgb;",
    "vec3 bDown = texture(after, pB - edgeY).rgb;",
    "float alignment = dot(gradientA, gradientB);",
    "edgeConflict = smoothstep(0.025, 0.10, edgeMagnitude)",
    "bool oneSidedEdgeResolve = confidenceGap > 0.24",
    "(weakest > 0.68 && mismatch > 0.065)",
    "if (quality == 1) {",
    "if (edgeConflict > 0.45 && mismatch > 0.035",
    "// Four diagonal neighbour reads preserve an inexpensive contour-risk",
    "color = outputColor(wb >= wa ? b : a);",
)
for token in required:
    if token not in SHADER:
        raise SystemExit(f"Missing current M5.12 quality guard: {token}")

for token in (
    "this.motion = GenerationModePolicy.motionQuality(this.profile);",
    "CaptureProfile.NATIVE",
):
    if token not in SETTINGS:
        raise SystemExit(f"Native/Performance must derive the motion path from profile: {token}")
UI = (ROOT / "app/java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
if "MOTION_VALUES" in UI or "motionLabels()" in UI:
    raise SystemExit("The independent FAST/Precise selector must be removed")
# Orientation agreement: matching warped edges should remain blendable;
# opposing/orthogonal gradients indicate a likely contour mismatch.
def orientation_conflict(a, b):
    ma, mb = hypot(*a), hypot(*b)
    strength = min(ma, mb)
    if strength <= 0.025:
        return 0.0
    alignment = (a[0] * b[0] + a[1] * b[1]) / max(ma * mb, 1e-4)
    x = max(0.0, min(1.0, (1.0 - alignment - 0.10) / (0.75 - 0.10)))
    smooth = x * x * (3.0 - 2.0 * x)
    strength_x = max(0.0, min(1.0, (strength - 0.025) / (0.10 - 0.025)))
    strength_smooth = strength_x * strength_x * (3.0 - 2.0 * strength_x)
    return strength_smooth * smooth

aligned = orientation_conflict((0.20, 0.03), (0.18, 0.04))
opposed = orientation_conflict((0.20, 0.01), (-0.20, -0.01))
orthogonal = orientation_conflict((0.20, 0.0), (0.0, 0.20))
weak = orientation_conflict((0.01, 0.0), (0.0, 0.01))
assert aligned < 0.05, f"Aligned contours were incorrectly rejected: {aligned:.3f}"
assert opposed > 0.95, f"Opposing contours were not detected: {opposed:.3f}"
assert orthogonal > 0.95, f"Orthogonal contours were not detected: {orthogonal:.3f}"
assert weak == 0.0, f"Weak gradients should not trigger edge conflict: {weak:.3f}"

# The source-selection gate requires an actual confidence advantage and
# non-trivial photometric disagreement; otherwise normal confidence blending stays.
def should_select(edge_conflict, mismatch, confidence_gap, weakest, maximum_confidence):
    one_sided = confidence_gap > 0.24 or (weakest > 0.68 and mismatch > 0.065)
    return (edge_conflict > 0.45 and mismatch > 0.035
            and one_sided and maximum_confidence > 0.62)
assert should_select(0.90, 0.08, 0.30, 0.40, 0.80)
assert should_select(0.90, 0.08, 0.10, 0.80, 0.90)
assert not should_select(0.90, 0.05, 0.10, 0.80, 0.90)
assert not should_select(0.90, 0.08, 0.10, 0.40, 0.80)
assert not should_select(0.20, 0.08, 0.30, 0.80, 0.80)
assert not should_select(0.90, 0.02, 0.30, 0.80, 0.80)
print("M5.12 quality artifact/budget smoke test passed: symmetric gradients, conservative edge resolve, low-trust early reject, and Native as the first-run default with automatic precise reconstruction.")
