#!/usr/bin/env python3
"""Compare Java analytic RGB parity and evaluate a separate collision candidate."""
import argparse
import io
import json
from statistics import mean
from pathlib import Path
import struct
import subprocess

import motionfg_rgb_coverage as cov
import motionfg_rgb_trajectory as trajectory
import motionfg_rgb_hybrid as hybrid
import motionfg_rgb_effects_scene as effects
import motionfg_rgb_detail_benchmark as detail
from motionfg_rgb_temporal_aa import TRANSFERS, MAX_CODE, rgb_encode, rgb_decode, metrics

def pixels(frame):
    return b"".join(struct.pack(">HHH",*p) for p in frame)

def collision_mask(pair,t):
    # Independent Python projection of geometric coverage. No truth involved.
    a,b,w,h,tr,f,r,fc,rc=pair
    if a==b:
        return set()
    sa=cov.splat([rgb_decode(v,tr) for v in a],f,fc,w,h,t,tr)
    sb=cov.splat([rgb_decode(v,tr) for v in b],r,rc,w,h,1-t,tr)
    return {i for i in range(w*h) if max(sa[i][2],sb[i][2])>=1.1}


def exact_read(stream,size):
    raw=stream.read(size)
    if len(raw)!=size:
        raise ValueError("Truncated Java collision result")
    return raw


def collision_benchmark(classes,frames,cases):
    assert len(frames)==len(cases)==78
    proc=subprocess.run(["java","-cp",str(classes),
                         "dev.lsiwo.motionfg.EngineRgbReconstructionReferenceTest","--collision-benchmark"],
                        input=struct.pack(">I",len(frames))+b"".join(frames),
                        capture_output=True,check=True,timeout=90)
    stream=io.BytesIO(proc.stdout)
    assert struct.unpack(">I",exact_read(stream,4))[0]==len(cases)
    rows=[]; previous={}
    for pair,name,seed,t,truth,mask,regions in cases:
        _,_,w,h,tr,*_=pair
        n=w*h
        collisions,admitted,changed=struct.unpack(">III",exact_read(stream,12))
        base,candidate=(tuple(struct.iter_unpack(">HHH",exact_read(stream,6*n))) for _ in range(2))
        assert all(0<=c<=MAX_CODE[tr] for frame in (base,candidate) for p in frame for c in p)
        assert collisions==len(mask) and 0<=changed<=admitted<=collisions<=n
        changed_ids={i for i,(a,b) in enumerate(zip(base,candidate)) if a!=b}
        assert len(changed_ids)==changed and changed_ids<=mask
        # The Java analytic baseline is independently checked on the existing parity suite.
        key=(tr,name,seed)
        prior=previous.get(key)
        for mode,output in (("baseline",base),("collision_guard",candidate)):
            prev_truth=None if prior is None else prior[0]
            prev_output=None if prior is None else prior[1][mode]
            row={"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                 "collision_pixels":collisions,"admitted_pixels":admitted if mode!="baseline" else 0,
                 "changed_pixels":changed if mode!="baseline" else 0,
                 **metrics(truth,output,tr,prev_truth,prev_output)}
            decoded=[rgb_decode(output[i],tr) for i in sorted(changed_ids)]
            row["changed_region_linear_rgb_mae"]=mean(abs(truth[i][c]-v[c])
                    for i,v in zip(sorted(changed_ids),decoded) for c in range(3)) if changed_ids else None
            # Analytic region labels are evaluation-only; never sent to Java.
            if regions is not None:
                assert sorted(i for ids in regions.values() for i in ids)==list(range(n))
                for region,ids in regions.items():
                    row[region+"_pixels"]=len(ids)
                    row[region+"_linear_rgb_mae"]=None
                    if ids:
                        row[region+"_linear_rgb_mae"]=mean(
                            abs(truth[i][c]-v) for i in ids
                            for c,v in enumerate(rgb_decode(output[i],tr)))
            rows.append(row)
        previous[key]=(truth,{"baseline":base,"collision_guard":candidate})
    assert stream.read()==b"" and len(rows)==156
    for tr in TRANSFERS:
        for scene in (*cov.SCENES,"mixed",*effects.SCENES):
            for mode in ("baseline","collision_guard"):
                part=[r for r in rows if (r["transfer"],r["scene"],r["mode"])==(tr,scene,mode)]
                assert len(part)==(9 if scene=="mixed" else 6 if scene in effects.SCENES else 3)
                summary={"transfer":tr,"scene":scene,"mode":mode,"count":len(part)}
                for k in ("collision_pixels","admitted_pixels","changed_pixels"):
                    summary[k]=sum(r[k] for r in part)
                for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae","temporal_linear_delta_mae","luma_mae_nits"):
                    vals=[r[k] for r in part if r.get(k) is not None]
                    if vals:summary[k]=mean(vals)
                # Same changed-region mask for both modes; pixel-weighted across phases.
                weights=[r for r in part if r["changed_region_linear_rgb_mae"] is not None]
                counts=[next(q["changed_pixels"] for q in rows if q["mode"]=="collision_guard" and
                            (q["transfer"],q["scene"],q["seed"],q["phase"])==
                            (r["transfer"],r["scene"],r["seed"],r["phase"])) for r in weights]
                summary["changed_region_linear_rgb_mae"]=(sum(r["changed_region_linear_rgb_mae"]*n for r,n in zip(weights,counts))/sum(counts)
                    if counts else None)
                if scene in effects.SCENES:
                    for region in effects.REGIONS:
                        n=sum(r[region+"_pixels"] for r in part)
                        summary[region+"_pixels"]=n
                        summary[region+"_linear_rgb_mae"]=sum(
                            r[region+"_pixels"]*r[region+"_linear_rgb_mae"] for r in part
                            if r[region+"_pixels"])/n if n else None
                print("RGB_COLLISION_BENCHMARK",json.dumps(summary,sort_keys=True,allow_nan=False),flush=True)
    # A null admission rate or a regression is a valid research result, not a promotion.
    print("RGB_COLLISION_BENCHMARK frames=78 paired_outputs=156",flush=True)


def run(binary,classes):
    effects.self_test()
    frames=[];collision_frames=[];cases=[]
    w,h=48,40
    for tr in TRANSFERS:
        pairs=[]
        for i,seed in enumerate(range(cov.SEED+8100,cov.SEED+8106)):
            scene=cov.SCENES[seed%len(cov.SCENES)]
            truth=lambda t,scene=scene,seed=seed,tr=tr:cov.scene(scene,w,h,seed,t,tr)
            a,b=(tuple(rgb_encode(p,tr) for p in truth(t)) for t in (0.,1.))
            pairs.append((a,b,scene,seed,truth,i<3))
        for seed in (6901,6902,6903):
            a,b,truth=hybrid.mixed(w,h,tr,seed)
            pairs.append((a,b,"mixed",seed,truth,True))
        for a,b,name,seed,truth,parity in pairs:
            pair=trajectory.prepare(a,b,w,h,tr,binary)
            field=b"".join(struct.pack(">iidd",*m,r) for ms,rs in ((pair[5],pair[7]),(pair[6],pair[8])) for m,r in zip(ms,rs))
            for t in cov.PHASES:
                payload=struct.pack(">IIId",w,h,MAX_CODE[tr],t)+pixels(a)+pixels(b)+field
                if parity:
                    expected=cov.render(pair,None,t,"baseline")
                    frames.append(payload+pixels(expected))
                collision_frames.append(payload)
                cases.append((pair,name,seed,t,truth(t),collision_mask(pair,t),None))
        # Separate smaller geometry for translucent and emissive layers.
        ew,eh=32,24
        for name in effects.SCENES:
            for seed in (9101,9102):
                a,b=(tuple(rgb_encode(p,tr) for p in effects.scene(name,ew,eh,seed,t,tr)[0])
                     for t in (0.,1.))
                pair=trajectory.prepare(a,b,ew,eh,tr,binary)
                field=b"".join(struct.pack(">iidd",*m,r) for ms,rs in
                               ((pair[5],pair[7]),(pair[6],pair[8])) for m,r in zip(ms,rs))
                for t in cov.PHASES:
                    truth,regions=effects.scene(name,ew,eh,seed,t,tr)
                    payload=struct.pack(">IIId",ew,eh,MAX_CODE[tr],t)+pixels(a)+pixels(b)+field
                    collision_frames.append(payload)
                    cases.append((pair,name,seed,t,truth,collision_mask(pair,t),regions))
    assert len(frames)==36
    subprocess.run(["java","-cp",str(classes),"dev.lsiwo.motionfg.EngineRgbReconstructionReferenceTest","--parity"],
                   input=struct.pack(">I",len(frames))+b"".join(frames),check=True,timeout=60)
    collision_benchmark(classes,collision_frames,cases)
    detail.run(binary,classes)


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--binary",required=True,type=Path)
    p.add_argument("--classes",required=True,type=Path)
    a=p.parse_args()
    run(a.binary,a.classes)
