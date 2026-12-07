"""Offline overlapping local translation proposals with conservative conflict fallback."""
import math

GRID=8
RADIUS=4
PATCH=3
STRIDE=4
FOOTPRINT=6
MIN_GAIN=.10
MAX_RESIDUAL=.04
MIN_MARGIN=.02
MAX_SPREAD=2  # eighth pixels per component


def sample(frame,w,h,x,y):
    if not (0<=x<=w-1 and 0<=y<=h-1):return None
    ix,iy=math.floor(x),math.floor(y)
    fx,fy=x-ix,y-iy
    xx,yy=min(ix+1,w-1),min(iy+1,h-1)
    a,b,c,d=(frame[i] for i in (iy*w+ix,iy*w+xx,yy*w+ix,yy*w+xx))
    return tuple((1-fy)*((1-fx)*a[k]+fx*b[k])+fy*((1-fx)*c[k]+fx*d[k]) for k in range(3))


def fit(a,b,w,h,maximum,cx,cy):
    points=[(x,y) for y in range(cy-PATCH,cy+PATCH+1,2)
                  for x in range(cx-PATCH,cx+PATCH+1,2)]
    for frame in (a,b):
        if max(max(frame[y*w+x][k] for x,y in points)-min(frame[y*w+x][k] for x,y in points)
               for k in range(3))/maximum<.05:return None
    cache={}
    def cost(p):
        if p not in cache:
            dx,dy=(v/GRID for v in p)
            total=0.
            for x,y in points:
                q=sample(b,w,h,x+dx,y+dy);r=sample(a,w,h,x-dx,y-dy)
                total+=sum(abs(c-d) for c,d in zip(a[y*w+x],q))
                total+=sum(abs(c-d) for c,d in zip(b[y*w+x],r))
            cache[p]=total/(6*len(points)*maximum)
        return cache[p]
    coarse=sorted(((x*GRID,y*GRID) for y in range(-RADIUS,RADIUS+1)
                   for x in range(-RADIUS,RADIUS+1)),key=cost)
    seed=coarse[0];before=cost(seed)
    if before<=0 or cost(coarse[1])-before<=1e-12:return None
    far=[p for p in coarse if max(abs(p[k]-seed[k]) for k in (0,1))>=2*GRID]
    if not far or cost(far[0])-before<MIN_MARGIN*max(before,1e-6):return None
    def neighbors(center,step,radius):
        return [(center[0]+x*step,center[1]+y*step) for y in range(-radius,radius+1)
                for x in range(-radius,radius+1)
                if max(abs(center[0]+x*step),abs(center[1]+y*step))<=RADIUS*GRID
                and max(abs(center[0]+x*step-seed[0]),abs(center[1]+y*step-seed[1]))<=GRID]
    quarter=sorted(neighbors(seed,2,4),key=cost)
    if cost(quarter[1])-cost(quarter[0])<=1e-12:return None
    fine=sorted(set(neighbors(quarter[0],1,1)+[seed]),key=cost)
    best=fine[0];after=cost(best)
    if best==seed or cost(fine[1])-after<=1e-12 or after>MAX_RESIDUAL or after>before*(1-MIN_GAIN):return None
    return best


def estimate(a,b,w,h,maximum):
    margin=RADIUS+PATCH
    if w<2*margin+2 or h<2*margin+2 or w*h>4096 or maximum not in (255,1023) or len(a)!=w*h or len(b)!=w*h:
        raise ValueError('Invalid regional geometry')
    if a==b:return ()
    def centers(n):
        return sorted(set(range(margin,n-margin,STRIDE))|{n-1-margin})
    proposals=[]
    for y in centers(h):
        for x in centers(w):
            shift=fit(a,b,w,h,maximum,x,y)
            if shift is not None:proposals.append((x,y,*shift))
    return tuple(proposals)


def consensus(proposals,x,y):
    local=[]
    for cx,cy,dx,dy in proposals:
        weight=max(0.,1-abs(x-cx)/FOOTPRINT)*max(0.,1-abs(y-cy)/FOOTPRINT)
        if weight>0:local.append((dx,dy,weight))
    if len(local)<2:return None,'unsupported'
    if any(max(p[k] for p in local)-min(p[k] for p in local)>MAX_SPREAD for k in (0,1)):
        return None,'conflict'
    total=sum(p[2] for p in local)
    return (sum(p[0]*p[2] for p in local)/(GRID*total),
            sum(p[1]*p[2] for p in local)/(GRID*total),min(1.,total)/2),'ready'


def reconstruct(a,b,w,h,maximum,t,baseline,decode,encode,proposals):
    if not 0<t<1 or len(baseline)!=w*h:raise ValueError('Invalid regional phase')
    counts=dict(unsupported=0,conflict=0,residual=0,admitted=0,changed=0)
    la,lb=tuple(map(decode,a)),tuple(map(decode,b))
    out=list(baseline)
    for i,p in enumerate(baseline):
        y,x=divmod(i,w)
        motion,reason=consensus(proposals,x,y)
        if motion is None:counts[reason]+=1;continue
        dx,dy,weight=motion
        xa,ya=x-t*dx,y-t*dy;xb,yb=x+(1-t)*dx,y+(1-t)*dy
        ok=True
        for oy in (-1,0,1):
            for ox in (-1,0,1):
                u=sample(a,w,h,xa+ox,ya+oy);v=sample(b,w,h,xb+ox,yb+oy)
                if u is None or v is None or max(abs(c-d) for c,d in zip(u,v))/maximum>MAX_RESIDUAL:
                    ok=False;break
            if not ok:break
        if not ok:counts['residual']+=1;continue
        u=sample(la,w,h,xa,ya);v=sample(lb,w,h,xb,yb)
        q=tuple((1-t)*c+t*d for c,d in zip(u,v))
        out[i]=encode(tuple((1-weight)*c+weight*d for c,d in zip(decode(p),q)))
        counts['admitted']+=1;counts['changed']+=int(out[i]!=p)
    return tuple(out),counts


def self_test():
    for maximum in (255,1023):
        w=h=24
        def frame(dx,dy):
            return tuple(tuple(round(maximum*(.5+.15*math.sin(.31*(x-dx)+c)
                         +.14*math.cos(.27*(y-dy)+c*.6)+.09*math.sin(.22*(x-dx)+.39*(y-dy))))
                         for c in range(3)) for y in range(h) for x in range(w))
        a,b=frame(0,0),frame(.5,-.25)
        p=estimate(a,b,w,h,maximum)
        assert len(p)>=2 and all(abs(dx-4)<=1 and abs(dy+2)<=1 for _,_,dx,dy in p),p
        assert estimate(b,a,w,h,maximum)==tuple((x,y,-dx,-dy) for x,y,dx,dy in p)
        assert estimate(a,a,w,h,maximum)==()
        flat=((maximum//2,)*3,)*(w*h)
        assert estimate(flat,a,w,h,maximum)==()
        assert consensus(((8,8,4,-2),(10,8,-4,2)),9,8)==(None,'conflict')
        assert consensus(((8,8,4,-2),),8,8)==(None,'unsupported')
        decode=lambda p:tuple(v/maximum for v in p)
        encode=lambda p:tuple(round(v*maximum) for v in p)
        out,d=reconstruct(a,b,w,h,maximum,.5,a,decode,encode,p)
        assert d['changed']>0 and d['changed']<=d['admitted'] and out[0]==a[0]
        assert sum(d[k] for k in ('unsupported','conflict','residual','admitted'))==w*h
        assert reconstruct(a,b,w,h,maximum,.5,a,decode,encode,())[0]==a
    print('RGB_REGIONAL: 18 fixture checks passed',flush=True)


if __name__=='__main__':self_test()
