"""Offline motion-compensated discontinuity evidence; not a cut oracle."""

RESIDUAL = .12
TILE_FRACTION = .65
EXPOSURE_DELTA = .2
EXPOSURE_FRACTION = .8


def evaluate(pair, maximum):
    a,b,w,h,tr,f,r,fc,rc=pair
    n=w*h
    if w<2 or h<2 or n>4096 or maximum not in (255,1023) or any(len(x)!=n for x in (a,b,f,r,fc,rc)):
        raise ValueError('Invalid cut evidence geometry')
    if any(len(p)!=3 or any(not isinstance(c,int) or not 0<=c<=maximum for c in p) for frame in (a,b) for p in frame):
        raise ValueError('Invalid RGB code')
    up=down=0
    for p,q in zip(a,b):
        delta=[y-x for x,y in zip(p,q)]
        up+=min(delta)/maximum>=EXPOSURE_DELTA
        down+=-max(delta)/maximum>=EXPOSURE_DELTA
    fractions=[]
    for left,right,field in ((a,b,f),(b,a,r)):
        count=[0]*4;bad=[0]*4
        for i,(dx,dy,_) in enumerate(field):
            y,x=divmod(i,w)
            if not isinstance(dx,int) or not isinstance(dy,int) or not (0<=x+dx<w and 0<=y+dy<h):
                raise ValueError('Invalid integer motion endpoint')
            tile=2*(y>=h//2)+(x>=w//2)
            q=right[(y+dy)*w+x+dx]
            # Require both motion-compensated and stationary correspondence to fail.
            error=min(max(abs(c-d) for c,d in zip(left[i],target)) for target in (q,right[i]))
            count[tile]+=1;bad[tile]+=error/maximum>=RESIDUAL
        fractions.append(tuple(k/m for k,m in zip(bad,count)))
    if a==b:kind='DUPLICATE'
    elif max(up,down)/n>=EXPOSURE_FRACTION:kind='EXPOSURE_STEP'
    elif min(v for direction in fractions for v in direction)>=TILE_FRACTION:kind='CUT_CANDIDATE'
    else:kind='CONTINUE'
    return dict(kind=kind,forward_tiles=fractions[0],reverse_tiles=fractions[1],brighter=up/n,darker=down/n)


def select(a,baseline,evidence):
    # Hypothetical displayed hold for offline metrics, not a synthetic submission.
    return a if evidence['kind'] in ('CUT_CANDIDATE','EXPOSURE_STEP','DUPLICATE') else baseline


def self_test():
    for tr,m in (('sRGB',255),('PQ',1023)):
        w=h=8;n=w*h
        red=((m,0,0),)*n;blue=((0,0,m),)*n
        black=((0,0,0),)*n;white=((m,m,m),)*n
        zero=[(0,0,0.)]*n;rel=[0.]*n
        def pair(a,b,f=zero,r=zero):return a,b,w,h,tr,f,r,rel,rel
        cut=evaluate(pair(red,blue),m)
        assert cut['kind']=='CUT_CANDIDATE' and min(cut['forward_tiles'])==1
        assert evaluate(pair(blue,red),m)['kind']=='CUT_CANDIDATE'
        assert evaluate(pair(black,white),m)['kind']=='EXPOSURE_STEP'
        assert evaluate(pair(white,black),m)['kind']=='EXPOSURE_STEP'
        assert evaluate(pair(red,red),m)['kind']=='DUPLICATE'
        local=list(red);local[0]=blue[0]
        normal=evaluate(pair(red,tuple(local)),m)
        assert normal['kind']=='CONTINUE'
        a=tuple(red[0] if i%2 else blue[0] for i in range(n))
        b=tuple(blue[0] if i%2 else red[0] for i in range(n))
        # Equal histograms: a supported one-pixel swap is not a cut.
        move=[(1 if i%2==0 else -1,0,1.) for i in range(n)]
        assert evaluate(pair(a,b,move,move),m)['kind']=='CONTINUE'
        assert evaluate(pair(a,b),m)['kind']=='CUT_CANDIDATE'
        assert select(red,blue,cut)==red and select(red,blue,normal)==blue
        invalid=zero.copy();invalid[0]=(-1,0,1.)
        try:evaluate(pair(red,blue,invalid,zero),m)
        except ValueError:pass
        else:raise AssertionError('Invalid endpoint accepted')
    print('RGB_CUT_EVIDENCE: 20 fixture checks passed',flush=True)


if __name__=='__main__':self_test()
