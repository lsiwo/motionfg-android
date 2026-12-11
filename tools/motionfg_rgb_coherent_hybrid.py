"""Offline local/global consensus for the coherent translation candidate."""
import math

MIN_RELIABILITY = .05
CONFLICT_RELIABILITY = .15
MIN_SUPPORT = .75
MAX_VECTOR_DELTA = .75
BLEND = .5


def support(field, reliability, w, h, x, y, dx, dy):
    if not (0 <= x <= w-1 and 0 <= y <= h-1):
        return False
    ix, iy = math.floor(x), math.floor(y)
    fx, fy = x-ix, y-iy
    total = 0.
    for ox, oy, weight in ((0,0,(1-fx)*(1-fy)), (1,0,fx*(1-fy)),
                           (0,1,(1-fx)*fy), (1,1,fx*fy)):
        if weight <= 0:
            continue
        j = (iy+oy)*w+ix+ox
        u,v,_ = field[j]
        rel = reliability[j]
        near = max(abs(u-dx),abs(v-dy)) <= MAX_VECTOR_DELTA
        if not near and rel >= CONFLICT_RELIABILITY:
            return False
        if near and rel >= MIN_RELIABILITY:
            total += weight
    return total >= MIN_SUPPORT


def reconstruct(pair,t,baseline,candidate,shift,decode,encode):
    a,b,w,h,tr,f,r,fc,rc = pair
    if not 0<t<1 or len(baseline)!=w*h or len(candidate)!=w*h:
        raise ValueError('Invalid hybrid phase or geometry')
    counts = dict(proposed=0,admitted=0,changed=0)
    if shift is None:
        if candidate!=baseline:
            raise ValueError('Candidate changed without shift')
        return baseline,counts
    dx,dy = (v/8 for v in shift)
    out = list(baseline)
    for i,(p,q) in enumerate(zip(baseline,candidate)):
        if p==q:
            continue
        counts['proposed']+=1
        y,x = divmod(i,w)
        if not support(f,fc,w,h,x-t*dx,y-t*dy,dx,dy):
            continue
        if not support(r,rc,w,h,x+(1-t)*dx,y+(1-t)*dy,-dx,-dy):
            continue
        counts['admitted']+=1
        u,v=decode(p),decode(q)
        out[i]=encode(tuple((1-BLEND)*c+BLEND*d for c,d in zip(u,v)))
        counts['changed']+=int(out[i]!=p)
    return tuple(out),counts


def self_test():
    for tr,maximum in (('sRGB',255),('PQ',1023)):
        w=h=5;n=w*h;i=12
        a=((0,0,0),)*n;b=((1,0,0),)*n
        f=[(1,0,1.) if x%w<w-1 else (0,0,0.) for x in range(n)]
        r=[(-1,0,1.) if x%w else (0,0,0.) for x in range(n)]
        rel=[.5]*n
        pair=(a,b,w,h,tr,f,r,rel,rel)
        base=((0,0,0),)*n
        candidate=list(base);candidate[i]=(maximum,0,0);candidate=tuple(candidate)
        decode=lambda p:tuple(v/maximum for v in p)
        encode=lambda p:tuple(round(v*maximum) for v in p)
        out,d=reconstruct(pair,.5,base,candidate,(9,0),decode,encode)
        assert d==dict(proposed=1,admitted=1,changed=1)
        assert out[i]==(round(maximum*.5),0,0)
        assert all(out[j]==base[j] for j in range(n) if j!=i)
        rev=(b,a,w,h,tr,r,f,rel,rel)
        assert reconstruct(rev,.5,base,candidate,(-9,0),decode,encode)==(out,d)
        weak=[0.]*n
        assert reconstruct((*pair[:8],weak),.5,base,candidate,(9,0),decode,encode)==(base,dict(proposed=1,admitted=0,changed=0))
        conflict=r.copy();conflict[12]=(0,0,1.)
        assert reconstruct((*pair[:6],conflict,rel,rel),.5,base,candidate,(9,0),decode,encode)[0]==base
        assert reconstruct(pair,.5,base,base,None,decode,encode)==(base,dict(proposed=0,admitted=0,changed=0))
        try:reconstruct(pair,.5,base,candidate,None,decode,encode)
        except ValueError:pass
        else:raise AssertionError('Missing shift accepted')
    print('RGB_COHERENT_HYBRID: 16 checks passed',flush=True)


if __name__=='__main__':self_test()
