#!/usr/bin/env python3
"""Ensure adaptive GPU tier switches reuse preallocated flow textures."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
PROFILE = (ROOT / "app/java/dev/lsiwo/motionfg/CaptureProfile.java").read_text(encoding="utf-8")
PACER = (ROOT / "app/java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")


def body(source: str, signature: str) -> str:
    start = source.index(signature)
    opening = source.index("{", start)
    depth = 0
    for i in range(opening, len(source)):
        if source[i] == "{": depth += 1
        elif source[i] == "}":
            depth -= 1
            if depth == 0: return source[opening + 1:i]
    raise SystemExit(f"Unterminated method: {signature}")

switch = body(VIDEO, "int setAdaptiveTier(int nextTier)")
if "rebuildMotionAnalysis()" in switch or "deleteTextures(" in switch or "motionTexture(" in switch:
    raise SystemExit("Adaptive tier changes must not delete or allocate motion textures")
if "activateMotionGrid(normalized)" not in switch:
    raise SystemExit("Tier switch must select a preallocated motion grid")
if "return adaptiveTier;" not in switch:
    raise SystemExit("Tier switch must report the actually selected tier")
if "int maxPreparedAdaptiveTier()" not in VIDEO:
    raise SystemExit("Motion renderer must expose the actually prepared adaptive-tier ceiling")

rebuild = body(VIDEO, "private void rebuildMotionAnalysis()")
for token in ("for (int tier = startTier; tier <= maxTier; tier++)", "motionTexture(grid.coarseGridW", "motionTexture(grid.fineGridW", "targetTexture(GL_RG8"):
    if token not in rebuild:
        raise SystemExit(f"Motion-grid preallocation missing {token!r}")
if "GenerationModePolicy.maxAdaptiveTier(processingProfile)" not in rebuild:
    raise SystemExit("Preallocation must follow the selected generation mode's allowed tiers")
if "MAX_ADAPTIVE_PHASES = GenerationLimits.MAX_FACTOR" not in PACER:
    raise SystemExit("Adaptive phase work must remain bounded by the generated-frame safety ceiling")
POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/AdaptiveBudgetPolicy.java").read_text(encoding="utf-8")
if "MIN_FPS = 15" not in POLICY or "MAX_FPS = 240" not in POLICY:
    raise SystemExit("Adaptive output target range must remain 15 to 240 FPS")
if "boolean hasActivePair() { return pair != NONE; }" not in PACER:
    raise SystemExit("Frame pacer must expose whether an interpolation pair is active")
combined = body(ENGINE, "private void applyCombinedAdaptiveTier(boolean force, String reason)")
if "pacer.hasActivePair()" not in combined or "pendingAdaptiveTier = combined" not in combined:
    raise SystemExit("Automatic tier switches must wait for a source-pair boundary")
if "Math.min(combined, gpu.maxPreparedAdaptiveTier())" not in combined or "gpu.minPreparedAdaptiveTier()" not in combined:
    raise SystemExit("GPU/thermal decisions must remain within the prepared device-specific tier range")
if "applyPendingAdaptiveTierAtBoundary()" not in ENGINE or "if (draw) applyPendingAdaptiveTierAtBoundary();" not in ENGINE:
    raise SystemExit("Queued motion tiers must apply before the next pair estimate")
for token in ("NATIVE(0, 100)", "PERFORMANCE(3, 85)", "storedValue == PERFORMANCE_ID ? PERFORMANCE : NATIVE"):
    if token not in PROFILE:
        raise SystemExit(f"Generation mode persistence/mode policy missing {token!r}")
if "CaptureProfile.values().length == 3" not in (ROOT / "tests/GenerationModePolicySmokeTest.java").read_text(encoding="utf-8"):
    raise SystemExit("Exactly three public processing modes must remain")

print("Adaptive grid preallocation guard passed: runtime tier changes only switch prepared textures; no mid-stream GL allocation/deletion.")
