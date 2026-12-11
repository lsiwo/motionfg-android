"""Offline asymmetric source visibility candidate; no depth or truth inputs."""
import math

MIN_COVER=.75
MAX_COVER=1.25
MIN_RELIABILITY=.15
MAX_WEAK_RELIABILITY=.03
MAX_SPREAD=.10
MIN_DISAGREEMENT=.12
BLEND=.5


def evidence(frame,field,reliability,w,h,t,maximum,decode):
    n=w*h
    coverage=[0.]*n;quality=[0.]*n
    low=[[maximum]*3 for _ in range(n)];high=[[0]*3 for _ in range(n)]
    code=[[0.]*3 for _ in range(n)];linear=[[0.]*3 for _ in range(n)]
    for i,((dx,dy,_),rel,p) in enumerate(zip(field,reliability,frame)):
        y,x=divmod(i,w)
        u,v=x+t*dx,y+t*dy
        ix,iy=math.floor(u),math.floor(v)
        fx,fy=u-ix,v-iy
        color=decode(p)
        for xx,yy,g in ((ix,iy,(1-fx)*(1-fy)),(ix+1,iy,fx*(1-fy)),
                        (ix,iy+1,(1-fx)*fy),(ix+1,iy+1,fx*fy)):
            if g<=0 or not (0<=xx<w and 0<=yy<h):continue
            j=yy*w+xx
            coverage[j]+=g;quality[j]+=g*rel
            for c in range(3):
                low[j][c]=min(low[j][c],p[c]);high[j][c]=max(high[j][c],p[c])
                code[j][c]+=g*p[c];linear[j][c]+=g*color[c]
    result=[]
    for i,z in enumerate(coverage):
        if z==0:result.append(None);continue
        result.append((z,quality[i]/z,max(b-a for a,b in zip(low[i],high[i]))/maximum,
                       tuple(v/z/maximum for v in code[i]),tuple(v/z for v in linear[i])))
    return result


def trusted(e):
    return e is not None and MIN_COVER<=e[0]<=MAX_COVER and e[1]>=MIN_RELIABILITY and e[2]<=MAX_SPREAD


def choose(a,b):
    if a is None or b is None:return None
    if trusted(a) and b[1]<=MAX_WEAK_RELIABILITY:strong,weak=a,b
    elif trusted(b) and a[1]<=MAX_WEAK_RELIABILITY:strong,weak=b,a
    else:return None
    if max(abs(x-y) for x,y in zip(strong[3],weak[3]))<MIN_DISAGREEMENT:return None
    return strong[4]


def reconstruct(pair,t,baseline,maximum,decode,encode):
    a,b,w,h,tr,f,r,fc,rc=pair
    n=w*h
    if not 0<t<1 or maximum not in (255,1023) or w<1 or h<1 or n>4096 or any(len(x)!=n for x in (a,b,f,r,fc,rc,baseline)):
        raise ValueError('Invalid visibility input')
    if a==b:return baseline,()
    sa=evidence(a,f,fc,w,h,t,maximum,decode)
    sb=evidence(b,r,rc,w,h,1-t,maximum,decode)
    out=list(baseline);admitted=[]
    for i,(p,q) in enumerate(zip(sa,sb)):
        color=choose(p,q)
        if color is None:continue
        admitted.append(i)
        out[i]=encode(tuple((1-BLEND)*x+BLEND*y for x,y in zip(decode(baseline[i]),color)))
    return tuple(out),tuple(admitted)


def self_test():
    for tr,m in (('sRGB',255),('PQ',1023)):
        red=(m,0,0);blue=(0,0,m)
        a=(red,)*3;b=(blue,)*3
        f=[(0,0,1.)]*3;r=[(1,0,0.),(0,0,0.),(-1,0,0.)]
        pair=(a,b,3,1,tr,f,r,[.5]*3,[0.]*3)
        baseline=(blue,)*3
        decode=lambda p:tuple(x/m for x in p)
        encode=lambda p:tuple(round(x*m) for x in p)
        out,mask=reconstruct(pair,.5,baseline,m,decode,encode)
        assert mask==(0,1,2) and out==((round(m/2),0,round(m/2)),)*3
        rev=(b,a,3,1,tr,r,f,[0.]*3,[.5]*3)
        assert reconstruct(rev,.5,baseline,m,decode,encode)==(out,mask)
        assert reconstruct((*pair[:8],[.5]*3),.5,baseline,m,decode,encode)==(baseline,())
        assert reconstruct((*pair[:7],[0.]*3,[0.]*3),.5,baseline,m,decode,encode)==(baseline,())
        assert reconstruct((a,a,*pair[2:]),.5,baseline,m,decode,encode)==(baseline,())
        ev=(1.,.5,0.,(1.,0.,0.),(1.,0.,0.))
        weak=(1.,0.,0.,(0.,0.,1.),(0.,0.,1.))
        assert choose(ev,None) is None
        assert choose((2.,*ev[1:]),weak) is None
        assert choose((*ev[:2],.2,*ev[3:]),weak) is None
        assert choose(ev,(*weak[:3],ev[3],ev[4])) is None
        assert choose(ev,weak)==ev[4]
        try:reconstruct(pair,1.,baseline,m,decode,encode)
        except ValueError:pass
        else:raise AssertionError('Invalid phase accepted')
    print('RGB_VISIBILITY: 22 fixture checks passed',flush=True)


if __name__=='__main__':self_test()
