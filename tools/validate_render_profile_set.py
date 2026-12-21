#!/usr/bin/env python3
"""Validate matched baseline/candidate ADB capture sets before GPU analysis.

This checks capture completeness and static device/display identity. It does not
claim thermal equivalence; thermal and battery snapshots are surfaced for manual
review because they vary during sustained mobile workloads.
"""
from __future__ import annotations

import argparse
import sys
import tempfile
from pathlib import Path
from typing import Any

from analyze_render_profile import ProfileError, compare, parse_log, render_text

IDENTITY_KEYS = (
    "device.model", "device.manufacturer", "build.fingerprint", "android.release",
    "android.sdk", "display.size", "display.density", "display.peak_refresh_rate",
    "display.min_refresh_rate",
)


class SetError(ValueError):
    pass


def read_metadata(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8-sig", errors="replace").splitlines():
        if "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip()
    return values


def load_captures(folder: Path, expected_label: str) -> dict[str, list[tuple[Path, Path, dict[str, str]]]]:
    if not folder.is_dir():
        raise SetError(f"Capture directory does not exist: {folder}")
    captures: dict[str, list[tuple[Path, Path, dict[str, str]]]] = {}
    metadata_files = sorted(folder.glob("*-metadata.txt"))
    if not metadata_files:
        raise SetError(f"No *-metadata.txt capture manifests found in {folder}")
    # The PowerShell collector can retain an auxiliary copy of recovered
    # records. Only its main log is authoritative for the declared count.
    stems = {path.name[:-len("-metadata.txt")] for path in metadata_files}
    known_logs = {stem + suffix for stem in stems for suffix in (".log", "-fallback-profile.log")}
    orphan_logs = sorted(path.name for path in folder.glob("*.log") if path.name not in known_logs)
    if orphan_logs:
        raise SetError(f"Log files have no matching metadata manifests in {folder}: {orphan_logs}")
    for metadata_path in metadata_files:
        stem = metadata_path.name[:-len("-metadata.txt")]
        log_path = folder / (stem + ".log")
        if not log_path.is_file():
            raise SetError(f"Metadata has no matching log: {metadata_path}")
        metadata = read_metadata(metadata_path)
        label = metadata.get("label", "").strip().lower()
        if label != expected_label:
            raise SetError(
                f"Capture label mismatch in {metadata_path.name}: expected {expected_label!r}, got {label!r}"
            )
        scenario = metadata.get("scenario", "").strip()
        if not scenario:
            raise SetError(f"Missing scenario in metadata: {metadata_path}")
        try:
            duration = int(metadata.get("duration_seconds", ""))
        except ValueError as exc:
            raise SetError(f"Invalid or missing duration_seconds in {metadata_path.name}") from exc
        if duration < 30:
            raise SetError(f"Capture duration is below 30 seconds in {metadata_path.name}")
        try:
            parsed = parse_log(log_path)
        except (OSError, ProfileError) as exc:
            raise SetError(str(exc)) from exc
        if parsed["windows"] < 3:
            raise SetError(f"{log_path.name}: only {parsed['windows']} profiler windows; minimum is 3")
        try:
            recorded_windows = int(metadata.get("profiler_windows", ""))
        except ValueError as exc:
            raise SetError(f"Invalid or missing profiler_windows in {metadata_path.name}") from exc
        if recorded_windows != parsed["windows"]:
            raise SetError(
                f"Profiler-window count mismatch in {metadata_path.name}: "
                f"metadata={recorded_windows}, parsed={parsed['windows']}"
            )
        for key in IDENTITY_KEYS:
            if not metadata.get(key):
                raise SetError(f"Missing required identity metadata {key!r} in {metadata_path.name}")
        thermal_name = metadata.get("thermal.snapshot_file", "").strip()
        if not thermal_name or Path(thermal_name).name != thermal_name:
            raise SetError(f"Invalid thermal snapshot filename in {metadata_path.name}")
        thermal_path = folder / thermal_name
        if not thermal_path.is_file() or thermal_path.stat().st_size == 0:
            raise SetError(f"Missing or empty thermal snapshot referenced by {metadata_path.name}")
        captures.setdefault(scenario, []).append((log_path, metadata_path, metadata))
    return captures


def _consistent_optional_field(
    captures: dict[str, list[tuple[Path, Path, dict[str, str]]]],
    field: str,
    label: str,
) -> str | None:
    values = {
        metadata.get(field, "").strip()
        for runs in captures.values()
        for _, _, metadata in runs
    }
    if len(values) > 1:
        raise SetError(f"Mixed {field} values in {label} capture set: {sorted(values)}")
    value = next(iter(values), "")
    return value or None


def _combined_profile(captures: list[tuple[Path, Path, dict[str, str]]], name: str,
                      tmp: Path) -> dict[str, Any]:
    combined_path = tmp / f"{name}.log"
    combined_path.write_text("\n".join(path.read_text(encoding="utf-8", errors="replace")
                                           for path, _, _ in captures), encoding="utf-8")
    return parse_log(combined_path)


def validate(baseline_dir: Path, candidate_dir: Path) -> tuple[str, list[dict[str, Any]]]:
    baseline = load_captures(baseline_dir, "baseline")
    candidate = load_captures(candidate_dir, "candidate")
    baseline_backend = _consistent_optional_field(baseline, "graphics.backend", "baseline")
    candidate_backend = _consistent_optional_field(candidate, "graphics.backend", "candidate")
    baseline_renderer = _consistent_optional_field(baseline, "graphics.renderer", "baseline")
    candidate_renderer = _consistent_optional_field(candidate, "graphics.renderer", "candidate")
    baseline_renderer_observed = _consistent_optional_field(
        baseline, "graphics.renderer_observed", "baseline"
    )
    candidate_renderer_observed = _consistent_optional_field(
        candidate, "graphics.renderer_observed", "candidate"
    )
    if (baseline_backend is None) != (candidate_backend is None):
        raise SetError("Graphics backend metadata is missing on one side; recapture both sets with the same capture-tool version")
    if (baseline_renderer is None) != (candidate_renderer is None):
        raise SetError("Graphics renderer metadata is missing on one side; recapture both sets with the same capture-tool version")
    for label, backend, renderer, observed in (
        ("baseline", baseline_backend, baseline_renderer, baseline_renderer_observed),
        ("candidate", candidate_backend, candidate_renderer, candidate_renderer_observed),
    ):
        if backend is not None and observed != "true":
            raise SetError(f"{label} renderer identity was not explicitly observed by the capture tool")
        if backend == "angle" and (renderer is None or "angle" not in renderer.casefold()):
            raise SetError(f"{label} is labelled ANGLE but its observed renderer does not identify ANGLE: {renderer!r}")
    if set(baseline) != set(candidate):
        missing_candidate = sorted(set(baseline) - set(candidate))
        missing_baseline = sorted(set(candidate) - set(baseline))
        raise SetError(f"Scenario mismatch; missing candidate={missing_candidate}, missing baseline={missing_baseline}")
    summaries: list[dict[str, Any]] = []
    with tempfile.TemporaryDirectory(prefix="motionfg-profile-set-") as temp_dir:
        temp = Path(temp_dir)
        for index, scenario in enumerate(sorted(baseline)):
            before_runs, after_runs = baseline[scenario], candidate[scenario]
            if len(before_runs) != len(after_runs):
                raise SetError(f"Scenario {scenario!r} has {len(before_runs)} baseline runs but {len(after_runs)} candidate runs")
            for run_index, (before, after) in enumerate(zip(before_runs, after_runs), 1):
                for key in IDENTITY_KEYS:
                    if before[2][key] != after[2][key]:
                        raise SetError(
                            f"Scenario {scenario!r} run {run_index}: device/display mismatch for {key}: "
                            f"{before[2][key]!r} != {after[2][key]!r}"
                        )
                if before[2]["duration_seconds"] != after[2]["duration_seconds"]:
                    raise SetError(
                        f"Scenario {scenario!r} run {run_index}: capture duration mismatch "
                        f"{before[2]['duration_seconds']} != {after[2]['duration_seconds']} seconds"
                    )
            before_profile = _combined_profile(before_runs, f"baseline-{index}", temp)
            after_profile = _combined_profile(after_runs, f"candidate-{index}", temp)
            summaries.append({
                "scenario": scenario,
                "baseline_runs": len(before_runs),
                "candidate_runs": len(after_runs),
                "graphics": {
                    "baseline_backend": baseline_backend or "legacy/unspecified",
                    "candidate_backend": candidate_backend or "legacy/unspecified",
                    "baseline_renderer": baseline_renderer or "legacy/unspecified",
                    "candidate_renderer": candidate_renderer or "legacy/unspecified",
                },
                "comparison": compare(before_profile, after_profile),
                "thermal_review": "Compare the paired -thermal.txt snapshots manually; thermal state is not normalized by this gate.",
            })
    return "Capture set is structurally matched and ready for performance review.", summaries


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline-dir", required=True, type=Path)
    parser.add_argument("--candidate-dir", required=True, type=Path)
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()
    try:
        message, summaries = validate(args.baseline_dir, args.candidate_dir)
    except (OSError, SetError) as exc:
        print(f"BLOCKED: {exc}", file=sys.stderr)
        return 2
    if args.json:
        import json
        print(json.dumps({"status": "ready", "message": message, "scenarios": summaries}, indent=2))
    else:
        print(message)
        for item in summaries:
            print(f"\nScenario: {item['scenario']} ({item['baseline_runs']} paired run(s))")
            print(render_text(item["comparison"]))
            print(item["thermal_review"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
