#!/usr/bin/env python3
"""Local wide-motion admission oracle and region-specific comparisons."""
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
    p=subprocess.run([str(Path(binary).resolve()),"--rgb-local"],input=raw,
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

import motionfg_rgb_hybrid as hybrid
import motionfg_neural_fg as fg

def expected(a,b,w,h,tr,small,wide):
    if a==b or w<8 or h<8: return small,0
    if hybrid.chosen(wide): return wide,0
    def support(field,rel,i,m):
        y,x=divmod(i,w)
        return sum(field[j][2]>=.15 and rel[j]>=.05 and
                   abs(field[j][0]-m[0])<=1 and abs(field[j][1]-m[1])<=1
                   for yy in range(max(0,y-2),min(h,y+3))
                   for xx in range(max(0,x-2),min(w,x+3)) for j in [yy*w+xx])>=5
    def patch(a,b,i,m):
        y,x=divmod(i,w)
        dx,dy=m[:2]
        if min(x,y,x+dx,y+dy)<2 or max(x,x+dx)>=w-2 or max(y,y+dy)>=h-2:
            return None
        return sum(abs(p-q) for yy in range(y-2,y+3) for xx in range(x-2,x+3)
                   for p,q in zip(a[yy*w+xx],b[(yy+dy)*w+xx+dx]))
    def improves(a,b,i,s,t):
        old,new=patch(a,b,i,s),patch(a,b,i,t)
        return old is not None and new is not None and new*5<=old*3 and (
            old-new)*255>=6*75*MAX_CODE[tr] and new*255<=8*75*MAX_CODE[tr]
    f,r=list(small[5]),list(small[6])
    count=0
    for i,m in enumerate(wide[5]):
        dx,dy,c=m
        if max(abs(dx),abs(dy))<6 or c<.15 or wide[7][i]<.05: continue
        y,x=divmod(i,w)
        if not (0<=x+dx<w and 0<=y+dy<h): continue
        j=(y+dy)*w+x+dx
        q=wide[6][j]
        if q[:2]!=(-dx,-dy) or q[2]<.15 or wide[8][j]<.05: continue
        if not support(wide[5],wide[7],i,m) or not support(wide[6],wide[8],j,q): continue
        if improves(a,b,i,small[5][i],m) and improves(b,a,j,small[6][j],q):
            f[i],r[j]=m,q
            count+=1
    if not count: return small,0
    return (a,b,w,h,tr,f,r,fg.consistency(f,r,w,h),fg.consistency(r,f,w,h)),count

def mixed_regions(w,h,t):
    left=6+round(t*12)
    foreground={y*w+x for y in range(12,24) for x in range(left,left+12)}
    endpoint={y*w+x for y in range(12,24) for x in range(6,30)}
    return {"foreground":foreground,"vacated_or_future":endpoint-foreground,
            "background":set(range(w*h))-endpoint}

def compare(a,b,w,h,tr,name,seed,truth,binary,out,shift=None):
    base=integer.prepare(a,b,w,h,tr,binary)
    wide=pyramid.prepare(a,b,w,h,tr,binary)
    global_pair=hybrid.prepare(a,b,w,h,tr,binary)
    local=prepare(a,b,w,h,tr,binary)
    expected_pair,count=expected(a,b,w,h,tr,base,wide)
    assert local[:7]==expected_pair[:7]
    for k in (7,8): assert max(abs(u-v) for u,v in zip(local[k],expected_pair[k]))<=2e-12
    admitted=hybrid.chosen(wide) and a!=b
    swapped=prepare(b,a,w,h,tr,binary)
    assert local[5]==swapped[6] and local[6]==swapped[5]
    assert local[7]==swapped[8] and local[8]==swapped[7]
    pairs=(("integer",base),("pyramid",wide),("hybrid",global_pair),("local",local))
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
                for label,ids in mixed_regions(w,h,t).items():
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
        for group,start in (("development",cov.SEED+5000),("heldout",cov.SEED+6000)):
            for seed in range(start,start+6):
                scene=cov.SCENES[seed%len(cov.SCENES)]
                a=tuple(rgb_encode(p,tr) for p in cov.scene(scene,w,h,seed,0.,tr))
                b=tuple(rgb_encode(p,tr) for p in cov.scene(scene,w,h,seed,1.,tr))
                part=compare(a,b,w,h,tr,group+"-"+scene,seed,
                    lambda t:cov.scene(scene,w,h,seed,t,tr),binary,out)
                for row in part: row["group"]=group
                rows.extend(part)
        for group,cases in (("development_large",((1901,(8,0)),(1902,(-12,4)),(1903,(16,-8)))),
                            ("heldout_large",((2901,(-8,-4)),(2902,(12,8)),(2903,(-16,0))))):
            for seed,shift in cases:
                a,b,truth=pyramid.translated(w,h,tr,seed,*shift)
                part=compare(a,b,w,h,tr,group,seed,truth,binary,out,shift)
                for row in part: row["group"]=group
                rows.extend(part)
        for seed in (3901,3902,4901,4902):
            a,b,truth=hybrid.mixed(w,h,tr,seed)
            part=compare(a,b,w,h,tr,"mixed",seed,truth,binary,out)
            for row in part: row["group"]="mixed"
            rows.extend(part)
    summaries=[]
    for tr in TRANSFERS:
        for group in ("development","heldout","development_large","heldout_large","mixed"):
            for mode in ("integer","pyramid","hybrid","local"):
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
                print("RGB_LOCAL",json.dumps(summary,sort_keys=True),flush=True)
    assert len(rows)==528
    (out/"report.json").write_text(json.dumps({"schema":1,"results":rows,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    args=parser.parse_args()
    run(args.binary,args.out)
