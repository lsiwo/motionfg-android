#!/usr/bin/env python3
"""Independent RGB temporal AA reference; known integer motion and jitter.

SDR sRGB/Rec.709 and HDR PQ/Rec.2020 are separate synthetic contracts.
No true scene radiance, layer mask or supersampled reference enters the filter.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import hashlib
import json
import math
from pathlib import Path
from statistics import mean
import struct

from motionfg_temporal_aa import JITTER, MAX_HISTORY, MAX_GAP_NS, layer_contains, revealed_mask

MODES=("original","encoded","linear","guarded")
TRANSFERS=("sRGB","PQ")
SCENES=("color_edges","fine_lines","camera_pan","moving_layer","highlights","cut")
MAX_PIXELS=65536
LUMA={"sRGB":(.2126,.7152,.0722),"PQ":(.2627,.6780,.0593)}
MAX_CODE={"sRGB":255,"PQ":1023}


def clamp(v,lo=0.,hi=1.):
    return min(hi,max(lo,v))


def decode(v,transfer):
    v=clamp(v)
    if transfer=="sRGB":
        return v/12.92 if v<=.04045 else ((v+.055)/1.055)**2.4
    t=v**(1/78.84375)
    return (max(t-.8359375,0)/max(18.8515625-18.6875*t,.0001))**(1/.1593017578125)


def encode(v,transfer):
    v=clamp(v)
    if transfer=="sRGB":
        return 12.92*v if v<=.0031308 else 1.055*v**(1/2.4)-.055
    t=v**.1593017578125
    return ((.8359375+18.8515625*t)/(1+18.6875*t))**78.84375


def rgb_decode(p,transfer):
    return tuple(decode(v/MAX_CODE[transfer],transfer) for v in p)


def rgb_encode(p,transfer):
    return tuple(round(clamp(encode(v,transfer))*MAX_CODE[transfer]) for v in p)


def signal(p,transfer):
    return tuple(v/MAX_CODE[transfer] for v in p)


def luma(p,transfer):
    return sum(a*b for a,b in zip(p,LUMA[transfer]))


def distance(a,b,transfer):
    # Signal-domain heuristic only, not a standardized perceptual metric.
    la,lb=luma(a,transfer),luma(b,transfer)
    chroma=max(abs((x-la)-(y-lb)) for x,y in zip(a,b))
    return max(abs(la-lb),.75*chroma)


def neighborhood(pixels,w,h,x,y):
    return [pixels[j*w+i] for j in range(max(0,y-1),min(h,y+2))
            for i in range(max(0,x-1),min(w,x+2))]


def centroid(pixels):
    return tuple(mean(p[c] for p in pixels) for c in range(3))


def clip_ray(current,history,lo,hi):
    """Single blend coefficient for all channels, not independent RGB clips."""
    a=1.
    for c,h,l,u in zip(current,history,lo,hi):
        if h>u and h>c:
            a=min(a,(u-c)/(h-c))
        elif h<l and h<c:
            a=min(a,(l-c)/(h-c))
    a=clamp(a)
    return tuple(c+a*(h-c) for c,h in zip(current,history)),a


@dataclass(frozen=True)
class Frame:
    pixels: tuple
    timestamp_ns: int
    epoch: int
    phase: int
    dx: int=0
    dy: int=0


class ColorAA:
    def __init__(self,w,h,transfer,mode):
        if (type(w) is not int or type(h) is not int or w<1 or h<1
                or w*h>MAX_PIXELS or transfer not in TRANSFERS or mode not in MODES):
            raise ValueError("Invalid RGB AA geometry/transfer/mode")
        self.w,self.h,self.transfer,self.mode=w,h,transfer,mode
        self.last=None
        self.values=None
        self.counts=None

    def process(self,frame):
        w,h,tr=self.w,self.h,self.transfer
        maximum=MAX_CODE[tr]
        if (not isinstance(frame,Frame) or not isinstance(frame.pixels,tuple)
                or len(frame.pixels)!=w*h
                or any(not isinstance(p,tuple) or len(p)!=3 or
                       any(type(v) is not int or not 0<=v<=maximum for v in p)
                       for p in frame.pixels)
                or type(frame.timestamp_ns) is not int or frame.timestamp_ns<0
                or type(frame.phase) is not int or not 0<=frame.phase<len(JITTER)
                or type(frame.dx) is not int or type(frame.dy) is not int):
            raise ValueError("Invalid RGB frame")
        last=self.last
        reset=(last is None or frame.epoch!=last.epoch
               or not 0<frame.timestamp_ns-last.timestamp_ns<=MAX_GAP_NS
               or abs(frame.dx)>=w or abs(frame.dy)>=h)
        encoded=[signal(p,tr) for p in frame.pixels]
        linear=[rgb_decode(p,tr) for p in frame.pixels]
        current=encoded if self.mode=="encoded" else linear
        values=current.copy()
        counts=[1]*(w*h)
        output=list(frame.pixels)
        diag={"reset":reset,"reused":0,"rejected":0,"clipped":0,"outside":0}
        if self.mode!="original" and not reset and frame.phase!=last.phase:
            old_signal=[signal(p,tr) for p in last.pixels]
            for y in range(h):
                for x in range(w):
                    i=y*w+x
                    px,py=x+frame.dx,y+frame.dy
                    if not (0<=px<w and 0<=py<h):
                        diag["outside"]+=1
                        continue
                    j=py*w+px
                    old=self.values[j]
                    n=min(self.counts[j],MAX_HISTORY-1)
                    if self.mode=="guarded":
                        now=neighborhood(encoded,w,h,x,y)
                        prev=neighborhood(old_signal,w,h,px,py)
                        # Shared luma/chroma gate; spread accommodates jitter.
                        cn,cp=centroid(now),centroid(prev)
                        spread=max(distance(p,cn,tr) for p in now)
                        spread=max(spread,max(distance(p,cp,tr) for p in prev))
                        if distance(cn,cp,tr)>.07+.25*spread:
                            diag["rejected"]+=1
                            continue
                        # Convert an expanded signal interval to linear bounds.
                        lo=tuple(decode(max(0,min(p[c] for p in now)-.025),tr) for c in range(3))
                        hi=tuple(decode(min(1,max(p[c] for p in now)+.025),tr) for c in range(3))
                        old,alpha=clip_ray(current[i],old,lo,hi)
                        if alpha<1.-1e-9:
                            diag["clipped"]+=1
                            n=min(n,2)
                    values[i]=tuple((n*a+b)/(n+1) for a,b in zip(old,current[i]))
                    counts[i]=n+1
                    if values[i]!=current[i]:
                        output[i]=(tuple(round(clamp(v)*maximum) for v in values[i])
                                   if self.mode=="encoded" else rgb_encode(values[i],tr))
                    diag["reused"]+=1
        self.last,self.values,self.counts=frame,values,counts
        return tuple(output),diag


def radiance(name,x,y,t,tr):
    # Linear display-light values. SDR normalized to reference white,
    # PQ normalized to 10000 nits; synthetic RGB primaries only.
    a,b=(.72,.035,.16),(.025,.52,.78)
    if tr=="PQ":
        a,b=(.11,.0015,.024),(.001,.08,.19)
    if name=="color_edges":
        return a if x>7.23+.62*y else b
    if name=="fine_lines":
        return a if (x+.41*y)%3.7<.6 or (y-.23*x)%5.1<.52 else b
    if name=="camera_pan":
        u=x+t
        k=.5 if tr=="sRGB" else .13
        return tuple(k*(.51+.45*math.sin(1.2*u+.52*y+c*2.1)) for c in range(3))
    if name=="moving_layer":
        if layer_contains(x,y,t):
            return a
        u=x+t
        k=.35 if tr=="sRGB" else .055
        return tuple(k*(.55+.4*math.cos(.71*u+.37*y+c*1.6)) for c in range(3))
    if name=="highlights":
        center=12+.3*t
        if (x-center)**2+(y-9)**2<6.2:
            return (1.,.72,.31) if tr=="sRGB" else (.4,.21,.07)
        return (.018,.04,.06) if tr=="sRGB" else (.0005,.001,.002)
    if name=="cut":
        return a if t<6 else b
    raise ValueError("Unknown scene")


def render(name,w,h,t,phase,tr):
    jx,jy=JITTER[phase]
    raw=tuple(rgb_encode(radiance(name,x+jx,y+jy,t,tr),tr)
              for y in range(h) for x in range(w))
    # Integrate in linear light independently of reconstruction.
    truth=tuple(centroid([radiance(name,x+(a+.5)/8,y+(b+.5)/8,t,tr)
                          for b in range(8) for a in range(8)])
                for y in range(h) for x in range(w))
    return raw,truth


def packed(pixels,tr):
    if tr=="sRGB":
        return bytes(v for p in pixels for v in p)
    return b"".join(struct.pack(">H",v) for p in pixels for v in p)


def save(path,pixels,w,h,tr):
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_bytes(f"P6\n{w} {h}\n{MAX_CODE[tr]}\n".encode("ascii")+packed(pixels,tr))


def metrics(truth,output,tr,previous_truth=None,previous_output=None,mask=()):
    decoded=[rgb_decode(p,tr) for p in output]
    errors=[abs(a-b) for p,q in zip(truth,decoded) for a,b in zip(p,q)]
    luma_error=[abs(luma(p,tr)-luma(q,tr)) for p,q in zip(truth,decoded)]
    result={"linear_rgb_mae":mean(errors),"linear_luma_mae":mean(luma_error),
            "linear_rgb_rmse":math.sqrt(mean(e*e for e in errors)),
            "signal_rgb_mae":mean(abs(a-b)/MAX_CODE[tr]
                                  for p,q in zip(truth,output) for a,b in zip(rgb_encode(p,tr),q)),
            "revealed_rgb_mae":mean(abs(truth[i][c]-decoded[i][c])
                                    for i in mask for c in range(3)) if mask else None}
    if previous_truth is not None:
        prev=[rgb_decode(p,tr) for p in previous_output]
        result["temporal_linear_delta_mae"]=mean(abs((q[c]-p[c])-(b[c]-a[c]))
                    for a,b,p,q in zip(previous_truth,truth,prev,decoded) for c in range(3))
    if tr=="PQ":
        result["luma_mae_nits"]=result["linear_luma_mae"]*10000
    return result


def evaluate(out=None):
    w,h=32,24
    results=[]
    for tr in TRANSFERS:
        for name in SCENES:
            engines={mode:ColorAA(w,h,tr,mode) for mode in MODES}
            prev_truth=None
            prev_outputs={}
            for t in range(12):
                phase=t%len(JITTER)
                raw,truth=render(name,w,h,t,phase,tr)
                frame=Frame(raw,t*16_000_000,1+int(name=="cut" and t>=6),
                            phase,int(t>0 and name in ("camera_pan","moving_layer")))
                mask=revealed_mask(name,w,h,t)
                if out is not None:
                    prefix=out/tr/name/f"{t:02}"
                    save(prefix/"reference.ppm",tuple(rgb_encode(p,tr) for p in truth),w,h,tr)
                for mode,engine in engines.items():
                    output,d=engine.process(frame)
                    if d["reset"]:
                        assert output==raw
                    row={"transfer":tr,"scene":name,"frame":t,"mode":mode,
                         "output_sha256":hashlib.sha256(packed(output,tr)).hexdigest(),
                         "diagnostics":d}
                    row.update(metrics(truth,output,tr,None if d["reset"] else prev_truth,
                                       prev_outputs.get(mode),mask))
                    results.append(row)
                    prev_outputs[mode]=output
                    if out is not None:
                        save(prefix/(mode+".ppm"),output,w,h,tr)
                prev_truth=truth
    summaries=[]
    for tr in TRANSFERS:
        for name in SCENES:
            for mode in MODES:
                rows=[r for r in results if r["transfer"]==tr and r["scene"]==name and r["mode"]==mode]
                summary={"transfer":tr,"scene":name,"mode":mode,"count":len(rows)}
                for k in ("linear_rgb_mae","linear_luma_mae","linear_rgb_rmse",
                          "signal_rgb_mae","revealed_rgb_mae","temporal_linear_delta_mae","luma_mae_nits"):
                    vals=[r[k] for r in rows if r.get(k) is not None]
                    if vals:
                        summary[k]=mean(vals)
                for k in ("reused","rejected","clipped","outside"):
                    summary[k]=sum(r["diagnostics"][k] for r in rows)
                summaries.append(summary)
    return {"schema":1,"source_size":[w,h],"results":results,"summaries":summaries}


def self_test():
    for tr in TRANSFERS:
        for v in (0.,.0001,.01,.25,.5,1.):
            assert abs(decode(encode(v,tr),tr)-v)<1e-7
        maxcode=MAX_CODE[tr]
        w,h=8,6
        black=((0,0,0),)*(w*h)
        white=((maxcode,maxcode,maxcode),)*(w*h)
        for mode in MODES:
            e=ColorAA(w,h,tr,mode)
            constant=((maxcode//3,maxcode//2,maxcode//4),)*(w*h)
            for t in range(12):
                out,_=e.process(Frame(constant,t*16_000_000,1,t%8))
                assert out==constant
            assert max(e.counts)<=MAX_HISTORY
            out,d=e.process(Frame(white,200_000_000,2,4))
            assert out==white and d["reset"]
        for mode in ("encoded","linear"):
            e=ColorAA(w,h,tr,mode)
            e.process(Frame(black,0,1,0))
            out,_=e.process(Frame(white,16_000_000,1,1))
            expected=(maxcode/2 if mode=="encoded" else encode(.5,tr)*maxcode)
            assert abs(out[0][0]-expected)<=.5+1e-9
        # Construct equal weighted signal luma but very different chroma.
        red=(1.,0.,0.)
        green=(0.,LUMA[tr][0]/LUMA[tr][1],0.)
        assert abs(luma(red,tr)-luma(green,tr))<1e-9
        assert distance(red,green,tr)>.5
        e=ColorAA(w,h,tr,"guarded")
        red_codes=tuple(round(v*maxcode) for v in red)
        green_codes=tuple(round(v*maxcode) for v in green)
        e.process(Frame((red_codes,)*(w*h),0,1,0))
        out,d=e.process(Frame((green_codes,)*(w*h),16_000_000,1,1))
        assert out==(green_codes,)*(w*h) and d["rejected"]==w*h
    clipped,a=clip_ray((.2,.3,.4),(.8,.9,.1),(.1,.2,.3),(.5,.8,.7))
    assert abs(a-1/3)<1e-8
    assert all(abs((h-c)*a-(o-c))<1e-9 for c,h,o in zip((.2,.3,.4),(.8,.9,.1),clipped))
    print("MotionFG RGB temporal AA self-test passed: SDR/PQ, linear midpoint, constant preservation, chromatic rejection, shared clipping and reset.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test",action="store_true")
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    if args.self_test:
        self_test()
    if args.out:
        args.out.mkdir(parents=True,exist_ok=True)
        report=evaluate(args.out)
        assert len(report["results"])==576
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        for r in report["summaries"]:
            print("RGB_TEMPORAL_AA",json.dumps(r,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
