#!/usr/bin/env python3
"""Independent trajectory oracle, rejection funnel and region comparisons."""
from __future__ import annotations
import argparse
from collections import Counter
import json
import math
from pathlib import Path
import random
from statistics import mean
import struct
import subprocess
import motionfg_rgb_coverage as cov
import motionfg_rgb_motion as integer
import motionfg_rgb_pyramid as pyramid
from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,metrics,rgb_encode,rgb_decode,save

def prepare(a,b,w,h,tr,binary):
    raw=struct.pack(">IIH",w,h,MAX_CODE[tr])+b"".join(struct.pack(">HHH",*p) for p in a+b)
    p=subprocess.run([str(Path(binary).resolve()),"--rgb-trajectory"],input=raw,
                     capture_output=True,check=True,timeout=30)
    n=w*h
    if len(p.stdout)!=48*n: raise ValueError("Invalid hybrid field length")
    f,r,fc,rc=[],[],[],[]
    for k,(dx,dy,c,rel) in enumerate(struct.iter_unpack(">iidd",p.stdout)):
        y,x=divmod(k%n,w)
        if not (-16<=dx<=16 and -16<=dy<=16 and 0<=x+dx<w and 0<=y+dy<h
                and math.isfinite(c) and 0<=c<=1 and math.isfinite(rel) and 0<=rel<=1):
            raise ValueError("Invalid hybrid field")
        (f if k<n else r).append((dx,dy,c))
        (fc if k<n else rc).append(rel)
    return a,b,w,h,tr,f,r,fc,rc

import motionfg_rgb_local as local
import motionfg_rgb_hybrid as hybrid
import motionfg_neural_fg as fg

def patch(a,b,w,h,i,dx,dy):
    y,x=divmod(i,w)
    if min(x,y,x+dx,y+dy)<2 or max(x,x+dx)>=w-2 or max(y,y+dy)>=h-2:
        return None
    return sum(abs(p-q) for yy in range(y-2,y+3) for xx in range(x-2,x+3)
               for p,q in zip(a[yy*w+xx],b[(yy+dy)*w+xx+dx]))

def funnel(a,b,w,h,tr,small,wide):
    # First-rejection counts for the previous v1 policy, both directions.
    result=Counter()
    for k,j,rel,rr,left,right in ((5,6,7,8,a,b),(6,5,8,7,b,a)):
        def support(field,evidence,i,m):
            y,x=divmod(i,w)
            return sum(field[q][2]>=.15 and evidence[q]>=.05 and
                       max(abs(field[q][0]-m[0]),abs(field[q][1]-m[1]))<=1
                       for yy in range(max(0,y-2),min(h,y+3))
                       for xx in range(max(0,x-2),min(w,x+3)) for q in [yy*w+xx])>=5
        for i,m in enumerate(wide[k]):
            dx,dy,c=m
            if max(abs(dx),abs(dy))<6:
                result["not_wide"]+=1;continue
            if c<.15 or wide[rel][i]<.05:
                result["weak_seed"]+=1;continue
            y,x=divmod(i,w)
            q=(y+dy)*w+x+dx
            r=wide[j][q]
            if r[:2]!=(-dx,-dy) or r[2]<.15 or wide[rr][q]<.05:
                result["reverse"]+=1;continue
            if not support(wide[k],wide[rel],i,m) or not support(wide[j],wide[rr],q,r):
                result["support"]+=1;continue
            ok=True
            for u,v,idx,s,t in ((left,right,i,small[k][i],m),(right,left,q,small[j][q],r)):
                old,new=patch(u,v,w,h,idx,*s[:2]),patch(u,v,w,h,idx,*t[:2])
                norm=75*MAX_CODE[tr]
                if old is None or new is None or not (new*5<=old*3 and
                        (old-new)*255>=6*norm and new*255<=8*norm): ok=False
            result["accepted" if ok else "patch"]+=1
    assert sum(result.values())==2*w*h
    return dict(result)

def proposals(a,b,w,h,tr,small,wide):
    norm=75*MAX_CODE[tr]
    out=[]
    for i,s in enumerate(small):
        old=patch(a,b,w,h,i,*s[:2])
        if old is None:
            out.append(None);continue
        y,x=divmod(i,w)
        offsets={(dx,dy) for dx in range(-4,5) for dy in range(-4,5)}
        offsets.update(q[:2] for yy in range(max(0,y-2),min(h,y+3))
                       for xx in range(max(0,x-2),min(w,x+3))
                       for q in [wide[yy*w+xx]] if max(abs(q[0]),abs(q[1]))>=6)
        ranked=sorted((cost,dx*dx+dy*dy,dx,dy) for dx,dy in offsets
                      for cost in [patch(a,b,w,h,i,dx,dy)] if cost is not None)
        best,_,dx,dy=ranked[0]
        if max(abs(dx),abs(dy))<6 or best*5>old*3 or (old-best)*255<6*norm or best*255>8*norm:
            out.append(None);continue
        second=next((q for q in ranked if max(abs(q[2]-dx),abs(q[3]-dy))>1),None)
        if second is None or (second[0]-best)*255<4*norm:
            out.append(None);continue
        c=min(1.,(second[0]-best)*255/(12.*norm))*(1.-best*255/(48.*norm))
        out.append((dx,dy,c))
    return out

def expected(a,b,w,h,tr,small,wide):
    if a==b or w<8 or h<8:return small,0
    if hybrid.chosen(wide):return wide,0
    f=proposals(a,b,w,h,tr,small[5],wide[5])
    r=proposals(b,a,w,h,tr,small[6],wide[6])
    def mutual(f,r):
        result={}
        for i,m in enumerate(f):
            if m is None:continue
            y,x=divmod(i,w)
            dx,dy,_=m
            j=(y+dy)*w+x+dx
            if r[j] is not None and r[j][:2]==(-dx,-dy):result[i]=j
        return result
    fl,rl=mutual(f,r),mutual(r,f)
    def support(field,links,i):
        y,x=divmod(i,w)
        dx,dy,_=field[i]
        return sum(k in links and max(abs(field[k][0]-dx),abs(field[k][1]-dy))<=1
                   for yy in range(max(0,y-2),min(h,y+3))
                   for xx in range(max(0,x-2),min(w,x+3)) for k in [yy*w+xx])>=3
    ff,rr=list(small[5]),list(small[6])
    count=0
    for i,j in fl.items():
        if support(f,fl,i) and support(r,rl,j):
            ff[i],rr[j]=f[i],r[j];count+=1
    if not count:return small,0
    return (a,b,w,h,tr,ff,rr,fg.consistency(ff,rr,w,h),fg.consistency(rr,ff,w,h)),count

def compare(a,b,w,h,tr,name,seed,truth,binary,out,shift=None):
    base=integer.prepare(a,b,w,h,tr,binary)
    wide=pyramid.prepare(a,b,w,h,tr,binary)
    global_pair=hybrid.prepare(a,b,w,h,tr,binary)
    previous_local=local.prepare(a,b,w,h,tr,binary)
    candidate=prepare(a,b,w,h,tr,binary)
    if name=="mixed":
        print("RGB_LOCAL_REJECTION",json.dumps({"transfer":tr,"seed":seed,**funnel(a,b,w,h,tr,base,wide)},sort_keys=True),flush=True)
    admitted=hybrid.chosen(wide) and a!=b
    count=0
    if admitted:
        assert candidate==wide
    else:
        accepted=set()
        for i,(m,n) in enumerate(zip(base[5],candidate[5])):
            if m==n:continue
            dx,dy,_=n
            assert max(abs(dx),abs(dy))>=6
            y,x=divmod(i,w)
            j=(y+dy)*w+x+dx
            assert candidate[6][j][:2]==(-dx,-dy)
            assert j not in accepted
            accepted.add(j)
            norm=75*MAX_CODE[tr]
            for u,v,idx,s,t in ((a,b,i,m,n),(b,a,j,base[6][j],candidate[6][j])):
                before,after=patch(u,v,w,h,idx,*s[:2]),patch(u,v,w,h,idx,*t[:2])
                assert before is not None and after is not None
                assert after*5<=before*3 and (before-after)*255>=6*norm and after*255<=8*norm
        assert all(m==n or j in accepted for j,(m,n) in enumerate(zip(base[6],candidate[6])))
        count=len(accepted)
        if not count: assert candidate==base
        for k,j,rel in ((5,6,7),(6,5,8)):
            assert max(abs(u-v) for u,v in zip(candidate[rel],
                       fg.consistency(candidate[k],candidate[j],w,h)))<=2e-12
    # Full independent search on two representative pairs per transfer;
    # all remaining pairs still exercise exact guards and reciprocal checks.
    if seed in (cov.SEED+6000,3901):
        expected_pair,expected_count=expected(a,b,w,h,tr,base,wide)
        assert count==expected_count
        for k in (5,6):
            for u,v in zip(candidate[k],expected_pair[k]):
                assert u[:2]==v[:2] and abs(u[2]-v[2])<=2e-12
        for k in (7,8):
            assert max(abs(u-v) for u,v in zip(candidate[k],expected_pair[k]))<=2e-12
    swapped=prepare(b,a,w,h,tr,binary)
    assert candidate[5]==swapped[6] and candidate[6]==swapped[5]
    assert candidate[7]==swapped[8] and candidate[8]==swapped[7]
    pairs=(("integer",base),("pyramid",wide),("hybrid",global_pair),("local",previous_local),("trajectory",candidate))
    epe={}
    if shift:
        dx,dy=shift
        ids=[y*w+x for y in range(abs(dy)+2,h-abs(dy)-2)
             for x in range(abs(dx)+2,w-abs(dx)-2)]
        for mode,pair in pairs:
            epe[mode]=mean([math.hypot(pair[5][i][0]-dx,pair[5][i][1]-dy) for i in ids]+
                           [math.hypot(pair[6][i][0]+dx,pair[6][i][1]+dy) for i in ids])
    rows=[]
    previous={}
    prior=None
    for t in cov.PHASES:
        ref=truth(t)
        prefix=out/tr/name/str(seed)/str(t)
        for mode,pair in pairs:
            output=cov.render(pair,None,t,"baseline")
            row={"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                 "wide_admitted":admitted,"local_pairs":count,**metrics(ref,output,tr,prior,previous.get(mode))}
            if shift: row["interior_epe"]=epe[mode]
            if name=="mixed":
                decoded=[rgb_decode(p,tr) for p in output]
                for label,ids in local.mixed_regions(w,h,t).items():
                    row[label+"_mae"]=mean(abs(decoded[i][c]-ref[i][c]) for i in ids for c in range(3))
            rows.append(row)
            previous[mode]=output
            save(prefix/(mode+".ppm"),output,w,h,tr)
        save(prefix/"reference.ppm",tuple(rgb_encode(p,tr) for p in ref),w,h,tr)
        prior=ref
    return rows

def run(binary,out):
    out.mkdir(parents=True,exist_ok=True)
    rows=[]
    for tr in TRANSFERS:
        w,h=48,40
        # First reproduce prior development split, then a different seed
        # split and a mixed-motion family. No tuning on evaluation outputs.
        for group,start in (("heldout",cov.SEED+6000),):
            for seed in range(start,start+6):
                scene=cov.SCENES[seed%len(cov.SCENES)]
                a=tuple(rgb_encode(p,tr) for p in cov.scene(scene,w,h,seed,0.,tr))
                b=tuple(rgb_encode(p,tr) for p in cov.scene(scene,w,h,seed,1.,tr))
                part=compare(a,b,w,h,tr,group+"-"+scene,seed,
                    lambda t:cov.scene(scene,w,h,seed,t,tr),binary,out)
                for row in part: row["group"]=group
                rows.extend(part)
        for group,cases in (("heldout_large",((2901,(-8,-4)),(2902,(12,8)),(2903,(-16,0)))),):
            for seed,shift in cases:
                a,b,truth=pyramid.translated(w,h,tr,seed,*shift)
                part=compare(a,b,w,h,tr,group,seed,truth,binary,out,shift)
                for row in part: row["group"]=group
                rows.extend(part)
        for seed in (3901,3902,4901,4902,5901,5902):
            a,b,truth=hybrid.mixed(w,h,tr,seed)
            part=compare(a,b,w,h,tr,"mixed",seed,truth,binary,out)
            for row in part: row["group"]="mixed"
            rows.extend(part)
    summaries=[]
    for tr in TRANSFERS:
        for group in ("heldout","heldout_large","mixed"):
            for mode in ("integer","pyramid","hybrid","local","trajectory"):
                part=[r for r in rows if r["transfer"]==tr and r["group"]==group and r["mode"]==mode]
                summary={"transfer":tr,"group":group,"mode":mode,"count":len(part),
                         "wide_admitted_pairs":sum(r["wide_admitted"] for r in part)//3,
                         "local_reciprocal_pairs":sum(r["local_pairs"] for r in part)//3}
                for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae",
                          "temporal_linear_delta_mae","luma_mae_nits","interior_epe",
                          "foreground_mae","vacated_or_future_mae","background_mae"):
                    v=[r[k] for r in part if k in r]
                    if v: summary[k]=mean(v)
                summaries.append(summary)
                print("RGB_TRAJECTORY",json.dumps(summary,sort_keys=True),flush=True)
    assert len(rows)==450
    (out/"report.json").write_text(json.dumps({"schema":1,"results":rows,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    args=parser.parse_args()
    run(args.binary,args.out)
