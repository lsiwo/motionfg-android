"""Experimental motion evidence diagnostic, not a probability or runtime policy."""
import math

THRESHOLDS=(0.,.01,.05,.15,.3,.5)


def clamp(x):
    return min(1.,max(0.,x))


def photometric(contrast,residual,alternative):
    # All arguments normalized RGB code-domain quantities.
    if contrast<=0 or alternative<=residual:return 0.
    return (clamp(contrast/.10)*clamp(1-residual/.04)
            *clamp((alternative-residual)/.025))


def raw_scores(a,b,w,h,maximum,field,cost):
    result=[]
    for i,(dx,dy,_) in enumerate(field):
        y,x=divmod(i,w)
        x8,y8=round(8*dx),round(8*dy)
        patch=[a[yy*w+xx] for yy in range(max(0,y-1),min(h,y+2))
               for xx in range(max(0,x-1),min(w,x+2))]
        contrast=max(max(p[c] for p in patch)-min(p[c] for p in patch)
                     for c in range(3))/maximum
        norm=64*3*len(patch)*maximum
        chosen=cost(a,b,w,h,i,x8,y8)
        rivals=[cost(a,b,w,h,i,x8+ox,y8+oy)
                for ox,oy in ((8,0),(-8,0),(0,8),(0,-8))]
        # Require all four competing offsets, avoiding artificial edge certainty.
        if chosen is None or any(v is None for v in rivals):
            result.append(0.);continue
        result.append(photometric(contrast,chosen/norm,min(rivals)/norm))
    return result


def reciprocal(field,other,raw,other_raw,w,h):
    result=[]
    for i,(dx,dy,_) in enumerate(field):
        y,x=divmod(i,w)
        u,v=x+dx,y+dy
        if not (0<=u<=w-1 and 0<=v<=h-1):
            result.append(0.);continue
        ix,iy=math.floor(u),math.floor(v)
        xx,yy=min(ix+1,w-1),min(iy+1,h-1)
        fx,fy=u-ix,v-iy
        taps=list(zip((iy*w+ix,iy*w+xx,yy*w+ix,yy*w+xx),
                      ((1-fx)*(1-fy),fx*(1-fy),(1-fx)*fy,fx*fy)))
        bx,by=(sum(q*other[j][k] for j,q in taps) for k in (0,1))
        # Weak positive-weight reverse support vetoes a high score.
        support=min(other_raw[j] for j,q in taps if q>0)
        error=math.hypot(dx+bx,dy+by)
        result.append(min(raw[i],support)*clamp(1-error/.75))
    return result


def scores(pair,maximum,cost):
    a,b,w,h,tr,f,r,_,_=pair
    p=raw_scores(a,b,w,h,maximum,f,cost)
    q=raw_scores(b,a,w,h,maximum,r,cost)
    return reciprocal(f,r,p,q,w,h),reciprocal(r,f,q,p,w,h)


def observations(field,old,new,truth):
    if not len(field)==len(old)==len(new)==len(truth):
        raise ValueError("Mismatched confidence audit")
    rows=[]
    for (dx,dy,_),a,b,(tx,ty,region) in zip(field,old,new,truth):
        if not all(math.isfinite(v) for v in (dx,dy,a,b,tx,ty)) or not (0<=a<=1 and 0<=b<=1):
            raise ValueError("Invalid confidence evidence")
        if region!="outside":
            rows.append((math.hypot(dx-tx,dy-ty),a,b))
    return rows


def summarize(rows,source):
    if source not in ("legacy","experimental"):raise ValueError("Unknown evidence source")
    k=1 if source=="legacy" else 2
    result=[]
    for threshold in THRESHOLDS:
        errors=[p[0] for p in rows if p[k]>=threshold]
        n=len(errors);good=sum(e<=.5 for e in errors)
        result.append(dict(threshold=threshold,valid=len(rows),selected=n,
            coverage=n/len(rows) if rows else None,
            epe=sum(errors)/n if n else None,within_half=good,
            precision_half=good/n if n else None))
    return result


def self_test():
    assert photometric(.2,0.,.1)==1.
    assert photometric(0.,0.,.1)==0.
    assert photometric(.2,.01,.01)==0.
    assert photometric(.2,.05,.1)==0.
    f=[(0.,0.,1.)]*4
    assert reciprocal(f,f,[.8]*4,[.6]*4,2,2)==[.6]*4
    r=[(.5,0.,1.)]*4
    assert all(abs(v-.2)<1e-12 for v in reciprocal(f,r,[.8]*4,[.6]*4,2,2))
    assert reciprocal(f,f,[.8]*4,[0.]*4,2,2)==[0.]*4
    rows=observations(f,[.1]*4,[.2]*4,[(0.,0.,"interior")]*3+[(0.,0.,"outside")])
    assert len(rows)==3
    assert summarize(rows,"legacy")[3]["selected"]==0
    assert summarize(rows,"experimental")[3]["precision_half"]==1.
    print("RGB_CONFIDENCE_AUDIT: 10 policy fixtures passed",flush=True)


if __name__=="__main__":self_test()
