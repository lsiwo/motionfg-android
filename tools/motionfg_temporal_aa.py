#!/usr/bin/env python3
"""Independent native-resolution temporal AA reference with known camera motion.

Offline grayscale point-sampled input; an 8x8 supersampled analytic reference
is evaluation-only. This is not a DLAA implementation or screen motion estimator.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import math
from pathlib import Path
from statistics import mean

from motionfg_benchmark import image_metrics, edge_mae, temporal_pair_metrics, write_pgm
from motionfg_spatial_sr import clamp, quantize, digest

JITTER = ((.125,.375),(.625,.875),(.875,.125),(.375,.625),
          (.125,.875),(.625,.375),(.875,.625),(.375,.125))
MODES = ("original","accumulate","guarded")
SCENES = ("static_edges","fine_lines","camera_pan","moving_layer","cut")
MAX_PIXELS = 65536
MAX_HISTORY = len(JITTER)
MAX_GAP_NS = 100_000_000


@dataclass(frozen=True)
class Frame:
    pixels: bytes
    timestamp_ns: int
    epoch: int
    phase: int
    # Current pixel (x,y) reprojects to previous pixel (x+dx,y+dy).
    # Integer camera translation, excluding sampling jitter.
    dx: int = 0
    dy: int = 0


def neighborhood(pixels,w,h,x,y):
    return [pixels[j*w+i] for j in range(max(0,y-1),min(h,y+2))
            for i in range(max(0,x-1),min(w,x+2))]


class TemporalAA:
    def __init__(self,w,h,mode):
        if (type(w) is not int or type(h) is not int or w<1 or h<1
                or w*h>MAX_PIXELS or mode not in MODES):
            raise ValueError("Invalid native AA geometry/mode")
        self.w,self.h,self.mode=w,h,mode
        self.last=None
        self.values=None
        self.counts=None

    def process(self,frame):
        w,h=self.w,self.h
        if (not isinstance(frame,Frame) or not isinstance(frame.pixels,bytes)
                or len(frame.pixels)!=w*h or type(frame.timestamp_ns) is not int
                or frame.timestamp_ns<0 or type(frame.phase) is not int
                or not 0<=frame.phase<len(JITTER)
                or type(frame.dx) is not int or type(frame.dy) is not int):
            raise ValueError("Invalid AA frame contract")
        last=self.last
        reset=(last is None or frame.epoch!=last.epoch
               or not 0<frame.timestamp_ns-last.timestamp_ns<=MAX_GAP_NS
               or abs(frame.dx)>=w or abs(frame.dy)>=h)
        values=list(map(float,frame.pixels))
        counts=[1]*len(values)
        diag={"reset":reset,"reused":0,"outside":0,"local_rejected":0,"clipped":0,
              "same_phase":False}
        if self.mode!="original" and not reset:
            # Repeated jitter is not new supersampling information. Reset
            # conservatively rather than boosting repeated-phase history.
            if frame.phase==last.phase:
                diag["same_phase"]=True
            else:
                for y in range(h):
                    for x in range(w):
                        i=y*w+x
                        px,py=x+frame.dx,y+frame.dy
                        if not (0<=px<w and 0<=py<h):
                            diag["outside"]+=1
                            continue
                        j=py*w+px
                        previous=self.values[j]
                        n=min(self.counts[j],MAX_HISTORY-1)
                        if self.mode=="guarded":
                            now=neighborhood(frame.pixels,w,h,x,y)
                            old=neighborhood(last.pixels,w,h,px,py)
                            avg_now,avg_old=mean(now),mean(old)
                            lo,hi=min(now),max(now)
                            # Neighborhood means distinguish many scene/layer
                            # changes from individual jittered edge samples.
                            # Thresholds are provisional, not calibrated.
                            spread=max(hi-lo,max(old)-min(old))
                            if abs(avg_now-avg_old)>18+.18*spread:
                                diag["local_rejected"]+=1
                                continue
                            # Clamp historical mean to current observed range
                            # with a small quantization/model-error allowance.
                            clipped=clamp(previous,max(0,lo-8),min(255,hi+8))
                            if abs(clipped-previous)>1e-9:
                                diag["clipped"]+=1
                                # A clipped history is less reliable.
                                n=min(n,2)
                            previous=clipped
                        values[i]=(n*previous+frame.pixels[i])/(n+1)
                        counts[i]=n+1
                        diag["reused"]+=1
        self.last=frame
        self.values=values
        self.counts=counts
        return quantize(values),diag


def layer_contains(x,y,t):
    # A separately moving foreground rectangle; known camera vector applies
    # only to background. Layer motion not provided to the algorithm.
    left=5+1.6*t
    return left<=x<left+9.3 and 7.2<=y<17.6


def intensity(name,x,y,t):
    if name=="static_edges":
        return 225 if x>9.15+.63*y else 28
    if name=="fine_lines":
        return 230 if (x+.41*y)%3.7<.6 or (y-.23*x)%5.1<.52 else 27
    if name=="camera_pan":
        u=x+t
        return 128+52*math.sin(1.7*u+.37*y)+45*math.cos(.55*u-1.42*y)
    if name=="moving_layer":
        u=x+t
        bg=70+40*math.sin(.65*u+.4*y)+23*math.cos(1.2*u-.37*y)
        if layer_contains(x,y,t):
            return 225 if (x-.7*y)%3.4<1.6 else 165
        return bg
    if name=="cut":
        return (45+22*math.sin(.65*x+.3*y)) if t<6 else (205+22*math.cos(.4*x-.7*y))
    raise ValueError("Unknown scene")


def render(name,w,h,t,phase):
    jx,jy=JITTER[phase]
    raw=quantize(intensity(name,x+jx,y+jy,t)
                 for y in range(h) for x in range(w))
    # Independent spatial quadrature, not temporal samples or candidate.
    truth=quantize(mean(intensity(name,x+(a+.5)/8,y+(b+.5)/8,t)
                       for b in range(8) for a in range(8))
                   for y in range(h) for x in range(w))
    return raw,truth


def revealed_mask(name,w,h,t):
    if name!="moving_layer" or t==0:
        return []
    # Evaluation only: newly exposed background at center samples. This
    # does not purport to be an exact antialiased fractional coverage mask.
    return [y*w+x for y in range(h) for x in range(w)
            if not layer_contains(x+.5,y+.5,t)
            and layer_contains(x+.5+1,y+.5,t-1)]


def evaluate(out=None):
    w,h=40,28
    results=[]
    for name in SCENES:
        engines={mode:TemporalAA(w,h,mode) for mode in MODES}
        previous_truth=None
        previous_outputs={}
        for t in range(12):
            phase=t%len(JITTER)
            raw,truth=render(name,w,h,t,phase)
            # Known background camera motion and a declared cut epoch.
            dx=1 if t and name in ("camera_pan","moving_layer") else 0
            frame=Frame(raw,t*16_000_000,1+int(name=="cut" and t>=6),phase,dx,0)
            mask=revealed_mask(name,w,h,t)
            if out is not None:
                prefix=out/name/f"{t:02}"
                write_pgm(prefix/"reference.pgm",w,h,truth)
            for mode,engine in engines.items():
                output,diag=engine.process(frame)
                row={"scene":name,"frame":t,"mode":mode,"phase":phase,
                     "epoch":frame.epoch,"camera_offset":[dx,0],
                     "input_sha256":digest(raw),"reference_sha256":digest(truth),
                     "output_sha256":digest(output),**image_metrics(truth,output),
                     "edge_mae":edge_mae(truth,output,w,h),"diagnostics":diag,
                     "revealed_count":len(mask),
                     "revealed_mae":mean(abs(output[i]-truth[i]) for i in mask) if mask else None}
                if previous_truth is not None and not diag["reset"]:
                    row.update(temporal_pair_metrics(previous_truth,truth,
                                                     previous_outputs[mode],output))
                results.append(row)
                previous_outputs[mode]=output
                if out is not None:
                    write_pgm(prefix/(mode+".pgm"),w,h,output)
            previous_truth=truth
    summaries=[]
    for name in SCENES:
        for mode in MODES:
            rows=[r for r in results if r["scene"]==name and r["mode"]==mode]
            s={"scene":name,"mode":mode,"count":len(rows)}
            for key in ("mae","rmse","psnr_db","ssim_global","edge_mae",
                        "temporal_delta_mae","temporal_delta_rmse","revealed_mae"):
                v=[r[key] for r in rows if r.get(key) is not None]
                s[key]=mean(v) if v else None
            s["reused_pixels"]=sum(r["diagnostics"]["reused"] for r in rows)
            s["rejected_pixels"]=sum(r["diagnostics"]["local_rejected"] for r in rows)
            s["clipped_pixels"]=sum(r["diagnostics"]["clipped"] for r in rows)
            summaries.append(s)
    return {"schema":1,"domain":"8-bit grayscale native 1x",
            "source_size":[w,h],"jitter":JITTER,"results":results,"summaries":summaries}


def self_test():
    w,h=12,8
    for mode in MODES:
        engine=TemporalAA(w,h,mode)
        flat=bytes([77])*(w*h)
        for t in range(12):
            output,d=engine.process(Frame(flat,t*16_000_000,1,t%8))
            assert output==flat
        assert max(engine.counts)<=MAX_HISTORY
        # Explicit reset must be byte-exact to newest real input.
        new=bytes([220])*(w*h)
        output,d=engine.process(Frame(new,200_000_000,2,4))
        assert output==new and d["reset"]
        output,d=engine.process(Frame(flat,400_000_000,2,5))
        assert output==flat and d["reset"]
    # Constant-intensity discontinuity without a declared epoch.
    engine=TemporalAA(w,h,"guarded")
    engine.process(Frame(bytes(w*h),0,1,0))
    output,d=engine.process(Frame(bytes([255])*(w*h),16_000_000,1,1))
    assert output==bytes([255])*(w*h)
    assert d["local_rejected"]==w*h
    # Reprojection sign, bounds, and repeated-phase fallback.
    engine=TemporalAA(w,h,"accumulate")
    a=bytes(10*x for y in range(h) for x in range(w))
    b=bytes(10*min(w-1,x+1) for y in range(h) for x in range(w))
    engine.process(Frame(a,0,1,0))
    output,d=engine.process(Frame(b,16_000_000,1,1,1,0))
    assert output==b and d["outside"]==h
    output,d=engine.process(Frame(a,32_000_000,1,1))
    assert output==a and d["same_phase"]
    # Static subpixel samples should reconstruct intermediate intensity,
    # not merely choose a single point sample.
    engine=TemporalAA(w,h,"accumulate")
    engine.process(Frame(bytes(w*h),0,1,0))
    output,_=engine.process(Frame(bytes([200])*(w*h),16_000_000,1,1))
    assert output==bytes([100])*(w*h)
    print("MotionFG native temporal AA self-test passed: static accumulation, reprojection, reset, gap, repeat phase, disocclusion proxy and history bounds.")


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
        assert len(report["results"])==180
        (args.out/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
        for r in report["summaries"]:
            print("TEMPORAL_AA",json.dumps(r,sort_keys=True,allow_nan=False))
    if not args.self_test and args.out is None:
        parser.error("Provide --self-test or --out")


if __name__=="__main__":
    main()
