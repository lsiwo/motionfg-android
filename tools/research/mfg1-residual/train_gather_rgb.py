"""Independent RGB-supervised gather fusion, offline renderer-field research.

Train one shared blend weight using linear RGB loss, with a distinct model
schema and maximum channel disagreement feature. No grayscale weight reuse.
Uses deterministic procedural scenes, including explicit textured motion
fixtures, not actual game data.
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
ORIGINAL_SCENES = coverage.SCENES + effects.SCENES
TEXTURED_SCENES = ("textured_translation_rgb", "textured_diagonal_rgb")
SCENES = ORIGINAL_SCENES + TEXTURED_SCENES
# Preserve every original seed and its scene identity. The added seeds
# exercise textured support within the existing tile8/range4 SAD domain.
SPLITS = {"train":range(SEED, SEED+20),
          "validation":range(SEED+1000, SEED+1010),
          "test":range(SEED+2000, SEED+2010)}


def scene_name(seed):
    group, offset = divmod(seed-SEED,1000)
    if group not in (0,1,2,3) or offset >= (20 if group==0 else 10):
        raise ValueError("Invalid RGB scene seed")
    original_count = 16 if group==0 else 8
    if offset < original_count:
        return ORIGINAL_SCENES[(seed-SEED)%len(ORIGINAL_SCENES)]
    return TEXTURED_SCENES[(offset-original_count)%len(TEXTURED_SCENES)]


def textured_scene(name,w,h,seed,t):
    # Independent deterministic continuous scene. Integer endpoint translation
    # supplies reliable texture correspondence; intermediate truth uses the
    # same bilinear source sampler. Small time-varying tint produces an
    # actual RGB fusion target rather than two exactly identical warps.
    if name not in TEXTURED_SCENES or not 0<=t<=1:
        raise ValueError("Invalid textured RGB scene")
    rng=random.Random(seed)
    pad=5
    stride=w+2*pad+2
    height=h+2*pad+2
    grid=[]
    for _ in range(stride*height):
        value=rng.uniform(.12,.78)
        grid.append(tuple(max(.03,min(.94,value+rng.uniform(-.10,.10)))
                          for _ in range(3)))
    dx=2. if seed%2==0 else -2.
    dy=1. if name=="textured_diagonal_rgb" else 0.
    tint=(.014,-.008,.012)
    output=[]
    for y in range(h):
        for x in range(w):
            u,v=x+pad-t*dx,y+pad-t*dy
            ix,iy=math.floor(u),math.floor(v)
            fx,fy=u-ix,v-iy
            p00,p10=grid[iy*stride+ix],grid[iy*stride+ix+1]
            p01,p11=grid[(iy+1)*stride+ix],grid[(iy+1)*stride+ix+1]
            output.append(tuple(max(0.,min(1.,
                (1-fy)*((1-fx)*p00[c]+fx*p10[c])
                +fy*((1-fx)*p01[c]+fx*p11[c])+t*tint[c])) for c in range(3)))
    return tuple(output)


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
    name = scene_name(seed)
    if name in TEXTURED_SCENES:
        return textured_scene(name,w,h,seed,t)
    if name in coverage.SCENES:
        return coverage.scene(name,w,h,seed,t,"sRGB")
    return effects.scene(name,w,h,seed,t,"sRGB")[0]


def rgba(values):
    return bytes(c for p in values for c in (*[fg.code(v) for v in p],255))


def collect(draw_planes, allow_empty_research=False):
    rows = {}
    admission = {}
    seen = set()
    w,h=40,24
    for split,seeds in SPLITS.items():
        if seen.intersection(seeds):raise ValueError("Overlapping RGB splits")
        seen.update(seeds)
        data = []
        counts = {}
        for seed in seeds:
            name=scene_name(seed)
            counts.setdefault(name,{"pixels":0,"admitted":0,"sampled":0})
            stats=counts[name]
            a,b = rgba(scene(seed,w,h,0.)),rgba(scene(seed,w,h,1.))
            for t in fg.PHASES:
                truth = scene(seed,w,h,t)
                planes = draw_planes(w,h,a,b,t)
                if len(planes)!=5 or any(len(p)!=4*w*h for p in planes):
                    raise ValueError("Invalid RGB observation geometry")
                stats["pixels"]+=w*h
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
                    stats["admitted"]+=1
                    if diff>1e-4 and i%3==0:
                        data.append((left,right,x[8],x,truth[i]))
                        stats["sampled"]+=1
        admission[split]=counts
        print("GATHER_RGB_ADMISSION",json.dumps({"split":split,"scenes":counts},
              sort_keys=True),flush=True)
        if not data and not allow_empty_research:raise ValueError("Empty RGB split: "+split)
        rows[split]=data
    return rows,admission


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


SAD_PROVENANCE={"field_source":"pinned luma SAD; single-level matchingMode0"}


def train(draw_planes, shader, out, field_provenance=None, allow_empty_research=False):
    provenance=dict(SAD_PROVENANCE if field_provenance is None else field_provenance)
    rows,admission=collect(draw_planes,allow_empty_research)
    # This optional additional experiment may demonstrate that no model
    # can be trained. Preserve that evidence, never manufacture a checkpoint.
    if any(not part for part in rows.values()):
        if not allow_empty_research:
            raise ValueError("Incomplete RGB training splits")
        report={"schema":RGB_SCHEMA,"production_approved":False,
            "decision":"NO_ELIGIBLE_ROWS","field_provenance":provenance,
            "admission":admission,"row_counts":{k:len(v) for k,v in rows.items()}}
        out.mkdir(parents=True,exist_ok=False)
        (out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        print("GATHER_RGB_NO_ELIGIBLE_ROWS",json.dumps(report,sort_keys=True),flush=True)
        return report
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
        "field_provenance":provenance,
        "model_sha256":digest,"candidate_shader_sha256":hashlib.sha256(candidate.encode()).hexdigest(),
        "observation_shader_sha256":hashlib.sha256(shader.encode()).hexdigest(),
        "selected_epoch":best_epoch,"seeds":{k:[v.start,v.stop-1] for k,v in SPLITS.items()},
        "scenes":list(SCENES),"row_counts":{k:len(v) for k,v in rows.items()},
        "admission":admission,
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
        "test":report["test"],"field_provenance":provenance,"decision":report["decision"]},sort_keys=True),flush=True)
    return report
