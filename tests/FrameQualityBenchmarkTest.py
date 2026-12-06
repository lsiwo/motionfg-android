"""Integration checks for the synthetic frame quality CLI."""

import json
from pathlib import Path
import subprocess
import sys
import tempfile


TOOL = Path(__file__).resolve().parents[1] / "tools" / "benchmark_frame_quality.py"


def run(*arguments, check=True):
    return subprocess.run(
        [sys.executable, str(TOOL), *map(str, arguments)],
        check=check, capture_output=True, text=True,
    )


with tempfile.TemporaryDirectory() as temporary:
    root = Path(temporary)
    classic = root / "classic"
    run("generate", classic)
    report = json.loads(run("score", classic).stdout)
    assert set(report) == {"occlusion", "hud", "cut", "repeat"}
    assert report["hud"]["blend"]["hud"]["exact"]
    assert report["occlusion"]["blend"]["disocclusion"]["mae"] > 0

    extended = root / "extended"
    replica = root / "replica"
    run("generate", extended, "--extended")
    run("generate", replica, "--extended")
    for path in extended.rglob("*"):
        if path.is_file():
            assert path.read_bytes() == (replica / path.relative_to(extended)).read_bytes()

    timeline = json.loads((extended / "timeline.json").read_text(encoding="utf-8"))
    candidates = root / "candidates"
    candidates.mkdir()
    for scene, timing in timeline.items():
        first = timing["input_a_us"]
        target = timing["target_us"]
        last = timing["input_b_us"]
        assert first < target < last
        assert timing["phase"] == (target - first) / (last - first)
        target_file = extended / scene / "target.pgm"
        (candidates / f"{scene}.pgm").write_bytes(target_file.read_bytes())

    assert (extended / "flash" / "target.pgm").read_bytes() != (
        extended / "flash" / "input-a.pgm").read_bytes()
    assert timeline["dropped"]["missing_source_us"] == [32_000]
    cadence = timeline["variable-cadence"]
    assert cadence["input_a_us"] - cadence["previous_source_us"] == 24_000
    assert cadence["input_b_us"] - cadence["input_a_us"] == 40_000
    assert cadence["phase"] == 0.4
    folder = extended / "variable-cadence"
    header = b"P5\n96 64\n255\n"
    a, b, blend = (
        (folder / name).read_bytes()[len(header):]
        for name in ("input-a.pgm", "input-b.pgm", "blend.pgm")
    )
    assert blend == bytes((3 * left + 2 * right + 2) // 5 for left, right in zip(a, b))

    report = json.loads(run("score", extended, "--candidate", candidates).stdout)
    assert len(report) == len(timeline) == 17
    for scene in report.values():
        metrics = scene["candidate"]["frame"]
        assert metrics["exact"] and metrics["mae"] == 0
        assert metrics["psnr_db"] is None and metrics["ssim_8x8"] == 1
    assert report["flash"]["blend"]["frame"]["ssim_8x8"] < 1

    (candidates / "occlusion.pgm").write_bytes(b"invalid")
    failed = run("score", extended, "--candidate", candidates, check=False)
    assert failed.returncode == 1 and "expected canonical P5" in failed.stderr

print("Frame quality benchmark passed: classic and extended fixtures, timestamps, MAE, PSNR and SSIM.")
