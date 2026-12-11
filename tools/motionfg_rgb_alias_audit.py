"""Conservative distant-match ambiguity evidence; diagnostics only."""

OFFSETS=tuple((x,y) for radius in (16,32)
              for x,y in ((radius,0),(-radius,0),(0,radius),(0,-radius),
                          (radius,radius),(radius,-radius),(-radius,radius),(-radius,-radius)))


def penalty(chosen,rivals,norm):
    if chosen is None or norm<=0:return 0.
    valid=[v for v in rivals if v is not None]
    if not valid:return 0.
    return min(1.,max(0.,(min(valid)-chosen)/(norm*.025)))


def raw_scores(a,b,w,h,maximum,field,cost,local):
    result=[]
    for i,((dx,dy,_),score) in enumerate(zip(field,local)):
        if score<=0:result.append(0.);continue
        y,x=divmod(i,w)
        x8,y8=round(8*dx),round(8*dy)
        n=(min(h,y+2)-max(0,y-1))*(min(w,x+2)-max(0,x-1))
        chosen=cost(a,b,w,h,i,x8,y8)
        rivals=[cost(a,b,w,h,i,x8+ox,y8+oy) for ox,oy in OFFSETS]
        result.append(score*penalty(chosen,rivals,64*3*n*maximum))
    return result


def self_test():
    assert len(OFFSETS)==len(set(OFFSETS))==16
    assert penalty(100,[100,200],1000)==0.
    assert penalty(100,[90,200],1000)==0.
    assert penalty(100,[125,None],1000)==1.
    assert penalty(100,[112.5],1000)==.5
    assert penalty(100,[None],1000)==0.
    assert penalty(None,[100],1000)==0.
    assert penalty(100,[200],0)==0.
    a=((0,0,0),)*9
    f=[(0.,0.,1.)]*9
    # A distant equally good axial match vetoes otherwise positive evidence.
    def repeated(a,b,w,h,i,dx,dy):
        return 0 if (dx,dy) in ((0,0),(32,0)) else 100000
    assert raw_scores(a,a,3,3,255,f,repeated,[.8]*9)==[0.]*9
    def unique(a,b,w,h,i,dx,dy):
        return 0 if (dx,dy)==(0,0) else 100000
    assert raw_scores(a,a,3,3,255,f,unique,[.8]*9)==[.8]*9
    print('RGB_ALIAS_AUDIT: 10 policy checks passed',flush=True)


if __name__=='__main__':self_test()
