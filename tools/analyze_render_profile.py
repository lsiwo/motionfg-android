#!/usr/bin/env python3
"""Compare MotionFG five-second RenderPipelineProfiler logs.

The profiler's avg values are rounded to 0.1 ms; sample-weighted averages are
therefore approximate. The reported p95 is the worst per-window histogram
bucket, not a merged/global p95 across all samples. Extended histogram logs
also provide merged approximate percentile buckets when coverage is complete.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Any

PROFILE_RE = re.compile(
    r"Pipeline profile \(5s, CPU call times except gpuComplete\):\s*(.*)"
)
STAGE_RE = re.compile(
    r"(?P<name>[A-Za-z][A-Za-z0-9]*)\{n=(?P<n>\d+),avg=(?P<avg>\d+(?:\.\d+)?),"
    r"p95=(?P<p95><=?\d+(?:\.\d+)?|>\d+(?:\.\d+)?)(?:ms)?,"
    r"max=(?P<max>\d+(?:\.\d+)?)ms(?:,hist=(?P<hist>\d+(?::\d+)*))?\}"
)
PRESSURE_RE = re.compile(
    r"pressure\{missed=(?P<missed>\d+),replaced=(?P<replaced>\d+),"
    r"fencesMax=(?P<fences>\d+)\}"
)
FRAME_PATH_RE = re.compile(r"framePaths\{sub=(\d+:\d+:\d+:\d+),swap=(\d+:\d+:\d+:\d+),stageReplaced=(\d+),stageDiscarded=(\d+),swapFailed=(\d+)\}")
FRAME_GPU_RE = re.compile(r"frameGpu\{signalled=(\d+:\d+:\d+:\d+),uncertain=(\d+:\d+:\d+:\d+)\}")
HEARTBEAT_RE = re.compile(r"Pipeline heartbeat \(5s\):\s*(.*)")
ENGINE14_RE = re.compile(r"engine14Diag\{([A-Za-z_]+=[0-9]+(?:,[A-Za-z_]+=[0-9]+)*)\}")
ENGINE14_FIELDS = ("warmSubmit", "warmDeferred", "syntheticDraw", "reuse", "latePresent")
ENGINE14_REASONS = (
    "COST_MODEL_WARMING_UP", "DEADLINE_EXPIRED", "INVALID_SOURCE_TIMESTAMP",
    "SOURCE_TOO_OLD", "MANDATORY_WORK_EXCEEDS_BUDGET", "QUEUE_DEBT_UNKNOWN",
)
FRAME_KINDS = ("source", "experimental_pass", "legacy_warp_pass", "fallback")
P95_ORDER = {"<=0.25": 0, "<=0.5": 1, "<=1": 2, "<=2": 3,
             "<=4": 4, "<=8": 5, "<=16": 6, ">16": 7}


# Same fixed bucket boundaries as RenderPipelineProfiler; indices 0..6
# are the historical p95 buckets, and index 7+ maps to the old >16 bucket.
HIST_LIMITS_MS = ("<=0.25", "<=0.5", "<=1", "<=2", "<=4", "<=8", "<=16",
                  "<=32", "<=64", "<=128", "<=256", "<=512", ">512")


class ProfileError(ValueError):
    pass


def bucket_index(hist, percentile):
    rank = (sum(hist) * percentile + 99) // 100
    cumulative = 0
    for i, count in enumerate(hist):
        cumulative += count
        if cumulative >= rank:
            return i
    raise ProfileError("Empty histogram")


def merged_percentiles(hist):
    return {f"p{p}": HIST_LIMITS_MS[bucket_index(hist, p)] for p in (50, 95, 99)}


def parse_log(path: Path) -> dict[str, Any]:
    if not path.is_file():
        raise ProfileError(f"File not found: {path}")
    stage_totals: dict[str, dict[str, Any]] = {}
    windows = 0
    missed = replaced = 0
    fences_max = 0
    frame_paths = {"submission": dict.fromkeys(FRAME_KINDS, 0), "swap": dict.fromkeys(FRAME_KINDS, 0),
                   "stage_replaced": 0, "stage_discarded": 0, "swap_failed": 0, "reported_windows": 0}
    frame_gpu = {"signalled": dict.fromkeys(FRAME_KINDS, 0), "uncertain": dict.fromkeys(FRAME_KINDS, 0), "reported_windows": 0}
    engine14 = {"counts": dict.fromkeys(ENGINE14_FIELDS, 0), "fallback": {}, "reported_windows": 0}
    for line_number, line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
        profile = PROFILE_RE.search(line)
        if not profile:
            heartbeat = HEARTBEAT_RE.search(line)
            if not heartbeat or "engine14Diag{" not in heartbeat.group(1):
                continue
            profile = heartbeat
        windows += 1
        payload = profile.group(1)
        diag = ENGINE14_RE.search(payload)
        if payload.count("engine14Diag{") != int(diag is not None):
            raise ProfileError(f"Malformed or duplicate engine 1.4 diagnostics at {path}:{line_number}")
        if diag:
            pairs = [item.split("=", 1) for item in diag.group(1).split(",")]
            fields = {key: int(count) for key, count in pairs}
            if (len(pairs) != len(fields) or not set(ENGINE14_FIELDS) <= fields.keys()
                    or fields.keys() - set(ENGINE14_FIELDS) - set(ENGINE14_REASONS)
                    or fields["reuse"] > fields["syntheticDraw"]):
                raise ProfileError(f"Invalid engine 1.4 counters at {path}:{line_number}")
            engine14["reported_windows"] += 1
            for key, count in fields.items():
                target = engine14["counts"] if key in ENGINE14_FIELDS else engine14["fallback"]
                target[key] = target.get(key, 0) + count
        parsed_stages = 0
        seen = set()
        for match in STAGE_RE.finditer(payload):
            parsed_stages += 1
            name = match.group("name")
            if name in seen:
                raise ProfileError(f"Duplicate stage at {path}:{line_number}: {name}")
            seen.add(name)
            count = int(match.group("n"))
            if count <= 0:
                raise ProfileError(f"Invalid stage count at {path}:{line_number}")
            entry = stage_totals.setdefault(name, {
                "samples": 0, "weighted_avg_ms": 0.0, "max_ms": 0.0,
                "worst_window_p95": "<=0.25", "windows": 0,
                "histogram": [0] * len(HIST_LIMITS_MS), "histogram_samples": 0,
            })
            entry["samples"] += count
            # Avg has already been rounded to 0.1 ms in the Android logger.
            entry["weighted_avg_ms"] += float(match.group("avg")) * count
            entry["max_ms"] = max(entry["max_ms"], float(match.group("max")))
            p95 = match.group("p95")
            if p95 not in P95_ORDER:
                raise ProfileError(f"Unsupported p95 bucket at {path}:{line_number}: {p95}")
            if P95_ORDER[p95] > P95_ORDER[entry["worst_window_p95"]]:
                entry["worst_window_p95"] = p95
            raw_hist = match.group("hist")
            if raw_hist is not None:
                hist = [int(x) for x in raw_hist.split(":")]
                if len(hist) != len(HIST_LIMITS_MS) or sum(hist) != count:
                    raise ProfileError(f"Invalid histogram at {path}:{line_number}: {name}")
                if min(bucket_index(hist, 95), 7) != P95_ORDER[p95]:
                    raise ProfileError(f"Inconsistent p95 histogram at {path}:{line_number}: {name}")
                entry["histogram"] = [a + b for a, b in zip(entry["histogram"], hist)]
                entry["histogram_samples"] += count
            entry["windows"] += 1
        # Never silently drop a malformed stage in an otherwise valid window.
        pressure = PRESSURE_RE.search(payload)
        frames = FRAME_PATH_RE.search(payload)
        gpu_frames = FRAME_GPU_RE.search(payload)
        if payload.count("frameGpu{") != int(gpu_frames is not None):
            raise ProfileError(f"Malformed or duplicate GPU frame accounting at {path}:{line_number}")
        if gpu_frames:
            frame_gpu["reported_windows"] += 1
            for key, raw in (("signalled", gpu_frames.group(1)), ("uncertain", gpu_frames.group(2))):
                for kind, count in zip(FRAME_KINDS, raw.split(":")):
                    frame_gpu[key][kind] += int(count)
        if payload.count("framePaths{") != int(frames is not None):
            raise ProfileError(f"Malformed or duplicate frame path accounting at {path}:{line_number}")
        if frames:
            frame_paths["reported_windows"] += 1
            for key, raw in (("submission", frames.group(1)), ("swap", frames.group(2))):
                for kind, count in zip(FRAME_KINDS, raw.split(":")):
                    frame_paths[key][kind] += int(count)
            for i, key in enumerate(("stage_replaced", "stage_discarded", "swap_failed"), 3):
                frame_paths[key] += int(frames.group(i))
        if parsed_stages != len(re.findall(r"[A-Za-z][A-Za-z0-9]*\{n=", payload)) or (parsed_stages == 0 and not pressure and not frames and not gpu_frames and not diag):
            raise ProfileError(f"Malformed profiler line at {path}:{line_number}")
        if pressure:
            missed += int(pressure.group("missed"))
            replaced += int(pressure.group("replaced"))
            fences_max = max(fences_max, int(pressure.group("fences")))
    if windows == 0 or (not stage_totals and not frame_paths["reported_windows"] and not frame_gpu["reported_windows"] and not engine14["reported_windows"]):
        raise ProfileError(f"No MotionFG five-second profiler windows found in {path}")
    for entry in stage_totals.values():
        entry["avg_ms"] = entry["weighted_avg_ms"] / entry["samples"]
        del entry["weighted_avg_ms"]
        # Mixed old/new windows cannot support a merged distribution.
        hist = entry.pop("histogram")
        entry["merged_percentile_buckets_ms"] = (merged_percentiles(hist)
            if entry["histogram_samples"] == entry["samples"] else None)
    return {
        "file": str(path), "windows": windows, "stages": stage_totals,
        "frame_paths": frame_paths if frame_paths["reported_windows"] else None,
        "frame_gpu": frame_gpu if frame_gpu["reported_windows"] else None,
        "engine14": engine14 if engine14["reported_windows"] else None,
        "pressure": {"missed": missed, "replaced": replaced, "fences_max": fences_max},
    }


def compare(baseline: dict[str, Any], candidate: dict[str, Any]) -> dict[str, Any]:
    stage_names = sorted(set(baseline["stages"]) | set(candidate["stages"]))
    stages: dict[str, Any] = {}
    for name in stage_names:
        before = baseline["stages"].get(name)
        after = candidate["stages"].get(name)
        if before is None or after is None:
            stages[name] = {"status": "missing-on-one-side", "baseline": before, "candidate": after}
            continue
        stages[name] = {
            "status": "compared",
            "avg_ms": {"baseline": before["avg_ms"], "candidate": after["avg_ms"],
                       "delta": after["avg_ms"] - before["avg_ms"]},
            "max_ms": {"baseline": before["max_ms"], "candidate": after["max_ms"],
                       "delta": after["max_ms"] - before["max_ms"]},
            "worst_window_p95_bucket": {
                "baseline": before["worst_window_p95"],
                "candidate": after["worst_window_p95"],
                "delta_bucket_steps": P95_ORDER[after["worst_window_p95"]]
                    - P95_ORDER[before["worst_window_p95"]],
            },
            "samples": {"baseline": before["samples"], "candidate": after["samples"]},
            "merged_percentile_buckets_ms": {
                "baseline": before["merged_percentile_buckets_ms"],
                "candidate": after["merged_percentile_buckets_ms"],
            },
        }
    pressure = {}
    for key in ("missed", "replaced", "fences_max"):
        pressure[key] = {
            "baseline": baseline["pressure"][key],
            "candidate": candidate["pressure"][key],
            "delta": candidate["pressure"][key] - baseline["pressure"][key],
        }
    return {
        "baseline": {"file": baseline["file"], "windows": baseline["windows"]},
        "candidate": {"file": candidate["file"], "windows": candidate["windows"]},
        "stages": stages, "pressure": pressure,
        "frame_paths": {"baseline": baseline.get("frame_paths"), "candidate": candidate.get("frame_paths")},
        "frame_gpu": {"baseline": baseline.get("frame_gpu"), "candidate": candidate.get("frame_gpu")},
        "engine14": {"baseline": baseline.get("engine14"), "candidate": candidate.get("engine14")},
    }


def render_text(result: dict[str, Any]) -> str:
    lines = [
        f"Baseline:  {result['baseline']['file']} ({result['baseline']['windows']} windows)",
        f"Candidate: {result['candidate']['file']} ({result['candidate']['windows']} windows)",
        "Stage                         avg ms (base -> cand, delta)     max ms (base -> cand, delta)   worst-window p95",
    ]
    for name, values in result["stages"].items():
        if values["status"] != "compared":
            lines.append(f"{name:28} MISSING on one side")
            continue
        avg, maximum, p95 = values["avg_ms"], values["max_ms"], values["worst_window_p95_bucket"]
        lines.append(
            f"{name:28} {avg['baseline']:6.1f} -> {avg['candidate']:6.1f} ({avg['delta']:+6.1f})"
            f"  {maximum['baseline']:6.1f} -> {maximum['candidate']:6.1f} ({maximum['delta']:+6.1f})"
            f"  {p95['baseline']} -> {p95['candidate']}"
        )
        merged = values["merged_percentile_buckets_ms"]
        if merged["baseline"] is not None or merged["candidate"] is not None:
            lines.append(f"  merged p50/p95/p99 buckets (ms): {merged['baseline']} -> {merged['candidate']}")
    lines.append("Pressure (summed counters except max fences):")
    for key, value in result["pressure"].items():
        lines.append(f"  {key}: {value['baseline']} -> {value['candidate']} ({value['delta']:+d})")
    frames = result["frame_paths"]
    if frames["baseline"] is not None or frames["candidate"] is not None:
        lines.append(f"Frame output paths (submission/successful swap, not physical scanout): {frames}")
    gpu_frames = result["frame_gpu"]
    if gpu_frames["baseline"] is not None or gpu_frames["candidate"] is not None:
        lines.append(f"GPU fence observations (not physical display): {gpu_frames}")
    engine14 = result["engine14"]
    if engine14["baseline"] is not None or engine14["candidate"] is not None:
        lines.append(f"Engine 1.4 diagnostics (sampled windows, not physical scanout): {engine14}")
    lines.append("NOTE: CPU stage values are wall-time around calls/submissions, not isolated GPU execution.")
    lines.append("NOTE: gpuComplete is submit-to-fence completion latency, including queueing and polling.")
    lines.append("NOTE: averages use rounded per-window averages; p95 is the worst window bucket, not a global p95.")
    lines.append("NOTE: merged percentile buckets require complete histograms; not exact percentiles or physical scanout latency.")
    return "\n".join(lines)


def main() -> int:
    # Report paths verbatim on any host console. A Windows ANSI code page such as
    # Cp1252 cannot encode a Cyrillic checkout path and would abort the report.
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="backslashreplace")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", required=True, type=Path, help="baseline MotionFG logcat file")
    parser.add_argument("--candidate", required=True, type=Path, help="candidate MotionFG logcat file")
    parser.add_argument("--json", action="store_true", help="emit machine-readable JSON")
    args = parser.parse_args()
    try:
        result = compare(parse_log(args.baseline), parse_log(args.candidate))
    except (OSError, ProfileError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    print(json.dumps(result, indent=2, sort_keys=True) if args.json else render_text(result))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
