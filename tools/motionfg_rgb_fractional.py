#!/usr/bin/env python3
"""Verify exact-cost RGB fractional refinement and compare same-input reconstruction."""
from __future__ import annotations
import argparse
import json
import math
from pathlib import Path
import struct
import subprocess
from statistics import mean

import motionfg_rgb_coverage as cov
import motionfg_rgb_motion as integer
from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,metrics,rgb_encode,save

def sample64(p,w,h,x8,y8):
    x,u=divmod(x8,8)
    y,v=divmod(y8,8)
    xx,yy=min(x+1,w-1),min(y+1,h-1)
    ids=(y*w+x,y*w+xx,yy*w+x,yy*w+xx)
    weights=((8-u)*(8-v),u*(8-v),(8-u)*v,u*v)
    return tuple(sum(q*p[i][c] for i,q in zip(ids,weights)) for c in range(3))

def cost(a,b,w,h,i,dx,dy):
    y,x=divmod(i,w)
    if abs(dx)>32 or abs(dy)>32: return None
    total=0
    for yy in range(max(0,y-1),min(h,y+2)):
        for xx in range(max(0,x-1),min(w,x+2)):
            tx,ty=8*xx+dx,8*yy+dy
            if not (0<=tx<=8*(w-1) and 0<=ty<=8*(h-1)): return None
            p=sample64(b,w,h,tx,ty)
            total+=sum(abs(64*v-q) for v,q in zip(a[yy*w+xx],p))
    return total

def oracle(a,b,w,h,i,seed):
    sx,sy,c=seed
    sx,sy=sx*8,sy*8
    best=(sx,sy)
    score=cost(a,b,w,h,i,*best)
    if c<=0: return best
    for step in (2,1):
        cx,cy=best if step==1 else (sx,sy)
        radius=1 if step==1 else 4
        for j in range(-radius,radius+1):
            for k in range(-radius,radius+1):
                dx,dy=cx+k*step,cy+j*step
                if abs(dx-sx)>8 or abs(dy-sy)>8: continue
                v=cost(a,b,w,h,i,dx,dy)
                if v is not None and v<score:
                    best,score=(dx,dy),v
    return best

def prepare(a,b,w,h,tr,binary):
    maximum=MAX_CODE[tr]
    raw=struct.pack(">IIH",w,h,maximum)+b"".join(struct.pack(">HHH",*p) for p in a+b)
    proc=subprocess.run([str(Path(binary).resolve()),"--rgb-fractional"],input=raw,
                        capture_output=True,check=True,timeout=30)
    n=w*h
    if len(proc.stdout)!=48*n: raise ValueError("Invalid native output length")
    f,r,fc,rc=[],[],[],[]
    for k,(dx,dy,c,rel) in enumerate(struct.iter_unpack(">iidd",proc.stdout)):
        y,x=divmod(k%n,w)
        if not (-32<=dx<=32 and -32<=dy<=32 and 0<=8*x+dx<=8*(w-1)
                and 0<=8*y+dy<=8*(h-1) and math.isfinite(c) and 0<=c<=1
                and math.isfinite(rel) and 0<=rel<=1):
            raise ValueError("Invalid fractional evidence")
        (f if k<n else r).append((dx/8,dy/8,c))
        (fc if k<n else rc).append(rel)
    return a,b,w,h,tr,f,r,fc,rc

def cycle(field,other,w,h):
    out=[]
    for i,(dx,dy,c) in enumerate(field):
        y,x=divmod(i,w)
        u,v=x+dx,y+dy
        ix,iy=math.floor(u),math.floor(v)
        xx,yy=min(ix+1,w-1),min(iy+1,h-1)
        fx,fy=u-ix,v-iy
        ids=(iy*w+ix,iy*w+xx,yy*w+ix,yy*w+xx)
        weights=((1-fx)*(1-fy),fx*(1-fy),(1-fx)*fy,fx*fy)
        bx,by,bc=(sum(q*other[j][k] for j,q in zip(ids,weights)) for k in range(3))
        out.append(c*bc/(1+(dx+bx)**2+(dy+by)**2))
    return out

def verify_pair(a,b,w,h,tr,base,refined,full=False):
    changed=0
    for k,left,right in ((5,a,b),(6,b,a)):
        for i,(seed,m) in enumerate(zip(base[k],refined[k])):
            assert seed[2]==m[2]
            before=cost(left,right,w,h,i,seed[0]*8,seed[1]*8)
            dx,dy=round(m[0]*8),round(m[1]*8)
            after=cost(left,right,w,h,i,dx,dy)
            assert before is not None and after is not None and after<=before
            if (dx,dy)!=(seed[0]*8,seed[1]*8):
                assert after<before
                changed+=1
            if full: assert (dx,dy)==oracle(left,right,w,h,i,seed)
    for k,other,rel in ((5,6,7),(6,5,8)):
        expected=cycle(refined[k],refined[other],w,h)
        assert max(abs(a-b) for a,b in zip(expected,refined[rel]))<=2e-12
    return changed

def run(binary,out):
    out.mkdir(parents=True,exist_ok=True)
    rows=[]
    changed=0
    # A small independent oracle checks every selected candidate.
    for tr in TRANSFERS:
        w,h=8,6
        maximum=MAX_CODE[tr]
        b=tuple(((i*73+i*i*19)%maximum,(i*31+i*i*7)%maximum,(i*17+i*i*13)%maximum)
                for i in range(w*h))
        a=tuple(tuple((v+32)//64 for v in sample64(b,w,h,
                    min(8*(w-1),8*(i%w)+3),min(8*(h-1),8*(i//w)+2))) for i in range(w*h))
        base=integer.prepare(a,b,w,h,tr,binary)
        refined=prepare(a,b,w,h,tr,binary)
        changed+=verify_pair(a,b,w,h,tr,base,refined,True)
    if not changed: raise AssertionError("No fractional correction exercised")
    print("RGB_FRACTIONAL_PARITY",json.dumps({"oracle_vectors":192,"changed_vectors":changed}),flush=True)
    for raw in (b"",struct.pack(">IIH",1,1,255)+bytes(11),struct.pack(">IIH",1,1,255)+bytes(13),
                struct.pack(">IIH",65,65,1023)):
        p=subprocess.run([str(Path(binary).resolve()),"--rgb-fractional"],input=raw,capture_output=True,timeout=30)
        assert p.returncode!=0 and not p.stdout
    for tr in TRANSFERS:
        w,h=40,28
        for seed in range(cov.SEED+4000,cov.SEED+4006):
            name=cov.SCENES[seed%len(cov.SCENES)]
            a=tuple(rgb_encode(p,tr) for p in cov.scene(name,w,h,seed,0.,tr))
            b=tuple(rgb_encode(p,tr) for p in cov.scene(name,w,h,seed,1.,tr))
            base=integer.prepare(a,b,w,h,tr,binary)
            refined=prepare(a,b,w,h,tr,binary)
            corrected=verify_pair(a,b,w,h,tr,base,refined)
            previous={}
            prev_truth=None
            for t in cov.PHASES:
                truth=cov.scene(name,w,h,seed,t,tr)
                prefix=out/tr/name/str(seed)/str(t)
                for mode,pair in (("integer",base),("fractional",refined)):
                    output=cov.render(pair,None,t,"baseline")
                    rows.append({"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                                 "refined_vectors":corrected,**metrics(truth,output,tr,prev_truth,previous.get(mode))})
                    previous[mode]=output
                    save(prefix/(mode+".ppm"),output,w,h,tr)
                save(prefix/"reference.ppm",tuple(rgb_encode(p,tr) for p in truth),w,h,tr)
                prev_truth=truth
    summaries=[]
    for tr in TRANSFERS:
        for mode in ("integer","fractional"):
            part=[r for r in rows if r["transfer"]==tr and r["mode"]==mode]
            summary={"transfer":tr,"mode":mode,"count":len(part)}
            for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae","temporal_linear_delta_mae","luma_mae_nits"):
                values=[r[k] for r in part if k in r]
                if values: summary[k]=mean(values)
            summaries.append(summary)
            print("RGB_FRACTIONAL",json.dumps(summary,sort_keys=True),flush=True)
    assert len(rows)==72
    (out/"report.json").write_text(json.dumps({"schema":1,"results":rows,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    args=parser.parse_args()
    run(args.binary,args.out)
