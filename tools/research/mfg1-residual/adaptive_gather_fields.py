"""Pair-stable adaptive RGB motion selection, offline research only.

Selection uses endpoint pixels and already computed motion/consistency
fields. No intermediate truth, scene labels or evaluation scores are inputs.
Select an entire bidirectional pair; never mix independently chosen masks.
"""
import math
import json
from pathlib import Path
from statistics import mean

from train_gather_rgb import SPLITS, ORIGINAL_SCENES, fg, scene, scene_name, rgba
from qualify_gather_rgb import EVALUATION, decode, score, digest
from motionfg_rgb_temporal_aa import metrics
from motionfg_neural_strength import compare
from motionfg_rgb_boundary_guard import MIN_GAIN as COST_GAIN

TILE=8
RANGE=4
MIN_CONFIDENCE=.22


def validate(fields,n):
    if len(fields)!=4 or any(len(x)!=n for x in fields):
        raise ValueError("Invalid field geometry")
    for direction in fields[:2]:
        if any(len(v)!=3 or not all(math.isfinite(x) for x in v)
               or abs(v[0])>RANGE or abs(v[1])>RANGE or not 0<=v[2]<=1
               for v in direction):
            raise ValueError("Invalid motion sample")
    if any(not math.isfinite(x) or not 0<=x<=1 for m in fields[2:] for x in m):
        raise ValueError("Invalid consistency sample")


def patch_cost(a,b,w,h,x,y,vector):
    # All taps must exist in both endpoints. No clamped border evidence.
    dx,dy=vector[:2]
    total=0.
    for oy in (-1,0,1):
        for ox in (-1,0,1):
            px,py=x+ox,y+oy
            u,v=px+dx,py+dy
            if not (0<=px<w and 0<=py<h and 0<=u<=w-1 and 0<=v<=h-1):
                return None
            ix,iy=math.floor(u),math.floor(v)
            jx,jy=min(ix+1,w-1),min(iy+1,h-1)
            fx,fy=u-ix,v-iy
            for c in range(3):
                p=fg.LINEAR[a[4*(py*w+px)+c]]
                q00=fg.LINEAR[b[4*(iy*w+ix)+c]]
                q10=fg.LINEAR[b[4*(iy*w+jx)+c]]
                q01=fg.LINEAR[b[4*(jy*w+ix)+c]]
                q11=fg.LINEAR[b[4*(jy*w+jx)+c]]
                q=(1-fy)*((1-fx)*q00+fx*q10)+fy*((1-fx)*q01+fx*q11)
                total+=abs(p-q)
    return total/27


def select(a,b,w,h,sad,learned):
    if (type(w) is not int or type(h) is not int or min(w,h)<1 or w*h>4096
            or any(not isinstance(p,bytes) or len(p)!=4*w*h
                   or any(v!=255 for v in p[3::4]) for p in (a,b))):
        raise ValueError("Invalid opaque SDR endpoints")
    gw,gh=(w+TILE-1)//TILE,(h+TILE-1)//TILE
    n=gw*gh
    validate(sad,n)
    validate(learned,n)
    evidence=[]
    for d,(left,right) in enumerate(((a,b),(b,a))):
        old,new=sad[d],learned[d]
        old_mask,new_mask=sad[d+2],learned[d+2]
        baseline_support=sum(v[2]>=MIN_CONFIDENCE and m>0 for v,m in zip(old,old_mask))
        candidate_support=sum(v[2]>=MIN_CONFIDENCE and m>0 for v,m in zip(new,new_mask))
        before,after=[],[]
        for i,(v,u) in enumerate(zip(old,new)):
            if u[2]<MIN_CONFIDENCE or new_mask[i]<=0:
                continue
            y,x=divmod(i,gw)
            x,y=min(x*TILE+TILE//2,w-1),min(y*TILE+TILE//2,h-1)
            c0=patch_cost(left,right,w,h,x,y,v)
            c1=patch_cost(left,right,w,h,x,y,u)
            if c0 is not None and c1 is not None:
                before.append(c0)
                after.append(c1)
        # Reuse the existing 10% boundary-guard improvement threshold.
        # Minimum support is a fixed conservative research design choice,
        # not tuned on held-out output or a release criterion.
        eligible=(len(before)>=max(1,(n+3)//4)
                  and candidate_support>=baseline_support
                  and sum(before)>0 and sum(after)<=sum(before)*(1-COST_GAIN))
        evidence.append({"direction":d,"common_patches":len(before),
                         "sad_support":baseline_support,"learned_support":candidate_support,
                         "sad_cost":mean(before) if before else None,
                         "learned_cost":mean(after) if after else None,
                         "eligible":eligible})
    use_learned=all(v["eligible"] for v in evidence)
    return (learned if use_learned else sad),{"selected":"MFM1" if use_learned else "SAD",
            "directions":evidence}


def qualify(out, render, sad_report, candidate_name="MFM1",
            candidate_scope="pair-stable adaptive field selection",candidate_policy=None):
    """Reuse exact same-run SAD frame metrics, render one adaptive pair.

    render receives only endpoint bytes and phase list, returns one pair
    decision and all three rendered phases. Ground truth stays here.
    """
    baseline={(r["split"],r["seed"],r["phase"]):r["metrics"]
              for r in sad_report["cases"] if r["mode"]=="analytic"}
    expected={(split,seed,t) for split,seeds in (("validation",SPLITS["validation"]),
              ("evaluation",EVALUATION)) for seed in seeds for t in fg.PHASES}
    if set(baseline)!=expected:
        raise ValueError("Incomplete same-run SAD evidence")
    cases=[]
    comparisons={}
    decisions=[]
    for split,seeds in (("validation",SPLITS["validation"]),("evaluation",EVALUATION)):
        rows={}
        for seed in seeds:
            w,h=40,24
            first,last=scene(seed,w,h,0.),scene(seed,w,h,1.)
            a,b=rgba(first),rgba(last)
            selection,outputs=render(w,h,a,b,fg.PHASES)
            if len(outputs)!=len(fg.PHASES):
                raise ValueError("Incomplete adaptive sequence")
            decisions.append({"split":split,"seed":seed,"scene":scene_name(seed),**selection})
            previous_truth,previous=first,decode(a,w,h)
            for i,(t,payload) in enumerate(zip(fg.PHASES,outputs)):
                truth=scene(seed,w,h,t)
                output=decode(payload,w,h)
                record=score(truth,output,previous_truth,previous,w,h)
                if i==len(fg.PHASES)-1:
                    record["final_anchor"]=metrics(last,decode(b,w,h),"sRGB",truth,output)["temporal_linear_delta_mae"]
                rows[(seed,t)]=record
                cases.append({"split":split,"seed":seed,"phase":t,
                              "output_sha256":digest(payload),"metrics":record})
                previous_truth,previous=truth,output
        base={(seed,t):baseline[(split,seed,t)] for seed,t in rows}
        result=compare(base,rows)
        original={key for key in rows if scene_name(key[0]) in ORIGINAL_SCENES}
        if len(original)!=8*len(fg.PHASES):raise ValueError("Missing original scenes")
        result["original_scenes"]=compare({k:base[k] for k in original},{k:rows[k] for k in original})
        comparisons[split]=result
    accepted=all(r["passed"] and r["original_scenes"]["passed"] for r in comparisons.values())
    policy={"cost_gain":COST_GAIN,"minimum_common_patch_fraction":.25,
            "minimum_confidence":MIN_CONFIDENCE} if candidate_policy is None else dict(candidate_policy)
    result={"scope":"offline synthetic SDR; "+candidate_scope,
            "production_approved":False,"policy":policy,"candidate_name":candidate_name,
            "decision":"CANDIDATE_RESEARCH_ONLY" if accepted else "KEEP_SAD",
            "comparisons":comparisons,"pair_decisions":decisions,"cases":cases,
            "sad_analytic_shader_sha256":sad_report["analytic_shader_sha256"]}
    out=Path(out)
    out.mkdir(parents=True,exist_ok=False)
    (out/"report.json").write_text(json.dumps(result,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    summary={"decision":result["decision"],"pairs":len(decisions),
        "evaluation_gain":comparisons["evaluation"]["gain"]}
    if candidate_name=="MFM1":
        summary["learned_pairs"]=sum(d["selected"]=="MFM1" for d in decisions)
        marker="GATHER_RGB_ADAPTIVE"
    else:
        summary["candidate_pairs"]=sum(d["selected"]==candidate_name for d in decisions)
        marker="GATHER_RGB_PHOTOMETRIC"
    print(marker,json.dumps(summary,sort_keys=True),flush=True)
    return result
