"""Offline full-frame RGB gather qualification; never a deployment approval."""
import hashlib
import json
from pathlib import Path
from statistics import mean

from export_gather_shader import RGB_SCHEMA, build_rgb
from train_gather_rgb import SEED, SPLITS, SCENES, ORIGINAL_SCENES, SAD_PROVENANCE, fg, scene, scene_name, rgba
from motionfg_benchmark import image_metrics, edge_mae
from motionfg_neural_strength import compare, MIN_GAIN, SLACK
from motionfg_rgb_temporal_aa import metrics

EVALUATION = range(SEED + 3000, SEED + 3010)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def decode(payload, w, h):
    if (not isinstance(payload, bytes) or len(payload) != 4*w*h
            or any(v != 255 for v in payload[3::4])):
        raise ValueError("Invalid opaque RGBA8 output")
    return tuple(tuple(payload[i:i+3]) for i in range(0, len(payload), 4))


def score(truth, output, previous_truth, previous_output, w, h):
    # Signal-domain per-channel checks avoid masking a single-channel
    # regression in a global RGB or luminance average.
    reference = tuple(tuple(fg.code(v) for v in pixel) for pixel in truth)
    rgb = metrics(truth, output, "sRGB", previous_truth, previous_output)
    result = {"linear_rgb_mae": rgb["linear_rgb_mae"],
              "linear_rgb_rmse": rgb["linear_rgb_rmse"],
              "linear_luma_mae": rgb["linear_luma_mae"],
              "temporal_linear": rgb["temporal_linear_delta_mae"]}
    errors = []
    for c, name in enumerate(("r", "g", "b")):
        a, b = bytes(p[c] for p in reference), bytes(p[c] for p in output)
        m = image_metrics(a, b)
        result[f"mae_{name}"] = m["mae"]
        result[f"edge_{name}"] = edge_mae(a, b, w, h)
        result[f"structural_loss_{name}"] = max(0., 1. - m["ssim_global"])
        errors.append(m["mae"])
    result["mae"] = mean(errors)
    return result


def qualify(root, baseline_source, compile_program, delete_program, render_pair, field_provenance=None):
    provenance=dict(SAD_PROVENANCE if field_provenance is None else field_provenance)
    root = Path(root)
    report = json.loads((root / "report.json").read_text(encoding="utf-8"))
    raw = (root / "model.json").read_bytes()
    candidate = (root / "candidate.frag").read_text(encoding="utf-8")
    expected = {key: [part.start, part.stop-1] for key, part in SPLITS.items()}
    if (report.get("schema") != RGB_SCHEMA or report.get("production_approved") is not False
            or report.get("field_provenance") != provenance
            or report.get("seeds") != expected or report.get("scenes") != list(SCENES)
            or digest(raw) != report.get("model_sha256")
            or digest(candidate.encode()) != report.get("candidate_shader_sha256")
            or build_rgb(raw, digest(raw)) != candidate):
        raise ValueError("Unmatched RGB training artifact")
    if any(s in part for part in SPLITS.values() for s in EVALUATION):
        raise ValueError("Evaluation overlaps an existing split")
    programs, comparisons, cases = {}, {}, []
    changed_pixels = 0
    try:
        programs["analytic"] = compile_program(baseline_source)
        programs["candidate"] = compile_program(candidate)
        for split, seeds in (("validation", SPLITS["validation"]), ("evaluation", EVALUATION)):
            rows = {mode: {} for mode in programs}
            split_changed = 0
            for seed in seeds:
                w, h = 40, 24
                truth_a, truth_b = scene(seed, w, h, 0.), scene(seed, w, h, 1.)
                a, b = rgba(truth_a), rgba(truth_b)
                previous = {mode: decode(a, w, h) for mode in programs}
                previous_truth = truth_a
                final = decode(b, w, h)
                for index, phase in enumerate(fg.PHASES):
                    truth = scene(seed, w, h, phase)
                    outputs = render_pair(programs, w, h, a, b, phase)
                    if set(outputs) != set(programs):
                        raise ValueError("Missing matched RGB output")
                    decoded = {mode: decode(payload, w, h) for mode, payload in outputs.items()}
                    changed = sum(p != q for p, q in zip(decoded["analytic"], decoded["candidate"]))
                    split_changed += changed
                    for mode, output in decoded.items():
                        record = score(truth, output, previous_truth, previous[mode], w, h)
                        if index == len(fg.PHASES)-1:
                            record["final_anchor"] = metrics(truth_b, final, "sRGB", truth, output)["temporal_linear_delta_mae"]
                        rows[mode][(seed, phase)] = record
                        cases.append({"split": split, "seed": seed,
                                      "scene": scene_name(seed), "phase": phase,
                                      "mode": mode, "metrics": record,
                                      "output_sha256": digest(outputs[mode]),
                                      "changed_pixels_vs_analytic": changed if mode == "candidate" else 0})
                        previous[mode] = output
                    previous_truth = truth
            if any(len(r) != len(seeds)*len(fg.PHASES) for r in rows.values()):
                raise ValueError("Incomplete RGB full-frame replay")
            result = compare(rows["analytic"], rows["candidate"])
            # Preserve the original eight scene families as a separate,
            # mandatory research comparison. Added textured fixtures cannot
            # conceal regressions or rescue insufficient original-scene gain.
            original = {mode:{key:value for key,value in data.items()
                        if scene_name(key[0]) in ORIGINAL_SCENES}
                        for mode,data in rows.items()}
            if any(len(data)!=8*len(fg.PHASES) for data in original.values()):
                raise ValueError("Missing original RGB comparison scenes")
            result["original_scenes"] = compare(original["analytic"],original["candidate"])
            result["changed_pixels"] = split_changed
            comparisons[split] = result
            changed_pixels += split_changed
    finally:
        for program in programs.values():
            delete_program(program)
    accepted = all(c["passed"] and c["original_scenes"]["passed"]
                   and c["changed_pixels"] > 0 for c in comparisons.values())
    selected = candidate if accepted else baseline_source
    result = {"scope": "offline synthetic RGB SDR; matched single-level GLES fields",
              "production_approved": False, "schema": RGB_SCHEMA,
              "field_provenance":provenance,
              "model_sha256": digest(raw), "candidate_shader_sha256": digest(candidate.encode()),
              "analytic_shader_sha256": digest(baseline_source.encode()),
              "selected_shader_sha256": digest(selected.encode()),
              "decision": "CANDIDATE_RESEARCH_ONLY" if accepted else "KEEP_ANALYTIC",
              "changed_pixels": changed_pixels,
              "policy": {"existing_research_min_gain": MIN_GAIN, "existing_research_relative_slack": SLACK,
                         "scope": "research only; additional RGB channel and linear temporal errors"},
              "validation_seeds": expected["validation"], "evaluation_seeds": [EVALUATION.start, EVALUATION.stop-1],
              "comparisons": comparisons, "cases": cases}
    selected_path, report_path = root / "full-frame-selected.frag", root / "full-frame-report.json"
    if selected_path.exists() or report_path.exists():
        raise ValueError("Existing RGB full-frame evidence; use a fresh directory")
    with selected_path.open("x", encoding="utf-8") as f:
        f.write(selected)
    with report_path.open("x", encoding="utf-8") as f:
        json.dump(result, f, indent=2, allow_nan=False)
        f.write("\n")
    print("GATHER_RGB_FULL_FRAME", json.dumps({"decision": result["decision"], "changed_pixels": changed_pixels,
          "validation_gain": comparisons["validation"]["gain"],
          "evaluation_gain": comparisons["evaluation"]["gain"]}, sort_keys=True), flush=True)
    return result
