"""Offline boundary-support ablation for fractional RGB motion."""
MARGIN=2
MIN_GAIN=.10


def supported(w,h,i,vector):
    y,x=divmod(i,w)
    dx,dy=vector[:2]
    return (MARGIN<=x<=w-1-MARGIN and MARGIN<=y<=h-1-MARGIN
            and MARGIN<=x+dx<=w-1-MARGIN and MARGIN<=y+dy<=h-1-MARGIN)


def select(base,refined,cost,cycle):
    if base[:5]!=refined[:5]:raise ValueError('Mismatched endpoints')
    a,b,w,h,tr,*_=base
    fields=[];counts=dict(proposed=0,border_rejected=0,cost_rejected=0,selected=0)
    for k,left,right in ((5,a,b),(6,b,a)):
        field=[]
        for i,(old,new) in enumerate(zip(base[k],refined[k])):
            if old[:2]==new[:2]:field.append(old);continue
            counts['proposed']+=1
            if not (supported(w,h,i,old) and supported(w,h,i,new)):
                counts['border_rejected']+=1;field.append(old);continue
            before=cost(left,right,w,h,i,round(old[0]*8),round(old[1]*8))
            after=cost(left,right,w,h,i,round(new[0]*8),round(new[1]*8))
            if before is None or after is None or before<=0 or after>=before or after>before*(1-MIN_GAIN):
                counts['cost_rejected']+=1;field.append(old);continue
            counts['selected']+=1;field.append(new)
        fields.append(field)
    assert counts['proposed']==counts['border_rejected']+counts['cost_rejected']+counts['selected']
    if not counts['selected']:return base,counts
    f,r=fields
    return (*base[:5],f,r,cycle(f,r,w,h),cycle(r,f,w,h)),counts


def self_test():
    w=h=7;n=w*h
    a=((0,0,0),)*n;b=((1,1,1),)*n
    z=(0,0,1.);v=(.5,0,1.)
    f=[z]*n;r=[z]*n;rel=[1.]*n
    base=(a,b,w,h,'sRGB',f,r,rel,rel)
    ff=f.copy();ff[24]=v;ff[0]=v
    refined=(*base[:5],ff,r,rel,rel)
    def cost(a,b,w,h,i,dx,dy):return 80 if dx else 100
    def cycle(f,r,w,h):return [.5]*(w*h)
    assert supported(w,h,24,v) and not supported(w,h,0,v)
    assert not supported(w,h,25,(2,0,1.))
    out,d=select(base,refined,cost,cycle)
    assert out[5][24]==v and out[5][0]==z and out[6]==r
    assert d==dict(proposed=2,border_rejected=1,cost_rejected=0,selected=1)
    assert out[7]==out[8]==[.5]*n
    out,d=select(base,refined,lambda *args:100,cycle)
    assert out is base and d['cost_rejected']==1
    assert select(base,base,cost,cycle)[0] is base
    swap=lambda p:(p[1],p[0],*p[2:5],p[6],p[5],p[8],p[7])
    out,d=select(base,refined,cost,cycle)
    reverse,rd=select(swap(base),swap(refined),cost,cycle)
    assert reverse==swap(out) and rd==d
    print('RGB_BOUNDARY_GUARD: 8 fixture checks passed',flush=True)


if __name__=='__main__':self_test()
