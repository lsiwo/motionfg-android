#!/usr/bin/env python3
"""Regression tests for baseline/candidate capture-set identity and completeness."""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / "tools/validate_render_profile_set.py"
FIXTURES = ROOT / "tests/fixtures/render-profile"
META = {
    "scenario": "pan-camera", "device.model": "POCO F4 GT",
    "device.manufacturer": "Xiaomi", "build.fingerprint": "test/fingerprint",
    "android.release": "14", "android.sdk": "34", "display.size": "1080x2400",
    "display.density": "440", "display.peak_refresh_rate": "120.0",
    "display.min_refresh_rate": "60.0", "thermal.snapshot_file": "thermal.txt",
    "duration_seconds": "180", "profiler_windows": "3",
    "graphics.backend": "device-default", "graphics.renderer": "Adreno (TM) 730",
    "graphics.renderer_observed": "true",
}


def invoke(baseline: Path, candidate: Path):
    return subprocess.run(
        [sys.executable, str(TOOL), "--baseline-dir", str(baseline),
         "--candidate-dir", str(candidate), "--json"],
        capture_output=True, text=True, encoding="utf-8",
    )


with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    baseline, candidate = root / "baseline", root / "candidate"
    baseline.mkdir(); candidate.mkdir()

    def seed(folder: Path, label: str, source: str, stamp: str = "20261122-100000"):
        stem = f"{label}-pan-camera-{stamp}"
        (folder / f"{stem}.log").write_text((FIXTURES / source).read_text(encoding="utf-8"), encoding="utf-8")
        metadata = {**META, "label": label}
        (folder / f"{stem}-metadata.txt").write_text(
            "\n".join(f"{key}={value}" for key, value in metadata.items()) + "\n", encoding="utf-8")
        (folder / "thermal.txt").write_text("synthetic thermal fixture\n", encoding="utf-8")
        return stem

    bstem = seed(baseline, "baseline", "baseline.log")
    cstem = seed(candidate, "candidate", "candidate.log")
    result = invoke(baseline, candidate)
    assert result.returncode == 0, result.stderr
    data = json.loads(result.stdout)
    assert data["status"] == "ready" and data["scenarios"][0]["scenario"] == "pan-camera"
    assert data["scenarios"][0]["comparison"]["stages"]["motion"]["avg_ms"]["delta"] < 0
    assert data["scenarios"][0]["graphics"]["baseline_backend"] == "device-default"
    assert data["scenarios"][0]["graphics"]["candidate_backend"] == "device-default"

    # Capture-MotionFGProfile.ps1 writes an optional diagnostic sidecar
    # for the same run. Its contents must never be counted a second time.
    sidecar = candidate / f"{cstem}-fallback-profile.log"
    sidecar.write_text((FIXTURES / "candidate.log").read_text(encoding="utf-8"), encoding="utf-8")
    with_sidecar = invoke(baseline, candidate)
    assert with_sidecar.returncode == 0, with_sidecar.stderr
    with_comparison = json.loads(with_sidecar.stdout)["scenarios"][0]["comparison"]
    original_comparison = data["scenarios"][0]["comparison"]
    assert with_comparison["candidate"]["windows"] == original_comparison["candidate"]["windows"] == 3
    assert with_comparison["stages"] == original_comparison["stages"]
    sidecar.unlink()
    unrelated_sidecar = candidate / "unrelated-fallback-profile.log"
    unrelated_sidecar.write_text("not from any registered capture", encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "no matching metadata" in blocked.stderr
    unrelated_sidecar.unlink()

    # An ANGLE candidate is explicit in the report, not inferred from FPS.
    candidate_meta = candidate / f"{cstem}-metadata.txt"
    candidate_meta.write_text(
        "\n".join(f"{key}={('angle' if key == 'graphics.backend' else 'ANGLE (Adreno)' if key == 'graphics.renderer' else value)}"
                  for key, value in {**META, "label": "candidate"}.items()) + "\n", encoding="utf-8")
    angle_result = invoke(baseline, candidate)
    assert angle_result.returncode == 0, angle_result.stderr
    angle_data = json.loads(angle_result.stdout)
    assert angle_data["scenarios"][0]["graphics"]["candidate_backend"] == "angle"
    assert angle_data["scenarios"][0]["graphics"]["candidate_renderer"] == "ANGLE (Adreno)"

    # A hand-edited ANGLE label cannot pass without an ANGLE renderer identity.
    candidate_meta.write_text(
        "\n".join(f"{key}={('angle' if key == 'graphics.backend' else 'Adreno (TM) 730' if key == 'graphics.renderer' else value)}"
                    for key, value in {**META, "label": "candidate"}.items()) + "\n", encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "labelled ANGLE" in blocked.stderr
    candidate_meta.write_text(
        "\n".join(f"{key}={('angle' if key == 'graphics.backend' else 'ANGLE (Adreno)' if key == 'graphics.renderer' else value)}"
                    for key, value in {**META, "label": "candidate"}.items()) + "\n", encoding="utf-8")

    # A capture directory must not silently mix GLES and ANGLE runs.
    mixed_stem = seed(candidate, "candidate", "candidate.log", "20261122-100500")
    mixed_meta = candidate / f"{mixed_stem}-metadata.txt"
    mixed_meta.write_text(
        "\n".join(f"{key}={('device-default' if key == 'graphics.backend' else 'Adreno (TM) 730' if key == 'graphics.renderer' else value)}"
                  for key, value in {**META, "label": "candidate"}.items()) + "\n", encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "Mixed graphics.backend values" in blocked.stderr
    (candidate / f"{mixed_stem}.log").unlink()
    mixed_meta.unlink()
    (candidate / "thermal.txt").write_text("synthetic thermal fixture\n", encoding="utf-8")

    # Static device/display identity mismatch blocks comparison.
    candidate_meta.write_text(
        "\n".join(f"{key}={('1080x1920' if key == 'display.size' else value)}"
                  for key, value in {**META, "label": "candidate"}.items()) + "\n", encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "device/display mismatch" in blocked.stderr

    # Labels, duration, parsed-window counts, orphan logs and thermal snapshots are guarded.
    candidate_meta.write_text(
        "\n".join(f"{key}={value}" for key, value in {**META, "label": "baseline"}.items()) + "\n",
        encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "Capture label mismatch" in blocked.stderr

    candidate_meta.write_text(
        "\n".join(f"{key}={value}" for key, value in {**META, "label": "candidate", "duration_seconds": "120"}.items()) + "\n",
        encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "duration mismatch" in blocked.stderr

    candidate_meta.write_text(
        "\n".join(f"{key}={value}" for key, value in {**META, "label": "candidate", "profiler_windows": "99"}.items()) + "\n",
        encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "Profiler-window count mismatch" in blocked.stderr

    candidate_meta.write_text(
        "\n".join(f"{key}={value}" for key, value in {**META, "label": "candidate"}.items()) + "\n",
        encoding="utf-8")
    orphan = candidate / "orphan.log"
    orphan.write_text((FIXTURES / "candidate.log").read_text(), encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "no matching metadata" in blocked.stderr
    orphan.unlink()

    thermal = candidate / "thermal.txt"
    thermal.write_text("", encoding="utf-8")
    blocked = invoke(baseline, candidate)
    assert blocked.returncode == 2 and "thermal snapshot" in blocked.stderr

print("Render profile capture-set validation smoke test passed (synthetic fixtures only).")
