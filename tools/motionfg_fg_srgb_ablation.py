#!/usr/bin/env python3
"""Transfer-function-controlled FG reconstruction ablation.

The existing grayscale golden set is explicitly linear_synthetic. This
parallel experiment converts the already-rendered linear-light source and
reference images to IEC 61966-2-1 sRGB before running the same eight
reconstruction variants. It is an offline CPU diagnostic, not GLES parity or
production admission.
"""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
from statistics import mean

MODES = tuple(format(i, "03b") for i in range(8))
FACTORS = ("linear_warp", "phase_weights", "confidence_policy")


def decode_srgb(code: int) -> float:
    value = code / 255.0
    return value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4


def encode_srgb(linear: float) -> int:
    if not math.isfinite(linear) or linear < 0.0 or linear > 1.0:
        raise ValueError("Linear-light sample must be finite and in [0, 1]")
    encoded = 12.92 * linear if linear <= 0.0031308 else 1.055 * linear ** (1.0 / 2.4) - 0.055
    return max(0, min(255, int(math.floor(encoded * 255.0 + 0.5))))


def encode_linear_gray_dataset(root: Path, manifest: dict) -> None:
    """Encode all linear_synthetic PGM records to sRGB and refresh their hashes."""
    from motionfg_benchmark import read_pgm, safe_path, sha256_file, write_pgm

    records = []
    for sequence in manifest["sequences"]:
        records.extend((sequence["source_a"], sequence["source_b"]))
        records.extend(phase["reference"] for phase in sequence.get("phases", []))

    paths = [record["path"] for record in records]
    if len(set(paths)) != len(paths):
        raise ValueError("Dataset contains duplicate image records")
    for record in records:
        relative = record["path"]
        path = safe_path(root, relative)
        width, height, pixels = read_pgm(path)
        encoded = bytes(encode_srgb(value / 255.0) for value in pixels)
        write_pgm(path, width, height, encoded)
        record["sha256"] = sha256_file(path)

    manifest["source_transfer_function"] = "linear_synthetic"
    manifest["transfer_function"] = "IEC 61966-2-1 sRGB"
    manifest["encoding_note"] = (
        "Each complete synthetic linear-light frame was encoded after scene "
        "composition; source and reference frames use the same transfer function."
    )
    (root / "manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )


def run(out: Path) -> dict:
    from motionfg_benchmark import (
        generate_dataset, load_and_verify_dataset, render_cpu_reference, evaluate_dataset,
    )

    if out.exists() and (not out.is_dir() or any(out.iterdir())):
        raise ValueError("Output directory must be empty: " + str(out))
    out.mkdir(parents=True, exist_ok=True)
    dataset = out / "dataset"
    manifest = generate_dataset(dataset, 96, 64)
    if manifest.get("transfer_function") != "linear_synthetic":
        raise AssertionError("Unexpected source benchmark transfer function")
    encode_linear_gray_dataset(dataset, manifest)
    verified = load_and_verify_dataset(dataset)
    if verified.get("transfer_function") != "IEC 61966-2-1 sRGB":
        raise AssertionError("Encoded benchmark transfer function was not retained")

    rows = []
    reports = {}
    reference_hashes = None
    motion_diagnostics = None
    for bits in MODES:
        mode = "edge-ablation-" + bits
        candidate = out / mode
        count = render_cpu_reference(
            dataset, candidate, 8, 3, 32, "none", mode, "correlation"
        )
        report = evaluate_dataset(dataset, candidate, out / (mode + ".json"))
        if count != 45 or report["aggregate"]["image_count"] != 45:
            raise AssertionError("Unexpected sRGB comparison count")

        hashes = [
            (item["sequence_id"], item["phase"], item["reference_sha256"])
            for item in report["results"]
        ]
        diagnostics = report["candidate_metadata"]["flow_diagnostics"]
        if reference_hashes is None:
            reference_hashes = hashes
            motion_diagnostics = diagnostics
        elif hashes != reference_hashes or diagnostics != motion_diagnostics:
            raise AssertionError("Ablation changed source/reference/flow inputs")

        reports[bits] = report
        row = {
            "bits": bits,
            "factors": dict(zip(FACTORS, (bool(int(value)) for value in bits))),
            "aggregate": report["aggregate"],
            "temporal": report["temporal_aggregate"],
            "per_scene": report["per_scene"],
        }
        rows.append(row)
        print("FG_SRGB_ABLATION", json.dumps(row, sort_keys=True, allow_nan=False), flush=True)

    effects = {}
    for position, name in enumerate(FACTORS):
        pairs = []
        for bits in MODES:
            if bits[position] != "0":
                continue
            other = bits[:position] + "1" + bits[position + 1:]
            pairs.append({
                "off": bits,
                "on": other,
                "mae_delta": (
                    reports[other]["aggregate"]["mae_mean"]
                    - reports[bits]["aggregate"]["mae_mean"]
                ),
                "edge_mae_delta": (
                    reports[other]["aggregate"]["edge_mae_mean"]
                    - reports[bits]["aggregate"]["edge_mae_mean"]
                ),
            })
        effects[name] = {
            "mean_mae_delta": mean(item["mae_delta"] for item in pairs),
            "mean_edge_mae_delta": mean(item["edge_mae_delta"] for item in pairs),
            "pairs": pairs,
        }

    result = {
        "schema": 1,
        "scope": "offline CPU; 96x64 synthetic grayscale; sRGB-encoded source and references",
        "production_approved": False,
        "decision": "DIAGNOSTIC_ONLY_NO_RUNTIME_PROMOTION",
        "input_transfer_function": "IEC 61966-2-1 sRGB",
        "source_transfer_function": "linear_synthetic",
        "comparison_count": 360,
        "same_inputs_across_variants": True,
        "effects": effects,
        "variants": rows,
        "limitations": [
            "The scene generator is synthetic and grayscale.",
            "This is a CPU reference approximation, not actual GLES shader parity.",
            "No real game captures, RGB/HDR device path, latency, energy or thermal data are measured.",
            "The experiment does not authorize a runtime or production change.",
        ],
    }
    (out / "summary.json").write_text(
        json.dumps(result, indent=2, allow_nan=False) + "\n", encoding="utf-8"
    )
    print("FG_SRGB_ABLATION_EFFECTS", json.dumps(effects, sort_keys=True), flush=True)
    return result


def self_test() -> None:
    assert encode_srgb(0.0) == 0
    assert encode_srgb(1.0) == 255
    assert encode_srgb(128 / 255.0) == 188
    assert encode_srgb(0.0031308) == 10
    assert decode_srgb(188) > decode_srgb(187)
    assert abs(decode_srgb(188) - 128 / 255.0) < 0.002
    encoded = [encode_srgb(i / 255.0) for i in range(256)]
    assert encoded[0] == 0 and encoded[-1] == 255
    assert all(a <= b for a, b in zip(encoded, encoded[1:]))
    try:
        encode_srgb(float("nan"))
    except ValueError:
        pass
    else:
        raise AssertionError("Non-finite linear input accepted")
    print("FG_SRGB_ABLATION: 8 transfer-function fixtures passed", flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        self_test()
    if args.out is not None:
        run(args.out)
    elif not args.self_test:
        parser.error("Provide --out or --self-test")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
