"""Offline combined fractional admission. Preserve legacy renderer reliability."""
import motionfg_rgb_boundary_guard as boundary
import motionfg_rgb_confidence_audit as confidence
import motionfg_rgb_alias_audit as alias

MIN_SCORE=.15
MAX_PASSES=3


def prune(base,candidate,raw_base,raw_candidate,reciprocal,cycle):
    a,b,w,h,tr,*_=base
    selected=[{i for i,(p,q) in enumerate(zip(base[k],candidate[k])) if p[:2]!=q[:2]}
              for k in (5,6)]
    proposed=sum(map(len,selected))
    for step in range(MAX_PASSES):
        if not any(selected):
            return base,dict(proposed=proposed,selected=0,passes=step,unresolved=False)
        fields=[[candidate[k][i] if i in ids else p for i,p in enumerate(base[k])]
                for k,ids in zip((5,6),selected)]
        raw=[[q if i in ids else p for i,(p,q) in enumerate(zip(rb,rc))]
             for rb,rc,ids in zip(raw_base,raw_candidate,selected)]
        f,r=fields;p,q=raw
        scores=(reciprocal(f,r,p,q,w,h),reciprocal(r,f,q,p,w,h))
        keep=[{i for i in ids if score[i]>=MIN_SCORE} for ids,score in zip(selected,scores)]
        if keep==selected:
            return (*base[:5],f,r,cycle(f,r,w,h),cycle(r,f,w,h)),dict(
                proposed=proposed,selected=sum(map(len,keep)),passes=step+1,unresolved=False)
        selected=keep
    return base,dict(proposed=proposed,selected=0,passes=MAX_PASSES,unresolved=bool(any(selected)))


def select(base,refined,maximum,cost,cycle):
    candidate,bd=boundary.select(base,refined,cost,cycle)
    if not bd["selected"]:
        return base,dict(boundary_selected=0,proposed=0,selected=0,passes=0,unresolved=False)
    a,b,w,h,tr,*_=base
    def raw(pair):
        result=[]
        for left,right,k in ((a,b,5),(b,a,6)):
            p=confidence.raw_scores(left,right,w,h,maximum,pair[k],cost)
            result.append(alias.raw_scores(left,right,w,h,maximum,pair[k],cost,p))
        return result
    output,d=prune(base,candidate,raw(base),raw(candidate),confidence.reciprocal,cycle)
    assert d["proposed"]==bd["selected"]
    return output,dict(boundary_selected=bd["selected"],**d)


def self_test():
    w=h=3;n=w*h
    a=((0,0,0),)*n;b=((1,1,1),)*n
    z=(0,0,1.);v=(.5,0,1.)
    f=[z]*n;r=[z]*n;rel=[1.]*n
    base=(a,b,w,h,"sRGB",f,r,rel,rel)
    ff=f.copy();ff[4]=v;ff[3]=v
    candidate=(*base[:5],ff,r,rel,rel)
    rb=([.5]*n,[.5]*n)
    rc=([.5]*n,[.5]*n)
    rc[0][3]=.1
    def reciprocal(f,r,p,q,w,h):return p
    def cycle(f,r,w,h):return [.25]*(w*h)
    result,d=prune(base,candidate,rb,rc,reciprocal,cycle)
    assert result[5][4]==v and result[5][3]==z
    assert d==dict(proposed=2,selected=1,passes=2,unresolved=False)
    assert result[7]==result[8]==[.25]*n
    assert result[6]==r
    result,d=prune(base,candidate,rb,([0.]*n,[0.]*n),reciprocal,cycle)
    assert result is base and d["selected"]==0
    assert prune(base,base,rb,rc,reciprocal,cycle)[0] is base
    swap=lambda p:(p[1],p[0],*p[2:5],p[6],p[5],p[8],p[7])
    result,d=prune(base,candidate,rb,rc,reciprocal,cycle)
    reverse,rd=prune(swap(base),swap(candidate),rb[::-1],rc[::-1],reciprocal,cycle)
    assert reverse==swap(result) and rd==d
    # A cascade lasting beyond the pass limit cannot admit an unverified mixture.
    ff=f.copy()
    for i in (0,1,3,4):ff[i]=v
    candidate=(*base[:5],ff,r,rel,rel)
    def cascade(f,r,p,q,w,h):
        score=[.5]*n
        changed=[i for i,x in enumerate(f) if x==v]
        if changed:score[changed[0]]=0.
        return score
    result,d=prune(base,candidate,rb,rc,cascade,cycle)
    assert result is base and d["unresolved"] and d["selected"]==0
    print("RGB_EVIDENCE_GUARD: 8 policy fixtures passed",flush=True)


if __name__=="__main__":self_test()
