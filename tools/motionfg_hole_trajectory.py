#!/usr/bin/env python3
"""Offline gather-hole recovery using nearby supported trajectories.

Only pixels with neither valid original warp are eligible. The source pair
and original masks remain immutable. No recursive fill or oracle inputs.
"""
from __future__ import annotations

import math
import motionfg_neural_fg as fg
import motionfg_pull_fusion as pull


def valid_warp(field, mask, x, y, fraction, w, h, gw, gh):
    dx, dy, confidence = pull.sample_flow(field, x, y, gw, gh, True)
    taps, _ = pull.grid_taps(x, y, gw, gh)
    reliability = confidence * sum(mask[i] * v for i, v in taps)
    return (reliability > 1e-5 and 0 <= x-fraction*dx <= w-1
            and 0 <= y-fraction*dy <= h-1)


def recover(pair, x, y, t):
    a,b,w,h,gw,gh,f,r,ma,mb = pair
    if valid_warp(f,ma,x,y,t,w,h,gw,gh) or valid_warp(r,mb,x,y,1-t,w,h,gw,gh):
        return None
    _, center = pull.grid_taps(x,y,gw,gh)
    cy,cx=divmod(center,gw)
    donors=[]
    for yy in range(max(0,cy-1),min(gh,cy+2)):
        for xx in range(max(0,cx-1),min(gw,cx+2)):
            i=yy*gw+xx
            for field,mask,sign in ((f,ma,1),(r,mb,-1)):
                dx,dy,conf=field[i]
                q=conf*mask[i]
                if q>=.08:
                    donors.append((sign*dx,sign*dy,q,i,sign))
    best=None
    for dx,dy,q,i,sign in donors:
        # Require support from two different tiles, not duplicated directions
        # of the same tile. Reject unsupported extrapolation and image edges.
        support={j for ux,uy,_,j,_ in donors if math.hypot(dx-ux,dy-uy)<=.75}
        if len(support)<2:
            continue
        ax,ay=x-t*dx,y-t*dy
        bx,by=x+(1-t)*dx,y+(1-t)*dy
        if not (1<=ax<=w-2 and 1<=ay<=h-2 and 1<=bx<=w-2 and 1<=by<=h-2):
            continue
        error=sum(abs(pull.gather(a,ax+u,ay+v,w,h)-pull.gather(b,bx+u,by+v,w,h))
                  for v in (-1,0,1) for u in (-1,0,1))/9
        # The endpoint patches themselves must agree; no synthetic pixels
        # are used to invent a missing surface or to propagate a prior fill.
        if error>.08:
            continue
        score=(error,-len(support),-q,math.hypot(dx,dy),dx,dy)
        if best is None or score<best[0]:
            left=pull.gather(a,ax,ay,w,h);right=pull.gather(b,bx,by,w,h)
            if abs(left-right)<=.08:
                best=score,fg.code((1-t)*left+t*right)
    return None if best is None else best[1]


def render(pair, phase):
    if not math.isfinite(phase) or not 0<=phase<=1:
        raise ValueError('Invalid phase')
    base=pull.render(pair,None,phase)
    a,b,w,h,*_=pair
    if phase in (0,1) or a==b:
        return base
    out=bytearray(base)
    t=pull.clamp(phase,.001,.999)
    for i in range(w*h):
        y,x=divmod(i,w)
        candidate=recover(pair,x,y,t)
        if candidate is not None:
            out[i]=candidate
    return bytes(out)
