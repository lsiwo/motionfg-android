from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

probe = read("app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineLocalHistoryMaskGpuProbe.java")
borrowed = read("app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineProductionSrBorrowedFlowProbe.java")
flow = read("app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineTemporalSrGpuFlowProbe.java")
report = read("tools/motionfg_full_gpu_report.py")
runtime_shader = read("app/assets/shaders/engine_sr_temporal.frag")
runtime = read("app/java/dev/lsiwo/motionfg/GlVideo.java")

assert "EngineLocalHistoryMaskGpuProbe.run(" in borrowed
assert "t[2],t[1],reverse,mask,dx,dy,confidence,current,history,mode" in borrowed
assert "static final String MOTION_FIELDS" in flow
assert "EngineTemporalSrGpuFlowProbe.MOTION_FIELDS" in probe
assert "reverseFlow" in probe and "reverseMask" in probe
assert "MAX_LINEAR_SRGB_DELTA = 0.02" in probe
assert "flowRejectedTiles+residualRejectedTiles+acceptedTiles" in probe
assert "mismatches==0" in probe and "mode==0" in probe and "mode==2" in probe
assert "GL_RGBA8" in probe and "glDrawArrays(GL_TRIANGLES,0,3)" in probe
assert "local_history_mask_gpu=local_history_mask_evidence(lines)" in report
assert "MOTIONFG_LOCAL_HISTORY_MASK_GPU:" in report and "schema=15" in report
assert "EngineLocalHistoryMaskGpuProbe" not in runtime
assert "reverseMask" not in runtime_shader and "localHistoryMask" not in runtime_shader
for path in (ROOT / "app/java").rglob("*.java"):
    assert "EngineLocalHistoryMaskGpuProbe" not in path.read_text(encoding="utf-8")
print("PASS: local history-mask GLES prototype remains GPU-probe-only and requires live reverse-flow/mask parity")
