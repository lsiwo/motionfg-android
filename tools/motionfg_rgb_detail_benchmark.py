"""Static detail candidate: fixed HUD, changing glyph, translucent HUD, occlusion and negative control."""
import io
import json
import math
import random
import struct
import subprocess
from statistics import mean

import motionfg_rgb_trajectory as trajectory
import motionfg_rgb_structural_detail as structural
from motionfg_rgb_temporal_aa import TRANSFERS, MAX_CODE, rgb_encode, rgb_decode, metrics

SCENES=("opaque_hud","animated_hud","translucent_hud","covered_hud","world_only")
REGIONS=("hud","occluder","background")
PHASES=(.25,.5,.75)
SEEDS=(10301,10302)
GLYPHS={
    0:("111","101","101","101","111"),
    1:("010","110","010","010","111"),
    2:("111","001","111","100","111"),
    3:("111","001","111","001","111"),
}


def scene(name,w,h,seed,t,tr):
    if name not in SCENES or w<32 or h<24 or w*h>4096 or not 0<=t<=1 or tr not in TRANSFERS:
        raise ValueError("Invalid HUD scene")
    rng=random.Random(seed)
    phase=rng.uniform(0,2*math.pi)
    scale=1 if tr=="sRGB" else .18
    panel=(4,4,24,18)
    glyphs=(1,2) if name!="animated_hud" or t<.5 else (1,3)
    truth=[];regions={k:[] for k in REGIONS}
    for y in range(h):
        for x in range(w):
            u=x-5*t;v=y+2*t
            bg=tuple(.28+.15*math.sin(.43*u+.31*v+phase+c*2.1)
                     +.07*math.cos(.85*u-.51*v+c) for c in range(3))
            inside=name!="world_only" and panel[0]<=x<panel[2] and panel[1]<=y<panel[3]
            region="hud" if inside else "background"
            color=bg
            if inside:
                px,py=x-6,y-6
                glyph=False
                for d,digit in enumerate(glyphs):
                    gx=px-8*d
                    if 0<=gx<6 and 0<=py<10 and GLYPHS[digit][py//2][gx//2]=="1":
                        glyph=True
                ink=(.94,.88,.18) if glyph else (.035,.045,.055)
                alpha=.62 if name=="translucent_hud" else 1.
                color=tuple((1-alpha)*b+alpha*a for a,b in zip(ink,bg))
            # Deliberately adversarial compositing: moving foreground over panel,
            # including a crossing that is absent from both source endpoints.
            if name=="covered_hud" and -5+35*t<=x<-5+35*t+5 and 7<=y<15:
                color=(.10,.65,.85);region="occluder"
            truth.append(tuple(max(0.,min(1.,c))*scale for c in color))
            regions[region].append(y*w+x)
    return tuple(truth),{k:tuple(v) for k,v in regions.items()}


def self_test():
    for tr in TRANSFERS:
        for name in SCENES:
            for seed in SEEDS:
                a,ra=scene(name,40,28,seed,0.,tr)
                b,rb=scene(name,40,28,seed,1.,tr)
                mid,rm=scene(name,40,28,seed,.5,tr)
                assert a!=b and (mid,rm)==scene(name,40,28,seed,.5,tr)
                for image,regions in ((a,ra),(b,rb),(mid,rm)):
                    assert len(image)==1120
                    assert sorted(i for ids in regions.values() for i in ids)==list(range(1120))
                    assert all(math.isfinite(c) and 0<=c<=1 for p in image for c in p)
                if name=="world_only": assert not rm["hud"] and not rm["occluder"]
                elif name=="covered_hud":
                    assert not ra["occluder"] and rm["occluder"]
                    assert set(rm["occluder"])&set(ra["hud"])
                    assert any(a[i]==b[i] and a[i]!=mid[i] for i in rm["occluder"])
                elif name=="opaque_hud":
                    assert all(a[i]==b[i]==mid[i] for i in rm["hud"])
                else:
                    assert any(a[i]!=b[i] for i in rm["hud"])
    print("RGB_DETAIL_SCENES: deterministic HUD and negative-control fixtures passed",flush=True)


def eligible(pair,t):
    # Independent screen-space oracle from inputs only. No analytic truth or
    # semantic region enters candidate eligibility.
    a,b,w,h,tr,f,r,fc,rc=pair
    if a==b:return set()
    moving=set()
    for field,reliability,phase in ((f,fc,t),(r,rc,1-t)):
        for i,((dx,dy,_),rel) in enumerate(zip(field,reliability)):
            if (dx==0 and dy==0) or rel<.8:continue
            y,x=divmod(i,w)
            px,py=x+phase*dx,y+phase*dy
            # A positive bilinear tap iff coordinate distance < 1 on both axes.
            for yy in (math.floor(py),math.floor(py)+1):
                for xx in (math.floor(px),math.floor(px)+1):
                    if 0<=xx<w and 0<=yy<h and abs(xx-px)<1 and abs(yy-py)<1:
                        moving.add(yy*w+xx)
    stable={i for i in range(w*h) if a[i]==b[i] and f[i][:2]==(0,0)
            and r[i][:2]==(0,0) and min(fc[i],rc[i])>=.8}
    result=set()
    for y in range(1,h-1):
        for x in range(1,w-1):
            i=y*w+x
            patch={i+dy*w+dx for dy in (-1,0,1) for dx in (-1,0,1)}
            if not patch<=stable or patch&moving:continue
            contrast=max(abs(c-d) for j in patch for c,d in zip(a[i],a[j]))
            if contrast/MAX_CODE[tr]>=.2:result.add(i)
    return result


def pack_pixels(frame):
    return b"".join(struct.pack(">HHH",*p) for p in frame)


def read(stream,size):
    raw=stream.read(size)
    if len(raw)!=size:raise ValueError("Truncated detail result")
    return raw


def run(binary,classes):
    self_test()
    structural.self_test()
    w,h=40,28
    frames=[];cases=[]
    for tr in TRANSFERS:
        for name in SCENES:
            for seed in SEEDS:
                a,b=(tuple(rgb_encode(p,tr) for p in scene(name,w,h,seed,t,tr)[0]) for t in (0.,1.))
                pair=trajectory.prepare(a,b,w,h,tr,binary)
                field=b"".join(struct.pack(">iidd",*m,r) for ms,rs in ((pair[5],pair[7]),(pair[6],pair[8])) for m,r in zip(ms,rs))
                for t in PHASES:
                    frames.append(struct.pack(">IIId",w,h,MAX_CODE[tr],t)+pack_pixels(a)+pack_pixels(b)+field)
                    truth,regions=scene(name,w,h,seed,t,tr)
                    cases.append((pair,name,seed,t,truth,regions,eligible(pair,t)))
    assert len(cases)==len(frames)==60
    proc=subprocess.run(["java","-cp",str(classes),"dev.lsiwo.motionfg.EngineRgbReconstructionReferenceTest","--detail-benchmark"],
                        input=struct.pack(">I",len(frames))+b"".join(frames),capture_output=True,check=True,timeout=90)
    stream=io.BytesIO(proc.stdout)
    assert struct.unpack(">I",read(stream,4))[0]==len(cases)
    rows=[];previous={};stage_rows=[]
    for pair,name,seed,t,truth,regions,mask in cases:
        a,b,_,_,tr,*_=pair
        count,changed=struct.unpack(">II",read(stream,8))
        base,out=(tuple(struct.iter_unpack(">HHH",read(stream,6*w*h))) for _ in range(2))
        ids={i for i,(p,q) in enumerate(zip(base,out)) if p!=q}
        assert count==len(mask) and changed==len(ids) and ids<=mask
        assert all(out[i]==a[i] for i in mask)
        assert all(0<=c<=MAX_CODE[tr] for image in (base,out) for p in image for c in p)
        strict,structural_mask,stages=structural.analyze(pair,t,MAX_CODE[tr])
        assert strict==mask
        alternative=structural.restore(pair,base,structural_mask)
        alt_ids={i for i,(p,q) in enumerate(zip(base,alternative)) if p!=q}
        assert alt_ids<=structural_mask and all(alternative[i]==a[i] for i in structural_mask)
        stage_rows.append({"transfer":tr,"scene":name,**stages})
        key=(tr,name,seed)
        prior=previous.get(key)
        modes=(("baseline",base,mask,set()),("static_detail",out,mask,ids),
               ("structural_detail",alternative,structural_mask,alt_ids))
        for mode,output,admission,changes in modes:
            row={"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                 "eligible":len(admission),"changed":len(changes),
                 **metrics(truth,output,tr,None if prior is None else prior[0],None if prior is None else prior[1][mode])}
            decoded=[rgb_decode(p,tr) for p in output]
            for region,indices in regions.items():
                row[region+"_pixels"]=len(indices)
                row[region+"_changed"]=len(changes.intersection(indices))
                row[region+"_mae"]=mean(abs(truth[i][c]-decoded[i][c]) for i in indices for c in range(3)) if indices else None
            rows.append(row)
        previous[key]=(truth,{mode:output for mode,output,_,_ in modes})
    assert stream.read()==b"" and len(rows)==180
    for tr in TRANSFERS:
        for name in SCENES:
            stage_part=[r for r in stage_rows if r["transfer"]==tr and r["scene"]==name]
            assert len(stage_part)==6
            print("RGB_DETAIL_ADMISSION",json.dumps({"transfer":tr,"scene":name,
                  **{k:sum(r[k] for r in stage_part) for k in structural.STAGES}},sort_keys=True),flush=True)
            for mode in ("baseline","static_detail","structural_detail"):
                part=[r for r in rows if (r["transfer"],r["scene"],r["mode"])==(tr,name,mode)]
                assert len(part)==6
                summary={"transfer":tr,"scene":name,"mode":mode,"count":len(part),
                         "eligible":sum(r["eligible"] for r in part),"changed":sum(r["changed"] for r in part)}
                for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae","temporal_linear_delta_mae","luma_mae_nits"):
                    vals=[r[k] for r in part if r.get(k) is not None]
                    if vals:summary[k]=mean(vals)
                for region in REGIONS:
                    n=sum(r[region+"_pixels"] for r in part)
                    summary[region+"_pixels"]=n
                    summary[region+"_changed"]=sum(r[region+"_changed"] for r in part)
                    summary[region+"_mae"]=sum(r[region+"_pixels"]*r[region+"_mae"] for r in part if r[region+"_pixels"])/n if n else None
                tag="RGB_STRUCTURAL_DETAIL_BENCHMARK" if mode=="structural_detail" else "RGB_DETAIL_BENCHMARK"
                print(tag,json.dumps(summary,sort_keys=True,allow_nan=False),flush=True)
    print("RGB_DETAIL_BENCHMARK frames=60 paired_outputs=120",flush=True)
    print("RGB_STRUCTURAL_DETAIL_BENCHMARK frames=60 candidate_outputs=60 total_outputs=180",flush=True)
