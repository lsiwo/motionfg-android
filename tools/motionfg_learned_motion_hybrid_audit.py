#!/usr/bin/env python3
"""Calibrate a confidence-gated learned-motion / analytic-SAD hybrid.

Threshold selection uses a disjoint synthetic calibration seed set. The
selected threshold is evaluated once on a held-out seed set. This is a
research-only CPU image-quality audit; it does not change runtime behavior.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import statistics
import sys

from motionfg_neural_fg import (
    SEED, PHASES, dataset, prepare as prepare_analytic, render,
    image_metrics, edge_mae, temporal_pair_metrics,
)
from motionfg_learned_motion import (
    validate, binary_model, learned_match, consistency,
)

WIDTH, HEIGHT = 48, 32
TEST_SEEDS = tuple(range(SEED + 2000, SEED + 2009))
CALIBRATION_SEEDS = tuple(range(SEED + 2009, SEED + 2018))
THRESHOLDS = (
    0.0, 0.05, 0.10, 0.15, 0.20, 0.25, 0.30, 0.35,
    0.40, 0.45, 0.50, 0.60, 0.70, 0.80, 0.90, 1.01,
)
RELATIVE_SLACK = 0.005
MIN_GAIN = 0.01


def gate_field(analytic: list[tuple], learned: list[tuple],
               threshold: float) -> list[tuple]:
    return [
        candidate if candidate[2] > threshold else baseline
        for baseline, candidate in zip(analytic, learned)
    ]


def hybrid_pair(a: bytes, b: bytes, analytic_pair: tuple,
                learned_forward: list[tuple], learned_reverse: list[tuple],
                threshold: float) -> tuple:
    _, _, w, h, analytic_forward, analytic_reverse, _, _ = analytic_pair
    forward = gate_field(analytic_forward, learned_forward, threshold)
    reverse = gate_field(analytic_reverse, learned_reverse, threshold)
    return (
        a, b, w, h, forward, reverse,
        consistency(forward, reverse, w, h),
        consistency(reverse, forward, w, h),
    )


def evaluate_seedset(seeds: tuple[int, ...], model: dict,
                     thresholds: tuple[float, ...]) -> dict[float, list[dict]]:
    rows_by_threshold = {threshold: [] for threshold in thresholds}
    for seed in seeds:
        scene, frames = dataset(seed, WIDTH, HEIGHT)
        a, b = frames[0], frames[-1]
        analytic_pair = prepare_analytic(a, b, WIDTH, HEIGHT)
        learned_forward = learned_match(a, b, WIDTH, HEIGHT, model)
        learned_reverse = learned_match(b, a, WIDTH, HEIGHT, model)
        pairs = {
            threshold: hybrid_pair(
                a, b, analytic_pair, learned_forward, learned_reverse, threshold
            )
            for threshold in thresholds
        }
        previous_truth = previous_baseline = None
        previous_candidates = {threshold: None for threshold in thresholds}
        for phase, truth in zip(PHASES, frames[1:-1]):
            baseline = render(analytic_pair, None, phase, "splat")
            baseline_metrics = {
                **image_metrics(truth, baseline),
                "edge_mae": edge_mae(truth, baseline, WIDTH, HEIGHT),
            }
            if previous_truth is None:
                baseline_metrics["temporal_delta_mae"] = None
            else:
                baseline_metrics.update(
                    temporal_pair_metrics(
                        previous_truth, truth, previous_baseline, baseline
                    )
                )
            for threshold in thresholds:
                candidate = render(pairs[threshold], None, phase, "splat")
                candidate_metrics = {
                    **image_metrics(truth, candidate),
                    "edge_mae": edge_mae(truth, candidate, WIDTH, HEIGHT),
                }
                previous_candidate = previous_candidates[threshold]
                if previous_truth is None:
                    candidate_metrics["temporal_delta_mae"] = None
                else:
                    candidate_metrics.update(
                        temporal_pair_metrics(
                            previous_truth, truth, previous_candidate, candidate
                        )
                    )
                rows_by_threshold[threshold].append({
                    "scene": scene,
                    "seed": seed,
                    "phase": phase,
                    "baseline": baseline_metrics,
                    "candidate": candidate_metrics,
                    "baseline_sha256": hashlib.sha256(baseline).hexdigest(),
                    "candidate_sha256": hashlib.sha256(candidate).hexdigest(),
                })
                previous_candidates[threshold] = candidate
            previous_truth, previous_baseline = truth, baseline
    return rows_by_threshold


def assess(rows: list[dict], model_bytes: bytes, threshold: float,
           seeds: tuple[int, ...]) -> dict:
    index = {}
    baseline_mae = []
    candidate_mae = []
    regressions = []
    changed = 0
    scenes = {}
    for row in rows:
        seed, phase, scene = row["seed"], row["phase"], row["scene"]
        key = (seed, phase)
        if seed not in seeds or phase not in PHASES or key in index:
            raise ValueError("Unexpected or duplicate hybrid audit result")
        if scenes.setdefault(seed, scene) != scene:
            raise ValueError("Scene identity changed within seed")
        for side in ("baseline", "candidate"):
            metrics = row[side]
            for metric in ("mae", "edge_mae", "temporal_delta_mae"):
                value = metrics.get(metric)
                if metric == "temporal_delta_mae" and phase == PHASES[0]:
                    if value is not None:
                        raise ValueError("Unexpected first temporal metric")
                    continue
                if type(value) not in (int, float) or not math.isfinite(value) or value < 0:
                    raise ValueError("Invalid hybrid image metric")
        if not isinstance(row.get("baseline_sha256"), str) or not isinstance(
            row.get("candidate_sha256"), str
        ):
            raise ValueError("Missing hybrid image digest")
        changed += int(row["baseline_sha256"] != row["candidate_sha256"])
        baseline_mae.append(row["baseline"]["mae"])
        candidate_mae.append(row["candidate"]["mae"])
        for metric in ("mae", "edge_mae", "temporal_delta_mae"):
            base = row["baseline"].get(metric)
            candidate = row["candidate"].get(metric)
            if base is None:
                continue
            if candidate - base > max(1e-6, RELATIVE_SLACK * base):
                regressions.append({
                    "seed": seed, "scene": scene, "phase": phase,
                    "metric": metric, "baseline": base, "candidate": candidate,
                })
        index[key] = row
    if len(index) != len(seeds) * len(PHASES):
        raise ValueError("Incomplete hybrid image report")
    base_mean = statistics.fmean(baseline_mae)
    candidate_mean = statistics.fmean(candidate_mae)
    gain = (base_mean - candidate_mean) / base_mean if base_mean > 0 else None
    passed = not regressions and changed > 0 and gain is not None and gain >= MIN_GAIN
    return {
        "threshold": threshold,
        "seed_count": len(seeds),
        "frame_count": len(index),
        "baseline_mean_mae": base_mean,
        "candidate_mean_mae": candidate_mean,
        "relative_mean_mae_gain": gain,
        "changed_frames": changed,
        "regression_count": len(regressions),
        "unique_regressed_frames": len({(x["seed"], x["phase"]) for x in regressions}),
        "regressions": regressions,
        "decision": "PASS_RESEARCH_ONLY" if passed else "KEEP_ANALYTIC",
        "model_sha256": hashlib.sha256(model_bytes).hexdigest(),
    }


def select_threshold(summaries: list[dict]) -> tuple[dict, bool]:
    if not summaries:
        raise ValueError("No confidence thresholds were evaluated")
    passing = [item for item in summaries if item["decision"] == "PASS_RESEARCH_ONLY"]
    if passing:
        return max(
            passing,
            key=lambda item: (
                item["relative_mean_mae_gain"],
                -item["regression_count"],
                -item["threshold"],
            ),
        ), True
    best = min(
        summaries,
        key=lambda item: (
            item["regression_count"],
            -item["relative_mean_mae_gain"],
            item["threshold"],
        ),
    )
    return best, False


def audit(model: dict) -> dict:
    validate(model)
    raw = binary_model(model)
    calibration_rows = evaluate_seedset(CALIBRATION_SEEDS, model, THRESHOLDS)
    calibration_summaries = [
        assess(calibration_rows[threshold], raw, threshold, CALIBRATION_SEEDS)
        for threshold in THRESHOLDS
    ]
    selected, calibration_passed = select_threshold(calibration_summaries)
    threshold = selected["threshold"]
    test_rows = evaluate_seedset(TEST_SEEDS, model, (threshold,))[threshold]
    test_summary = assess(test_rows, raw, threshold, TEST_SEEDS)
    passed = calibration_passed and test_summary["decision"] == "PASS_RESEARCH_ONLY"
    return {
        "summary": {
            "schema": 1,
            "candidate": "confidence-gated MFM1 motion with analytic SAD fallback",
            "baseline": "analytic SAD motion + analytic splat",
            "model_sha256": hashlib.sha256(raw).hexdigest(),
            "calibration_seed_range": [CALIBRATION_SEEDS[0], CALIBRATION_SEEDS[-1]],
            "test_seed_range": [TEST_SEEDS[0], TEST_SEEDS[-1]],
            "selected_confidence_threshold": threshold,
            "calibration_decision": selected["decision"] if calibration_passed else "NO_CALIBRATION_THRESHOLD_PASSED",
            "calibration_passed": calibration_passed,
            "test_decision": test_summary["decision"],
            "decision": "PASS_RESEARCH_ONLY" if passed else "KEEP_ANALYTIC",
            "scope": "synthetic CPU final-frame audit; confidence gate calibrated on disjoint procedural seeds; same analytic splat",
            "limitations": [
                "Confidence is a ranking heuristic, not a calibrated probability.",
                "Calibration and test use disjoint seeds but the same nine procedural scene families.",
                "No real game captures, GLES execution, physical Adreno/Mali, latency, energy or thermal measurement.",
                "A pass remains research-only and does not qualify a production backend.",
            ],
        },
        "calibration_summaries": calibration_summaries,
        "test_summary": test_summary,
        "results": test_rows,
    }


def self_test() -> None:
    rows = []
    for seed in TEST_SEEDS:
        for phase in PHASES:
            temporal = None if phase == PHASES[0] else 4.0
            rows.append({
                "seed": seed, "scene": "fixture", "phase": phase,
                "baseline": {"mae": 10.0, "edge_mae": 5.0, "temporal_delta_mae": temporal},
                "candidate": {"mae": 9.8, "edge_mae": 4.9,
                              "temporal_delta_mae": None if temporal is None else 3.9},
                "baseline_sha256": "a", "candidate_sha256": "b",
            })
    good = assess(rows, b"fixture", 0.25, TEST_SEEDS)
    assert good["decision"] == "PASS_RESEARCH_ONLY"
    bad = [dict(row) for row in rows]
    bad[-1] = dict(
        bad[-1],
        candidate={**bad[-1]["candidate"], "edge_mae": 6.0},
    )
    assert assess(bad, b"fixture", 0.25, TEST_SEEDS)["decision"] == "KEEP_ANALYTIC"
    noop = [dict(row, candidate_sha256="a") for row in rows]
    assert assess(noop, b"fixture", 0.25, TEST_SEEDS)["decision"] == "KEEP_ANALYTIC"
    no_gain = [
        dict(row, candidate={**row["candidate"], "mae": 10.0})
        for row in rows
    ]
    assert assess(no_gain, b"fixture", 0.25, TEST_SEEDS)["decision"] == "KEEP_ANALYTIC"
    selected, passed = select_threshold([
        {"threshold": 0.2, "decision": "KEEP_ANALYTIC",
         "relative_mean_mae_gain": 0.02, "regression_count": 1},
        {"threshold": 0.4, "decision": "PASS_RESEARCH_ONLY",
         "relative_mean_mae_gain": 0.03, "regression_count": 0},
    ])
    assert passed and selected["threshold"] == 0.4
    assert gate_field([(1, 2, 0.0)], [(0, 0, 0.0)], 0.0) == [(1, 2, 0.0)]
    assert gate_field([(1, 2, 0.0)], [(0, 0, 0.1)], 0.0) == [(0, 0, 0.1)]
    selected, passed = select_threshold([
        {"threshold": 0.2, "decision": "KEEP_ANALYTIC",
         "relative_mean_mae_gain": 0.02, "regression_count": 2},
        {"threshold": 0.4, "decision": "KEEP_ANALYTIC",
         "relative_mean_mae_gain": 0.01, "regression_count": 1},
    ])
    assert not passed and selected["threshold"] == 0.4
    try:
        assess(rows[:-1], b"fixture", 0.25, TEST_SEEDS)
    except ValueError:
        pass
    else:
        raise AssertionError("Incomplete hybrid image report accepted")
    print("MFM1_HYBRID_AUDIT: 7 calibration/admission fixtures passed", flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        self_test()
    if args.model is not None or args.out is not None:
        if args.model is None or args.out is None:
            parser.error("--model and --out must be supplied together")
        model = json.loads(args.model.read_text(encoding="utf-8"))
        report = audit(model)
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(
            json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8"
        )
        summary = report["summary"]
        print("MFM1_HYBRID_AUDIT", json.dumps({
            "decision": summary["decision"],
            "selected_confidence_threshold": summary["selected_confidence_threshold"],
            "calibration_decision": summary["calibration_decision"],
            "test_decision": summary["test_decision"],
            "relative_mean_mae_gain": report["test_summary"]["relative_mean_mae_gain"],
            "regressions": report["test_summary"]["regression_count"],
            "model_sha256": summary["model_sha256"],
        }, sort_keys=True), flush=True)
    elif not args.self_test:
        parser.error("Provide --model/--out or --self-test")
    return 0


if __name__ == "__main__":
    sys.exit(main())
