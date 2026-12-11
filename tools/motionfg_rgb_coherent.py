"""Offline coherent translation candidate; no hidden motion or depth inputs."""
import math

GRID = 8
RADIUS = 4
MIN_GAIN = .10
MIN_MARGIN = .02
MAX_RESIDUAL = .04


def sample(frame,w,h,x,y):
    if not (0<=x<=w-1 and 0<=y<=h-1):
        return None
    ix,iy=math.floor(x),math.floor(y)
    fx,fy=x-ix,y-iy
    xx,yy=min(ix+1,w-1),min(iy+1,h-1)
    ids=(iy*w+ix,iy*w+xx,yy*w+ix,yy*w+xx)
    weights=((1-fx)*(1-fy),fx*(1-fy),(1-fx)*fy,fx*fy)
    return tuple(sum(frame[i][c]*q for i,q in zip(ids,weights)) for c in range(3))


def estimate(a,b,w,h,maximum):
    """Four-tile symmetric SAD on identical fixed interior sample positions."""
    if w<20 or h<20 or w*h>4096 or maximum not in (255,1023) or len(a)!=w*h or len(b)!=w*h:
        raise ValueError('Invalid coherent geometry')
    if a==b:return None
    tiles=[[] for _ in range(4)]
    for y in range(RADIUS,h-RADIUS,2):
        for x in range(RADIUS,w-RADIUS,2):
            tiles[2*(y>=h//2)+(x>=w//2)].append((x,y))
    if any(len(tile)<8 for tile in tiles):return None
    # Reject flat or near-flat support independently in each tile and endpoint.
    for tile in tiles:
        for image in (a,b):
            if max(max(image[y*w+x][c] for x,y in tile)-min(image[y*w+x][c] for x,y in tile)
                   for c in range(3))/maximum < .05:return None
    cache={}
    def scores(dx,dy):
        key=(dx,dy)
        if key in cache:return cache[key]
        u,v=dx/GRID,dy/GRID
        result=[]
        for tile in tiles:
            total=0.
            for x,y in tile:
                p=sample(b,w,h,x+u,y+v)
                q=sample(a,w,h,x-u,y-v)
                total+=sum(abs(i-j) for i,j in zip(a[y*w+x],p))
                total+=sum(abs(i-j) for i,j in zip(b[y*w+x],q))
            result.append(total/(6*len(tile)*maximum))
        cache[key]=tuple(result)
        return cache[key]
    def score(p):return sum(scores(*p))/4
    coarse=[(x*GRID,y*GRID) for y in range(-RADIUS,RADIUS+1) for x in range(-RADIUS,RADIUS+1)]
    coarse.sort(key=score)
    seed=coarse[0];before=scores(*seed)
    if score(coarse[1])-score(seed)<=1e-12:return None
    # Reject a distinct competing displacement; ties cannot depend on ordering.
    far=[p for p in coarse if max(abs(p[0]-seed[0]),abs(p[1]-seed[1]))>=2*GRID]
    if not far or score(far[0])-score(seed)<MIN_MARGIN*max(score(seed),1e-6):return None
    def neighborhood(center,step,radius):
        return [(center[0]+x*step,center[1]+y*step) for y in range(-radius,radius+1)
                for x in range(-radius,radius+1)
                if max(abs(center[0]+x*step),abs(center[1]+y*step))<=RADIUS*GRID
                and max(abs(center[0]+x*step-seed[0]),abs(center[1]+y*step-seed[1]))<=GRID]
    quarters=sorted(neighborhood(seed,2,4),key=score)
    quarter=quarters[0]
    if score(quarters[1])-score(quarter)<=1e-12:return None
    fine=sorted(set(neighborhood(quarter,1,1)+[quarter,seed]),key=score)
    best=fine[0];after=scores(*best)
    if best==seed or score(fine[1])-score(best)<=1e-12:return None
    if any(x<=0 or y>x*(1-MIN_GAIN) or y>MAX_RESIDUAL for x,y in zip(before,after)):return None
    # Each tile must independently prefer a nearby fractional displacement.
    for k in range(4):
        tile_min=min(v[k] for v in cache.values())
        near_min=min(v[k] for p,v in cache.items() if max(abs(p[0]-best[0]),abs(p[1]-best[1]))<=2)
        if near_min>tile_min+1e-12:return None
    return best


def reconstruct(a,b,w,h,maximum,t,baseline,decode,encode,shift):
    """Inverse warp only where both endpoints support the same local signal."""
    if not 0<t<1 or len(baseline)!=w*h:raise ValueError('Invalid coherent phase')
    if shift is None:return baseline,0
    dx,dy=(v/GRID for v in shift)
    la,lb=tuple(map(decode,a)),tuple(map(decode,b))
    out=list(baseline);admitted=0
    for y in range(h):
        for x in range(w):
            xa,ya=x-t*dx,y-t*dy
            xb,yb=x+(1-t)*dx,y+(1-t)*dy
            # Entire 3x3 projected neighborhood must agree in signal space.
            ok=True
            for oy in (-1,0,1):
                for ox in (-1,0,1):
                    p=sample(a,w,h,xa+ox,ya+oy);q=sample(b,w,h,xb+ox,yb+oy)
                    if p is None or q is None or max(abs(c-d) for c,d in zip(p,q))/maximum>MAX_RESIDUAL:
                        ok=False;break
                if not ok:break
            if not ok:continue
            p=sample(la,w,h,xa,ya);q=sample(lb,w,h,xb,yb)
            out[y*w+x]=encode(tuple((1-t)*c+t*d for c,d in zip(p,q)));admitted+=1
    return tuple(out),admitted


def self_test():
    w,h=24,24
    for maximum in (255,1023):
        def frame(dx,dy):
            return tuple(tuple(round(maximum*(.5+.15*math.sin(.31*(x-dx)+c)
                         +.14*math.cos(.27*(y-dy)+c*.6)+.09*math.sin(.22*(x-dx)+.39*(y-dy))))
                         for c in range(3)) for y in range(h) for x in range(w))
        a,b=frame(0,0),frame(.5,-.25)
        shift=estimate(a,b,w,h,maximum)
        assert shift==(4,-2),shift
        assert estimate(b,a,w,h,maximum)==(-4,2)
        assert estimate(a,a,w,h,maximum) is None
        flat=((maximum//2,)*3,)*(w*h)
        assert estimate(flat,a,w,h,maximum) is None
        decode=lambda p:tuple(v/maximum for v in p)
        encode=lambda p:tuple(round(v*maximum) for v in p)
        out,n=reconstruct(a,b,w,h,maximum,.5,a,decode,encode,shift)
        assert n>0 and out!=a and out[0]==a[0]
        assert reconstruct(a,b,w,h,maximum,.5,a,decode,encode,None)==(a,0)
        reverse,nr=reconstruct(b,a,w,h,maximum,.5,a,decode,encode,(-4,2))
        assert reverse==out and nr==n
    print('RGB_COHERENT: shift, reversal, ambiguity, support and fallback checks passed',flush=True)


if __name__=='__main__':self_test()
