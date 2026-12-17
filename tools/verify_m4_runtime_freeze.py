#!/usr/bin/env python3
"""Verify the M4.28 baseline, approved later edits, and retired scaler removals."""
from __future__ import annotations
import hashlib
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASELINE_MANIFEST = ROOT / "M4.28-RUNTIME-SHA256.txt"
PATCH_MANIFEST = ROOT / "POST-M4.28-RUNTIME-SHA256.txt"
TRACKED_DIRS = ("app/java", "app/kotlin", "app/assets")
# These legacy spatial reconstruction paths are intentionally removed from the
# distributable runtime. The baseline is historical and remains unchanged.
# New runtime code is allowed only through this explicit additive allow-list;
# all pre-existing paths still require the historical baseline + patch digest.
APPROVED_ADDED_RUNTIME_PATHS = {
    "app/java/dev/lsiwo/motionfg/GenerationModePolicy.java",
    "app/java/dev/lsiwo/motionfg/DeviceRenderBudget.java",
    "app/java/dev/lsiwo/motionfg/CaptureScope.java",
    "app/java/dev/lsiwo/motionfg/CaptureSurfaceExclusion.java",
    "app/java/dev/lsiwo/motionfg/SwapBackpressurePolicy.java",
    "app/java/dev/lsiwo/motionfg/EngineWorkPlan.java",
    "app/java/dev/lsiwo/motionfg/ReferenceMotionSolver.java",
    "app/java/dev/lsiwo/motionfg/EnginePyramidPlan.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuPyramid.java",
    "app/java/dev/lsiwo/motionfg/EngineFlowPlan.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuFlow.java",
    "app/java/dev/lsiwo/motionfg/EngineFlowConsistency.java",
    "app/java/dev/lsiwo/motionfg/EngineConsistencyPlan.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuConsistency.java",
    "app/java/dev/lsiwo/motionfg/EngineBidirectionalReconstruction.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuReconstruction.java",
    "app/java/dev/lsiwo/motionfg/EngineTemporalHistoryPolicy.java",
    "app/java/dev/lsiwo/motionfg/EngineSpatialSrReference.java",
    "app/java/dev/lsiwo/motionfg/EngineTemporalSrReference.java",
    "app/java/dev/lsiwo/motionfg/EngineTemporalSrMotionBridge.java",
    "app/java/dev/lsiwo/motionfg/EngineSpatialHistorySlots.java",
    "app/java/dev/lsiwo/motionfg/EngineSrGpuMemoryPlan.java",
    "app/java/dev/lsiwo/motionfg/EngineNeuralFusionReference.java",
    "app/java/dev/lsiwo/motionfg/EngineNeuralFgFrameReference.java",
    "app/java/dev/lsiwo/motionfg/EngineInferenceGate.java",
    "app/java/dev/lsiwo/motionfg/EngineInferenceWorker.java",
    "app/java/dev/lsiwo/motionfg/EngineModelCatalog.java",
    "app/java/dev/lsiwo/motionfg/EngineInferenceBackend.java",
    "app/java/dev/lsiwo/motionfg/EngineModelRuntime.java",
    "app/java/dev/lsiwo/motionfg/EngineResearchBatchBackend.java",
    "app/java/dev/lsiwo/motionfg/EngineJavaCpuReferenceBackend.java",
    "app/java/dev/lsiwo/motionfg/EngineNativeMotionReference.java",
    "app/java/dev/lsiwo/motionfg/EngineRgbReconstructionReference.java",
    "app/java/dev/lsiwo/motionfg/EngineNativeFrameBatch.java",
    "app/java/dev/lsiwo/motionfg/EngineNativeMotionConfidence.java",
    "app/java/dev/lsiwo/motionfg/EngineNativeSceneGuard.java",
    "app/java/dev/lsiwo/motionfg/EngineNativeMfgPolicy.java",
    "app/java/dev/lsiwo/motionfg/EngineCoverageRepairReference.java",
    "app/java/dev/lsiwo/motionfg/EngineDeadlineScheduler.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuStageCostModel.java",
    "app/java/dev/lsiwo/motionfg/EngineGlesTimerQueryAdapter.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuBidirectionalFlow.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuFramePipelineFactory.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuFrameMemoryPlan.java",
    "app/java/dev/lsiwo/motionfg/EngineQualityPolicy.java",
    "app/java/dev/lsiwo/motionfg/EngineGpuLumaPair.java",
    "app/assets/shaders/engine_pyramid.frag",
    "app/assets/shaders/engine_flow.frag",
    "app/assets/shaders/engine_consistency.frag",
    "app/assets/shaders/engine_reconstruct.frag",
    "app/assets/shaders/engine_sr_block.frag",
    "app/assets/shaders/engine_sr_resolve.frag",
    "app/assets/shaders/engine_sr_temporal.frag",
    "app/assets/shaders/engine_sr_scene.frag",
}
REMOVED_RUNTIME_PATHS = {
    # Alpha v1.2 §12.2: old opt-in Advanced diagnostics must not ship.
    "app/java/dev/lsiwo/motionfg/RootAccessProbe.java",
    "app/java/dev/lsiwo/motionfg/RootAccessController.java",
    "app/assets/shaders/fsr_easu.frag",
    "app/assets/shaders/fsr_easu_gather.frag",
    "app/assets/shaders/fsr_rcas.frag",
    "app/assets/shaders/triangle_310.vert",
    "app/assets/shaders/gsr2_convert.frag",
    "app/assets/shaders/gsr2_triangle.vert",
    "app/assets/shaders/gsr2_upscale.frag",
    "app/java/dev/lsiwo/motionfg/Gsr2Temporal.java",
    "third_party/snapdragon_gsr/LICENSE",
    "third_party/snapdragon_gsr/README.md",
}


def read_manifest(path: Path) -> dict[str, str]:
    expected: dict[str, str] = {}
    for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split(None, 1)
        if len(parts) != 2 or len(parts[0]) != 64:
            raise ValueError(f"Malformed SHA-256 manifest line {line_number} in {path.name}")
        digest, relative = parts
        normalized = relative.replace("\\", "/")
        if normalized in expected or Path(normalized).is_absolute() or ".." in Path(normalized).parts:
            raise ValueError(f"Invalid or duplicate runtime path in {path.name}: {relative}")
        expected[normalized] = digest.lower()
    return expected


def fail(message: str) -> int:
    print(f"FAIL: {message}", file=sys.stderr)
    return 1


def main() -> int:
    # Failure details contain runtime paths; keep them readable on consoles whose
    # ANSI code page cannot represent a non-ASCII checkout directory.
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="backslashreplace")
    if not BASELINE_MANIFEST.is_file() or not PATCH_MANIFEST.is_file():
        return fail("M4.28 baseline or approved post-M4.28 patch manifest is missing")
    try:
        expected = read_manifest(BASELINE_MANIFEST)
        patch = read_manifest(PATCH_MANIFEST)
    except (OSError, ValueError) as error:
        return fail(str(error))

    unknown = sorted(set(patch) - set(expected) - APPROVED_ADDED_RUNTIME_PATHS)
    if unknown:
        return fail(f"post-M4.28 patch manifest adds untracked runtime paths: {unknown}")
    if not APPROVED_ADDED_RUNTIME_PATHS.issubset(patch):
        return fail("An approved additive runtime path is missing from the post-M4.28 patch manifest")
    if set(patch) & REMOVED_RUNTIME_PATHS:
        return fail("A retired runtime path must not be reintroduced by the patch manifest")
    for path in REMOVED_RUNTIME_PATHS:
        expected.pop(path, None)
    expected.update(patch)

    actual: dict[str, str] = {}
    for relative_dir in TRACKED_DIRS:
        folder = ROOT / relative_dir
        if not folder.is_dir():
            return fail(f"Tracked runtime directory is missing: {relative_dir}")
        for path in folder.rglob("*"):
            if path.is_file():
                relative = path.relative_to(ROOT).as_posix()
                actual[relative] = hashlib.sha256(path.read_bytes()).hexdigest()

    present_retired = sorted(path for path in REMOVED_RUNTIME_PATHS if (ROOT / path).exists())
    missing = sorted(set(expected) - set(actual))
    added = sorted(set(actual) - set(expected))
    changed = sorted(name for name in set(expected) & set(actual) if expected[name] != actual[name])
    if present_retired or missing or added or changed:
        details = []
        if present_retired: details.append(f"retired_runtime_present={present_retired}")
        if missing: details.append(f"missing={missing}")
        if added: details.append(f"added={added}")
        if changed: details.append("changed=" + repr([(name, expected[name], actual[name]) for name in changed]))
        return fail("runtime tree differs from the pinned frame-generation runtime: " + "; ".join(details))

    print(
        f"M4.28 baseline + approved frame-generation runtime passed: "
        f"{len(actual)} Java/Kotlin/assets files pinned; {len(REMOVED_RUNTIME_PATHS)} retired scaler paths absent."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
