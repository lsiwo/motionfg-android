"""Offline learning on observations emitted by the exact GLES gather shader.

The supplied motion/consistency textures still come from the tiled SAD
surrogate, not the live Android motion estimator. This is a separate
research checkpoint, not a production qualification or a runtime hook.
"""
import copy
import hashlib
import json
import math
import random

from export_gather_shader import build, pull, replace_once

fg = pull.fg
SEED = pull.SEED
SPLITS = {"train": range(SEED, SEED + 12),
          "validation": range(SEED + 1000, SEED + 1006),
          "test": range(SEED + 2000, SEED + 2009)}


def encode(model):
    return (json.dumps(model, sort_keys=True, separators=(",", ":"), allow_nan=False)
            + "\n").encode()


def observation_shader():
    # Use the exact same guard and feature expressions as the inference shader.
    # A nonzero fixture offset ensures the exporter retains its helper.
    raw = encode(dict(fg.init_model(), schema=pull.SCHEMA, offset=1.0))
    shader = build(raw, hashlib.sha256(raw).hexdigest())
    start = shader.index("const vec4 gatherWeights[57]")
    end = shader.index("float gatherNeuralWeight(", start)
    shader = shader[:start] + (
        "uniform int gatherObservationPlane;\nvec4 gatherObservation;\n"
    ) + shader[end:]
    start = shader.index("    float residual = gatherWeight(224);")
    end = shader.index("\n}", start)
    shader = shader[:start] + (
        "    gatherObservation = gatherObservationPlane == 0 ? a : "
        "(gatherObservationPlane == 1 ? b : c);\n    return prior;"
    ) + shader[end:]
    shader = replace_once(shader, "void main() {",
                          "void main() {\n    gatherObservation = vec4(-1.0);")
    # Keep original main's visibility and fallback branches. Replace final
    # output only after those branches have run. Negative lanes mark no sample.
    head, tail = shader.rsplit("}", 1)
    if tail.strip():
        raise ValueError("Unexpected shader ending")
    return head + "    reconstructedFrame = gatherObservation;\n}" + tail


def collect(draw_planes):
    result = {}
    seen = set()
    for split, seeds in SPLITS.items():
        rows = []
        if seen.intersection(seeds):
            raise ValueError("Overlapping observation splits")
        seen.update(seeds)
        for seed, name, pair, t, truth in pull.examples(seeds):
            a, b, w, h, gw, gh, f, r, ma, mb = pair
            planes = draw_planes(w, h, a, b, f, r, ma, mb, t)
            if len(planes) != 3 or any(len(v) != 4*w*h for v in planes):
                raise ValueError("Invalid GPU observation geometry")
            for i in range(w*h):
                x = tuple(v for plane in planes for v in plane[4*i:4*i+4])
                if all(v == -1.0 for v in x):
                    continue
                if any(not math.isfinite(v) or not 0 <= v <= 1 for v in x):
                    raise ValueError("Invalid GPU feature or inconsistent plane")
                left, right, prior = x[0], x[1], x[8]
                if not 0.000001 < prior < 0.999999 or abs(x[7]-t) > 1e-6:
                    raise ValueError("Invalid GPU feature identity")
                if abs(x[2]-abs(left-right)) > 1e-6:
                    raise ValueError("Invalid GPU feature disagreement")
                if abs(left-right) > 1e-4 and i % 3 == 0:
                    rows.append((left,right,prior,x,fg.LINEAR[truth[i]]))
        if not rows:
            raise ValueError("Empty GPU observation split: "+split)
        result[split] = rows
    return result


def metrics(model, rows):
    errors = []
    code_errors = []
    for left,right,prior,x,target in rows:
        weight = prior if model is None else fg.forward(model,x,prior)[1]
        value = left + (right-left)*weight
        errors.append((value-target)**2)
        code_errors.append(abs(fg.code(value)-fg.code(target)))
    return {"linear_mse":sum(errors)/len(errors),
            "code_mae":sum(code_errors)/len(code_errors)}


def train(draw_planes, shader, out, field_source="surrogate tiled CPU SAD motion/masks; synthetic SDR grayscale"):
    # Independent initialization; selection uses validation only. The test
    # split is evaluated once after checkpoint choice, never during fitting.
    rows = collect(draw_planes)
    model = dict(fg.init_model(), schema=pull.SCHEMA)
    best = copy.deepcopy(model)
    best_loss = metrics(None, rows["validation"])["linear_mse"]
    best_epoch = 0
    trace = []
    rng = random.Random(SEED)
    order = list(range(len(rows["train"])))
    for epoch in range(1, fg.EPOCHS+1):
        rng.shuffle(order)
        for i in order:
            fg.step(model, rows["train"][i], .08/(1+.15*(epoch-1)))
        pull.validate_model(model)
        v = metrics(model, rows["validation"])
        trace.append({"epoch":epoch,"validation":v})
        if v["linear_mse"] < best_loss:
            best_loss = v["linear_mse"]
            best, best_epoch = copy.deepcopy(model), epoch
    raw = encode(best)
    digest = hashlib.sha256(raw).hexdigest()
    candidate = build(raw, digest)
    report = {
        "scope":"GLES-reconstruction features; offline research only",
        "field_source":field_source,
        "production_approved":False,"model_sha256":digest,
        "observation_shader_sha256":hashlib.sha256(shader.encode()).hexdigest(),
        "candidate_shader_sha256":hashlib.sha256(candidate.encode()).hexdigest(),
        "selected_epoch":best_epoch,
        "seeds":{k:[v.start,v.stop-1] for k,v in SPLITS.items()},
        "row_counts":{k:len(v) for k,v in rows.items()},
        "trace":trace,
        "validation":{"analytic":metrics(None,rows["validation"]),
                      "candidate":metrics(best,rows["validation"])},
        "test":{"analytic":metrics(None,rows["test"]),
                "candidate":metrics(best,rows["test"])},
        "decision":"RESEARCH_ONLY_KEEP_RUNTIME_ANALYTIC"
    }
    out.mkdir(parents=True,exist_ok=False)
    (out/"model.json").write_bytes(raw)
    (out/"observation.frag").write_text(shader,encoding="utf-8")
    (out/"candidate.frag").write_text(candidate,encoding="utf-8")
    (out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("GATHER_OBSERVATION_TRAIN",json.dumps({
        "rows":report["row_counts"],"selected_epoch":best_epoch,
        "test":report["test"],"decision":report["decision"]},sort_keys=True),flush=True)
    return report
