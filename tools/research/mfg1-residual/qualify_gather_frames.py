"""Full-frame offline qualification of an already selected gather checkpoint.

Uses the existing research quality policy, real GLES-rendered output and
matched fields. Never selects a deployment model or changes release gates.
The new evaluation split is not used to fit weights or select epochs.
"""
import hashlib
import json
from pathlib import Path

from export_gather_shader import build, pull
from train_gather_observations import SPLITS
from motionfg_benchmark import image_metrics, edge_mae, temporal_pair_metrics
from motionfg_neural_strength import compare, MIN_GAIN, SLACK

fg = pull.fg
EVALUATION = range(pull.SEED+3000, pull.SEED+3009)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def qualify(root, baseline_source, compile_program, delete_program, render_pair):
    root = Path(root)
    training = json.loads((root/"report.json").read_text(encoding="utf-8"))
    raw = (root/"model.json").read_bytes()
    candidate = (root/"candidate.frag").read_text(encoding="utf-8")
    if (training.get("production_approved") is not False
            or digest(raw) != training["model_sha256"]
            or digest(candidate.encode()) != training["candidate_shader_sha256"]
            or build(raw, training["model_sha256"]) != candidate):
        raise ValueError("Unmatched renderer-field checkpoint or shader")
    expected = {k:[v.start,v.stop-1] for k,v in SPLITS.items()}
    if training["seeds"] != expected:
        raise ValueError("Unmatched training splits")
    if any(s in part for s in EVALUATION for part in SPLITS.values()):
        raise ValueError("Evaluation overlaps training or validation")
    programs = {}
    rows = {}
    cases = []
    changed_pixels = 0
    try:
        programs["analytic"] = compile_program(baseline_source)
        programs["candidate"] = compile_program(candidate)
        for split,seeds in (("validation",SPLITS["validation"]),("evaluation",EVALUATION)):
            values = {mode:{} for mode in programs}
            for seed in seeds:
                # Match training geometry. The evaluation uses entirely new
                # procedural seeds, not real-game footage.
                w,h = 40,24
                scene,frames = fg.dataset(seed,w,h)
                a,b = frames[0],frames[-1]
                previous = {mode:a for mode in programs}
                previous_truth = a
                for index,(phase,truth) in enumerate(zip(fg.PHASES,frames[1:-1])):
                    # Both candidates receive identical endpoint textures,
                    # identical motion/consistency fields and phase.
                    outputs = render_pair(programs,w,h,a,b,phase)
                    if set(outputs) != set(programs):
                        raise ValueError("Missing paired GLES output")
                    decoded = {}
                    for mode,rgba in outputs.items():
                        if (not isinstance(rgba,bytes) or len(rgba)!=4*w*h
                                or rgba[0::4]!=rgba[1::4] or rgba[0::4]!=rgba[2::4]
                                or any(v!=255 for v in rgba[3::4])):
                            raise ValueError("Invalid grayscale RGBA8 output")
                        decoded[mode] = rgba[0::4]
                    changed = sum(a!=b for a,b in zip(decoded["analytic"],decoded["candidate"]))
                    changed_pixels += changed
                    for mode,output in decoded.items():
                        m = image_metrics(truth,output)
                        record = {"mae":m["mae"],"rmse":m["rmse"],
                                  "structural_loss":max(0.,1.-m["ssim_global"]),
                                  "edge":edge_mae(truth,output,w,h),
                                  "temporal":temporal_pair_metrics(previous_truth,truth,
                                        previous[mode],output)["temporal_delta_mae"]}
                        if index==len(fg.PHASES)-1:
                            record["final_anchor"] = temporal_pair_metrics(
                                truth,b,output,b)["temporal_delta_mae"]
                        values[mode][(seed,phase)] = record
                        cases.append({"split":split,"seed":seed,"scene":scene,
                                      "phase":phase,"mode":mode,"output_sha256":digest(output),
                                      "metrics":record,"changed_pixels_vs_analytic":changed if mode=="candidate" else 0})
                        previous[mode] = output
                    previous_truth = truth
            if any(len(v)!=len(seeds)*len(fg.PHASES) for v in values.values()):
                raise ValueError("Incomplete full-frame comparison")
            rows[split] = compare(values["analytic"],values["candidate"])
    finally:
        for p in programs.values():
            delete_program(p)
    # This decision only identifies a further research candidate. No test
    # tuning or production promotion; failing either comparison retains baseline.
    accepted = bool(changed_pixels and all(r["passed"] for r in rows.values()))
    selected = candidate if accepted else baseline_source
    decision = "CANDIDATE_RESEARCH_ONLY" if accepted else "KEEP_ANALYTIC"
    result = {
        "scope":"matched renderer-field grayscale synthetic full-frame GLES replay",
        "production_approved":False,"field_source":training["field_source"],
        "model_sha256":training["model_sha256"],
        "candidate_shader_sha256":digest(candidate.encode()),
        "analytic_shader_sha256":digest(baseline_source.encode()),
        "selected_shader_sha256":digest(selected.encode()),
        "decision":decision,"changed_pixels":changed_pixels,
        "policy":{"existing_research_min_gain":MIN_GAIN,
                  "existing_research_relative_slack":SLACK,
                  "additional_error_metrics":["rmse","structural_loss"]},
        "validation_seeds":expected["validation"],
        "evaluation_seeds":[EVALUATION.start,EVALUATION.stop-1],
        "comparisons":rows,"cases":cases
    }
    # Exclusive files, isolated artifact; do not overwrite runtime assets.
    with (root/"full-frame-selected.frag").open("x",encoding="utf-8") as f:
        f.write(selected)
    with (root/"full-frame-report.json").open("x",encoding="utf-8") as f:
        json.dump(result,f,indent=2,allow_nan=False)
        f.write("\n")
    print("GATHER_FULL_FRAME",json.dumps({
        "decision":decision,"changed_pixels":changed_pixels,
        "validation_gain":rows["validation"]["gain"],
        "evaluation_gain":rows["evaluation"]["gain"],
        "validation_regressions":len(rows["validation"]["regressions"]),
        "evaluation_regressions":len(rows["evaluation"]["regressions"])
    },sort_keys=True),flush=True)
    return result
