"""Independent RGB-supervised gather fusion, offline renderer-field research.

Train one shared blend weight using linear RGB loss, with a distinct model
schema and maximum channel disagreement feature. No grayscale weight reuse.
Uses only existing deterministic procedural scenes, not actual game data.
"""
import copy
import hashlib
import json
import math
import random

from export_gather_shader import RGB_SCHEMA, build_rgb, pull, replace_once
from train_gather_observations import encode
import motionfg_rgb_coverage as coverage
import motionfg_rgb_effects_scene as effects

fg = pull.fg
SEED = 271301
SCENES = coverage.SCENES + effects.SCENES
SPLITS = {"train":range(SEED, SEED+16),
          "validation":range(SEED+1000, SEED+1008),
          "test":range(SEED+2000, SEED+2008)}


def observation_shader():
    raw = encode(dict(fg.init_model(),schema=RGB_SCHEMA,offset=1.0))
    shader = build_rgb(raw,hashlib.sha256(raw).hexdigest())
    start = shader.index("const vec4 gatherWeights[57]")
    end = shader.index("float gatherNeuralWeight(",start)
    shader = shader[:start] + (
        "uniform int gatherObservationPlane;\nvec4 gatherObservation;\n"
    ) + shader[end:]
    start = shader.index("    float residual = gatherWeight(224);")
    end = shader.index("\n}",start)
    shader = shader[:start] + """    if (gatherObservationPlane == 0) gatherObservation = a;
    else if (gatherObservationPlane == 1) gatherObservation = b;
    else if (gatherObservationPlane == 2) gatherObservation = c;
    else if (gatherObservationPlane == 3)
        gatherObservation = vec4(clamp(workingColor(colorA),0.0,1.0),1.0);
    else gatherObservation = vec4(clamp(workingColor(colorB),0.0,1.0),1.0);
    return prior;""" + shader[end:]
    shader = replace_once(shader,"void main() {",
        "void main() {\n    gatherObservation = vec4(-1.0);")
    head,tail = shader.rsplit("}",1)
    if tail.strip():raise ValueError("Unexpected shader ending")
    return head + "    reconstructedFrame = gatherObservation;\n}" + tail


def scene(seed,w,h,t):
    name = SCENES[(seed-SEED)%len(SCENES)]
    if name in coverage.SCENES:
        return coverage.scene(name,w,h,seed,t,"sRGB")
    return effects.scene(name,w,h,seed,t,"sRGB")[0]


def rgba(values):
    return bytes(c for p in values for c in (*[fg.code(v) for v in p],255))


def collect(draw_planes):
    rows = {}
    seen = set()
    w,h=40,24
    for split,seeds in SPLITS.items():
        if seen.intersection(seeds):raise ValueError("Overlapping RGB splits")
        seen.update(seeds)
        data = []
        for seed in seeds:
            a,b = rgba(scene(seed,w,h,0.)),rgba(scene(seed,w,h,1.))
            for t in fg.PHASES:
                truth = scene(seed,w,h,t)
                planes = draw_planes(w,h,a,b,t)
                if len(planes)!=5 or any(len(p)!=4*w*h for p in planes):
                    raise ValueError("Invalid RGB observation geometry")
                for i in range(w*h):
                    x = tuple(v for plane in planes[:3] for v in plane[4*i:4*i+4])
                    ca,cb = (tuple(p[4*i:4*i+4]) for p in planes[3:])
                    if all(v==-1. for v in (*x,*ca,*cb)):
                        continue
                    if any(not math.isfinite(v) or not 0<=v<=1 for v in (*x,*ca,*cb)):
                        raise ValueError("Invalid RGB observation")
                    if ca[3]!=1. or cb[3]!=1. or abs(x[7]-t)>1e-6 or not 1e-6<x[8]<1-1e-6:
                        raise ValueError("Inconsistent RGB observation identity")
                    left,right=ca[:3],cb[:3]
                    diff=max(abs(u-v) for u,v in zip(left,right))
                    if abs(x[2]-diff)>2e-6:raise ValueError("RGB feature mismatch")
                    if diff>1e-4 and i%3==0:
                        data.append((left,right,x[8],x,truth[i]))
        if not data:raise ValueError("Empty RGB split: "+split)
        rows[split]=data
    return rows


def step(model,row,rate):
    # Joint gradient for the mean squared linear RGB reconstruction error.
    # A single scalar probability blends all three channels.
    a,b,prior,x,truth=row
    hidden,p=fg.forward(model,x,prior)
    gradient=sum((u+(v-u)*p-y)*(v-u) for u,v,y in zip(a,b,truth))/3
    g=gradient*p*(1-p)
    hidden_grad=[g*weight*(1-value*value) for weight,value in zip(model["head"],hidden)]
    for j,d in enumerate(hidden_grad):
        for k,v in enumerate(x):
            model["hidden"][j][k]-=rate*d*v
        model["bias"][j]-=rate*d
    for j,v in enumerate(hidden):model["head"][j]-=rate*g*v
    model["offset"]-=rate*g


def metrics(model,rows):
    squared=absolute=0.
    for a,b,prior,x,target in rows:
        p=prior if model is None else fg.forward(model,x,prior)[1]
        for u,v,y in zip(a,b,target):
            predicted=u+(v-u)*p
            squared+=(predicted-y)**2
            absolute+=abs(fg.code(predicted)-fg.code(y))
    n=3*len(rows)
    return {"linear_rgb_mse":squared/n,"rgb_code_mae":absolute/n}


def train(draw_planes, shader, out):
    rows=collect(draw_planes)
    model=dict(fg.init_model(),schema=RGB_SCHEMA)
    best=copy.deepcopy(model)
    best_loss=metrics(None,rows["validation"])["linear_rgb_mse"]
    best_epoch=0
    trace=[]
    rng=random.Random(SEED)
    order=list(range(len(rows["train"])))
    for epoch in range(1,fg.EPOCHS+1):
        rng.shuffle(order)
        for i in order:step(model,rows["train"][i],.08/(1+.15*(epoch-1)))
        fg.validate_model(dict(model,schema=fg.SCHEMA))
        v=metrics(model,rows["validation"])
        trace.append({"epoch":epoch,"validation":v})
        if v["linear_rgb_mse"]<best_loss:
            best_loss=v["linear_rgb_mse"]
            best,best_epoch=copy.deepcopy(model),epoch
    raw=encode(best)
    digest=hashlib.sha256(raw).hexdigest()
    candidate=build_rgb(raw,digest)
    report={
        "scope":"synthetic SDR RGB, exact pinned single-level GLES motion/mask and gather features",
        "schema":RGB_SCHEMA,"production_approved":False,
        "model_sha256":digest,"candidate_shader_sha256":hashlib.sha256(candidate.encode()).hexdigest(),
        "observation_shader_sha256":hashlib.sha256(shader.encode()).hexdigest(),
        "selected_epoch":best_epoch,"seeds":{k:[v.start,v.stop-1] for k,v in SPLITS.items()},
        "scenes":list(SCENES),"row_counts":{k:len(v) for k,v in rows.items()},
        "trace":trace,"validation":{"analytic":metrics(None,rows["validation"]),"candidate":metrics(best,rows["validation"])},
        "test":{"analytic":metrics(None,rows["test"]),"candidate":metrics(best,rows["test"])},
        "decision":"RESEARCH_ONLY_KEEP_RUNTIME_ANALYTIC"
    }
    out.mkdir(parents=True,exist_ok=False)
    (out/"model.json").write_bytes(raw)
    (out/"observation.frag").write_text(shader,encoding="utf-8")
    (out/"candidate.frag").write_text(candidate,encoding="utf-8")
    (out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("GATHER_RGB_TRAIN",json.dumps({"rows":report["row_counts"],"selected_epoch":best_epoch,
        "test":report["test"],"decision":report["decision"]},sort_keys=True),flush=True)
    return report
