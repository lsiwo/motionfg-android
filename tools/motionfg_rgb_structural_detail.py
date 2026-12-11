"""Offline structural detail alternative and strict-policy rejection diagnostics.

Uses endpoints and estimated fields only, never scene labels or golden truth.
"""
import math

STRICT_RELIABILITY = .8
SUPPORT_RELIABILITY = .05
MOVING_VETO = .15
MIN_SUPPORT = 5
MIN_CONTRAST = .2
STAGES = ("interior", "exact_patch", "contrast_patch", "all_zero",
          "strict_reliability", "strict_no_motion", "structural_support",
          "structural_no_motion")


def projected_motion(f, r, fc, rc, w, h, t, threshold):
    result = set()
    for field, reliability, phase in ((f, fc, t), (r, rc, 1-t)):
        for i, ((dx,dy,_),rel) in enumerate(zip(field,reliability)):
            if (dx==0 and dy==0) or rel<threshold:
                continue
            y,x=divmod(i,w)
            px,py=x+phase*dx,y+phase*dy
            for yy in (math.floor(py), math.floor(py)+1):
                for xx in (math.floor(px), math.floor(px)+1):
                    if 0<=xx<w and 0<=yy<h and abs(xx-px)<1 and abs(yy-py)<1:
                        result.add(yy*w+xx)
    return result


def analyze(pair,t,maximum):
    a,b,w,h,tr,f,r,fc,rc=pair
    if maximum not in (255,1023) or not 0<t<1:
        raise ValueError("Invalid structural detail input")
    counts={stage:0 for stage in STAGES}
    strict=set(); structural=set()
    if a==b:return strict,structural,counts
    equal={i for i in range(w*h) if a[i]==b[i]}
    zero={i for i in range(w*h) if f[i][:2]==(0,0) and r[i][:2]==(0,0)}
    trusted={i for i in zero if min(fc[i],rc[i])>=STRICT_RELIABILITY}
    supported={i for i in zero if min(fc[i],rc[i])>=SUPPORT_RELIABILITY}
    strict_motion=projected_motion(f,r,fc,rc,w,h,t,STRICT_RELIABILITY)
    structural_motion=projected_motion(f,r,fc,rc,w,h,t,MOVING_VETO)
    for y in range(1,h-1):
        for x in range(1,w-1):
            i=y*w+x
            patch={i+dy*w+dx for dy in (-1,0,1) for dx in (-1,0,1)}
            counts["interior"]+=1
            if not patch<=equal:continue
            counts["exact_patch"]+=1
            contrast=max(abs(c-d) for j in patch for c,d in zip(a[i],a[j]))
            if contrast/maximum<MIN_CONTRAST:continue
            counts["contrast_patch"]+=1
            if patch<=zero:
                counts["all_zero"]+=1
                if patch<=trusted:
                    counts["strict_reliability"]+=1
                    if not patch&strict_motion:
                        strict.add(i);counts["strict_no_motion"]+=1
            # Relax unanimity but keep exact 3x3 RGB agreement and a supported
            # stationary center. A lower moving-veto floor is more conservative.
            if i in supported and len(patch&supported)>=MIN_SUPPORT:
                counts["structural_support"]+=1
                if not patch&structural_motion:
                    structural.add(i);counts["structural_no_motion"]+=1
    return strict,structural,counts


def restore(pair,baseline,mask):
    return tuple(pair[0][i] if i in mask else p for i,p in enumerate(baseline))


def self_test():
    for tr,m in (("sRGB",255),("PQ",1023)):
        w,h=5,3
        a=[(0,0,0)]*15
        a[7]=(m,0,0)
        b=a.copy();b[0]=b[4]=(1,0,0)
        f=[(0,0,1.)]*15;r=f.copy()
        rel=[.1]*15
        pair=(tuple(a),tuple(b),w,h,tr,f,r,rel,rel)
        strict,mask,counts=analyze(pair,.5,m)
        assert not strict and mask=={7}
        assert counts["contrast_patch"]==counts["all_zero"]==1
        assert counts["strict_reliability"]==0 and counts["structural_no_motion"]==1
        base=tuple((0,0,m) for _ in a)
        out=restore(pair,base,mask)
        assert out[7]==a[7] and all(out[i]==base[i] for i in range(15) if i!=7)
        strong=[1.]*15
        strict,mask,_=analyze((*pair[:7],strong,strong),.5,m)
        assert strict==mask=={7}
        # Nonzero incoming trajectory blocks restoration even with partial support.
        f2=f.copy();r2=r.copy();fc=rel.copy();rc=rel.copy()
        f2[5]=(4,0,1.);r2[9]=(-4,0,1.);fc[5]=rc[9]=.5
        _,mask,_=analyze((*pair[:5],f2,r2,fc,rc),.5,m)
        assert not mask
        low=[.01]*15
        _,mask,_=analyze((*pair[:7],low,low),.5,m)
        assert not mask
        b2=b.copy();b2[6]=(1,0,0)
        _,mask,_=analyze((pair[0],tuple(b2),*pair[2:]),.5,m)
        assert not mask
    print("RGB_STRUCTURAL_DETAIL: support, veto, exact exterior fixtures passed",flush=True)


if __name__=="__main__":
    self_test()
