#!/usr/bin/env python3
"""Independent RGB/PQ coverage repair reference with one shared learned blend.

All geometry is estimated from endpoint signal luma. No oracle motion or
foreground masks enter inference. Distinct checkpoint schema per transfer.
"""
from __future__ import annotations
import argparse
import hashlib
import json
import math
from pathlib import Path
import random
from statistics import mean

import motionfg_neural_fg as fg
import motionfg_rust_motion as native
from motionfg_rgb_temporal_aa import (TRANSFERS, MAX_CODE, rgb_decode, rgb_encode,
    signal, luma, distance, metrics, packed, save, clamp)

SCENES=("pan","thin_color","occlusion","highlights","chroma_edges","particles")
MODES=("baseline","context","learned")
PHASES=(.25,.5,.75)
SEED=171301
EPOCHS=8
SCHEMA="motionfg-rgb-coverage-v1"


def schema(tr):
    if tr not in TRANSFERS: raise ValueError("Invalid transfer")
    return SCHEMA+"-"+tr


def initialize(tr):
    m=fg.init_model()
    m["schema"]=schema(tr)
    return m


def validate(m,tr):
    if not isinstance(m,dict) or m.get("schema")!=schema(tr):
        raise ValueError("Wrong RGB coverage model or transfer")
    fg.validate_model({**m,"schema":fg.SCHEMA})


def valid(p,w,h,tr):
    return isinstance(p,tuple) and len(p)==w*h and all(
        isinstance(v,tuple) and len(v)==3 and all(type(c) is int and
        0<=c<=MAX_CODE[tr] for c in v) for v in p)


def guide(p,tr):
    return bytes(round(clamp(luma(signal(v,tr),tr))*255) for v in p)


def prepare(a,b,w,h,tr,binary=None):
    if (tr not in TRANSFERS or type(w) is not int or type(h) is not int
            or w<1 or h<1 or w*h>fg.MAX_PIXELS or not valid(a,w,h,tr)
            or not valid(b,w,h,tr)):
        raise ValueError("Invalid RGB frame pair")
    ga,gb=guide(a,tr),guide(b,tr)
    pair=(native.prepare(ga,gb,w,h,binary) if binary else fg.prepare(ga,gb,w,h))
    return a,b,w,h,tr,*pair[4:]


def splat(pixels,field,reliability,w,h,t,tr):
    n=w*h
    colors=[[0.]*3 for _ in range(n)]
    weight=[0.]*n
    cover=[0.]*n
    quality=[0.]*n
    for k,(dx,dy,_) in enumerate(field):
        y,x=divmod(k,w)
        u,v=x+t*dx,y+t*dy
        ix,iy=math.floor(u),math.floor(v)
        fx,fy=u-ix,v-iy
        for sx,sy,g in ((ix,iy,(1-fx)*(1-fy)),(ix+1,iy,fx*(1-fy)),
                        (ix,iy+1,(1-fx)*fy),(ix+1,iy+1,fx*fy)):
            if g<=0 or not (0<=sx<w and 0<=sy<h): continue
            j=sy*w+sx
            r=reliability[k]
            q=g*(.05+.95*r)
            for c in range(3): colors[j][c]+=q*pixels[k][c]
            weight[j]+=q
            cover[j]+=g
            quality[j]+=g*r
    return [(tuple(v/weight[i] for v in colors[i]),clamp(quality[i]/cover[i]),cover[i])
            if weight[i]>0 else ((0.,0.,0.),0.,0.) for i in range(n)]


def blend(a,b,t):
    return tuple(clamp(x+(y-x)*t) for x,y in zip(a,b))


def inputs(pair,t):
    a,b,w,h,tr,f,r,fc,rc=pair
    if not math.isfinite(t) or not 0<t<1: raise ValueError("Invalid interior phase")
    la,lb=[rgb_decode(v,tr) for v in a],[rgb_decode(v,tr) for v in b]
    sa=splat(la,f,fc,w,h,t,tr)
    sb=splat(lb,r,rc,w,h,1-t,tr)
    nearest=a if t<.5 else b
    guides=[signal(v,tr) for v in nearest]
    ag,bg=[signal(v,tr) for v in a],[signal(v,tr) for v in b]
    baseline=[]
    quality=[]
    for i,((va,ca,na),(vb,cb,nb)) in enumerate(zip(sa,sb)):
        if not na or not nb:
            v=va if na else vb if nb else None
        else:
            wa,wb=(1-t)*(.05+.95*ca),t*(.05+.95*cb)
            v=blend(va,vb,wb/(wa+wb))
        baseline.append(nearest[i] if v is None else rgb_encode(v,tr))
        quality.append(max(ca*min(1.,na),cb*min(1.,nb)))
    old=[rgb_decode(v,tr) for v in baseline]
    old_signal=[signal(v,tr) for v in baseline]
    trusted=[q>=.08 and max(sa[i][2],sb[i][2])>=.5 for i,q in enumerate(quality)]
    rows=[]
    for i,p in enumerate(old):
        if trusted[i]:
            rows.append((p,p,None,"trusted"))
            continue
        y,x=divmod(i,w)
        total=spread=0.
        value=[0.]*3
        count=0
        for yy in range(max(0,y-3),min(h,y+4)):
            for xx in range(max(0,x-3),min(w,x+4)):
                j=yy*w+xx
                if not trusted[j]: continue
                diff=distance(guides[i],guides[j],tr)
                # Additional max-channel guard protects isoluminant edges.
                diff=max(diff,max(abs(u-v) for u,v in zip(guides[i],guides[j])))
                if diff>.18: continue
                q=quality[j]/((1+(xx-x)**2+(yy-y)**2)*(1+40*diff*diff))
                for c in range(3): value[c]+=q*old[j][c]
                total+=q
                spread+=q*distance(old_signal[j],guides[i],tr)
                count+=1
        if total<=1e-12:
            rows.append((p,p,None,"unsupported"))
            continue
        context=tuple(clamp(v/total) for v in value)
        cs=signal(rgb_encode(context,tr),tr)
        os=old_signal[i]
        _,ca,na=sa[i]
        _,cb,nb=sb[i]
        # Signal-space features retain useful chroma/HDR contrast; output
        # and training loss operate on decoded RGB, with shared alpha.
        features=(luma(os,tr),luma(cs,tr),distance(os,cs,tr),luma(guides[i],tr),
                  distance(ag[i],bg[i],tr),ca,cb,min(1.,na),min(1.,nb),t,
                  min(1.,count/16),spread/total)
        rows.append((p,context,tuple(clamp(v) for v in features),"repairable"))
    return tuple(baseline),rows


def render(pair,m,t,mode,*,gap_ns=16_000_000,reset=False,prepared=None):
    a,b,w,h,tr,*_=pair
    if (mode not in MODES or not math.isfinite(t) or not 0<=t<=1
            or type(gap_ns) is not int or type(reset) is not bool):
        raise ValueError("Invalid RGB repair request")
    if t==0: return a
    if t==1 or reset or not 0<gap_ns<=fg.MAX_GAP_NS: return b
    if a==b: return a
    if mode=="learned": validate(m,tr)
    base,rows=inputs(pair,t) if prepared is None else prepared
    if mode=="baseline": return base
    out=list(base)
    for i,(old,context,x,_) in enumerate(rows):
        if x is None: continue
        alpha=.5 if mode=="context" else fg.forward(m,x,.5)[1]
        out[i]=rgb_encode(blend(old,context,alpha),tr)
    return tuple(out)


def scene(name,w,h,seed,t,tr):
    # Independent analytic linear-light source; exact same sampler for
    # endpoints and intermediate truth, without hidden inference channels.
    rng=random.Random(seed)
    dx,dy=rng.uniform(1.3,3.8),rng.uniform(-2.3,2.3)
    p=rng.uniform(0,6.28)
    scale=1. if tr=="sRGB" else .18
    colors=((.82,.06,.24),(.04,.48,.72))
    def pixel(x,y):
        u=x-t*dx; v=y-t*dy
        bg=tuple(.35+.26*math.sin(.53*u+.37*v+p+c*2.03) for c in range(3))
        if name=="pan": value=bg
        elif name=="thin_color":
            value=colors[0] if abs(x-w*.35-t*dx)<.8 else bg
        elif name=="occlusion":
            value=colors[1] if w*.22+t*dx<x<w*.52+t*dx and h*.25<y<h*.76 else bg
        elif name=="highlights":
            value=(1.,.75,.28) if (u-w*.5)**2+(v-h*.5)**2<5.5 else (.005,.018,.035)
        elif name=="chroma_edges":
            # Signal-luma-only motion is deliberately challenged.
            value=colors[int((u+.3*v)%7.5>3.75)]
        elif name=="particles":
            value=tuple(.55*a+.45*b for a,b in zip(bg,colors[0])) if (u%6)**2+(v%5)**2<2 else bg
        else: raise ValueError("Unknown scene")
        return tuple(clamp(c*scale) for c in value)
    return tuple(pixel(x+.5,y+.5) for y in range(h) for x in range(w))


def dataset(seed,w,h,tr,binary):
    name=SCENES[seed%len(SCENES)]
    a=tuple(rgb_encode(p,tr) for p in scene(name,w,h,seed,0.,tr))
    b=tuple(rgb_encode(p,tr) for p in scene(name,w,h,seed,1.,tr))
    return name,prepare(a,b,w,h,tr,binary)


def training_rows(seeds,tr,binary):
    rows=[]
    w,h=32,24
    # A constant per-transfer loss scale improves the PQ numerical range.
    # It does not alter the within-transfer squared-error objective.
    scale=1. if tr=="sRGB" else 4.
    for seed in seeds:
        name,pair=dataset(seed,w,h,tr,binary)
        for t in PHASES:
            truth=scene(name,w,h,seed,t,tr)
            _,data=inputs(pair,t)
            for i,(a,b,x,_) in enumerate(data):
                if x is None: continue
                for c in range(3):
                    if abs(a[c]-b[c])>1e-5:
                        rows.append((a[c]*scale,b[c]*scale,.5,x,truth[i][c]*scale))
    return rows


def train(tr,binary):
    rows=training_rows(range(SEED,SEED+12),tr,binary)
    val=training_rows(range(SEED+1000,SEED+1006),tr,binary)
    if not rows or not val: raise ValueError("No RGB training/validation rows")
    m=initialize(tr)
    rng=random.Random(SEED+9)
    order=list(range(len(rows)))
    trace=[{"epoch":0,"train_mse":fg.loss(m,rows),"validation_mse":fg.loss(m,val)}]
    for e in range(EPOCHS):
        rng.shuffle(order)
        for i in order: fg.step(m,rows[i],.06/(1+.15*e))
        trace.append({"epoch":e+1,"train_mse":fg.loss(m,rows),"validation_mse":fg.loss(m,val)})
    validate(m,tr)
    return m,{"trace":trace,"train_channel_rows":len(rows),"validation_channel_rows":len(val)}


def evaluate(m,tr,binary,out):
    w,h=40,28
    rows=[]
    for seed in range(SEED+2000,SEED+2006):
        name,pair=dataset(seed,w,h,tr,binary)
        previous={}
        prev_truth=None
        for t in PHASES:
            truth=scene(name,w,h,seed,t,tr)
            prepared=inputs(pair,t)
            base,data=prepared
            mask=[i for i,(_,_,x,_) in enumerate(data) if x is not None]
            prefix=out/tr/name/str(seed)/str(t)
            for mode in MODES:
                output=render(pair,m,t,mode,prepared=prepared)
                assert all(output[i]==base[i] for i,(_,_,x,_) in enumerate(data) if x is None)
                row={"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                     "repairable_pixels":len(mask),"changed_pixels":sum(a!=b for a,b in zip(base,output)),
                     "output_sha256":hashlib.sha256(packed(output,tr)).hexdigest(),
                     **metrics(truth,output,tr,prev_truth,previous.get(mode))}
                # The mask is low-support repair eligibility, not oracle visibility.
                row["repairable_rgb_mae"]=mean(abs(truth[i][c]-rgb_decode(output[i],tr)[c])
                                               for i in mask for c in range(3)) if mask else None
                rows.append(row)
                previous[mode]=output
                save(prefix/(mode+".ppm"),output,w,h,tr)
            save(prefix/"reference.ppm",tuple(rgb_encode(v,tr) for v in truth),w,h,tr)
            prev_truth=truth
    summaries=[]
    for mode in MODES:
        part=[r for r in rows if r["mode"]==mode]
        item={"transfer":tr,"mode":mode,"count":len(part),
              "changed_pixels":sum(r["changed_pixels"] for r in part)}
        for k in ("linear_rgb_mae","linear_rgb_rmse","linear_luma_mae","signal_rgb_mae",
                  "temporal_linear_delta_mae","luma_mae_nits"):
            vals=[r[k] for r in part if r.get(k) is not None]
            if vals: item[k]=mean(vals)
        n=sum(r["repairable_pixels"] for r in part)
        item["repairable_pixels"]=n
        item["repairable_rgb_mae"]=sum(r["repairable_pixels"]*r["repairable_rgb_mae"]
                   for r in part if r["repairable_rgb_mae"] is not None)/n if n else None
        summaries.append(item)
    return rows,summaries


def self_test():
    for tr in TRANSFERS:
        w=h=5
        a=tuple(rgb_encode((.04,.07,.09),tr) for _ in range(w*h))
        b=tuple(rgb_encode((.08,.04,.05),tr) for _ in range(w*h))
        zero=[(0,0,1.)]*(w*h)
        rel=[1.]*(w*h)
        rel[12]=0.
        pair=(a,b,w,h,tr,zero,zero,rel,rel)
        m=initialize(tr)
        prepared=inputs(pair,.5)
        base,data=prepared
        assert data[12][2] is not None
        assert all(data[i][2] is None for i in range(w*h) if i!=12)
        assert render(pair,m,.5,"context",prepared=prepared)==render(pair,m,.5,"learned",prepared=prepared)
        assert render(pair,m,0.,"learned")==a
        assert render(pair,m,.5,"learned",reset=True)==b
        assert render(pair,m,.5,"learned",gap_ns=0)==b
        unsupported=(a,b,w,h,tr,zero,zero,[0.]*(w*h),[0.]*(w*h))
        assert render(unsupported,m,.5,"learned")==render(unsupported,m,.5,"baseline")
        # Nonzero shared alpha must remain a convex RGB blend.
        x=(.2,)*fg.FEATURES
        fixture=[(.2,.8,.5,x,.7)]
        before=fg.loss(m,fixture)
        for _ in range(300): fg.step(m,fixture[0],.2)
        assert fg.loss(m,fixture)<before
        wrong=initialize("PQ" if tr=="sRGB" else "sRGB")
        try: render(pair,wrong,.5,"learned")
        except ValueError: pass
        else: raise AssertionError("Wrong transfer model accepted")
        # Equal-colour endpoints remain exact, including PQ quantization.
        flat=(a,a,w,h,tr,zero,zero,rel,rel)
        assert render(flat,m,.5,"learned")==a
        assert all(abs(a-b)<1e-12 for a,b in zip(blend((0.,.2,.9),(1.,.4,.1),.25),(.25,.25,.7)))
    print("RGB coverage self-test passed: shared alpha, guards, exact endpoints, transfer separation.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    parser.add_argument("--binary",type=Path)
    args=parser.parse_args()
    if args.self_test: self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        result={"schema":1,"motion_backend":"rust" if args.binary else "python",
                "training":{},"results":[],"summaries":[]}
        for tr in TRANSFERS:
            m,training=train(tr,args.binary)
            raw=(json.dumps(m,sort_keys=True,separators=(",",":"),allow_nan=False)+"\n").encode()
            (args.out/(tr+"-model.json")).write_bytes(raw)
            training["model_sha256"]=hashlib.sha256(raw).hexdigest()
            result["training"][tr]=training
            rows,summaries=evaluate(json.loads(raw),tr,args.binary,args.out)
            result["results"].extend(rows)
            result["summaries"].extend(summaries)
            print("RGB_COVERAGE_TRAIN",json.dumps({"transfer":tr,**training},sort_keys=True),flush=True)
            for row in summaries: print("RGB_COVERAGE",json.dumps(row,sort_keys=True),flush=True)
        assert len(result["results"])==108
        (args.out/"report.json").write_text(json.dumps(result,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    if not args.self_test and args.out is None: parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
