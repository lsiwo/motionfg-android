"""Causal three-capture translation consistency reference; no future frame."""
import json
import math
from statistics import mean

import motionfg_rgb_coherent as coherent
import motionfg_rgb_coverage as coverage
import motionfg_rgb_motion as integer
from motionfg_rgb_temporal_aa import TRANSFERS, MAX_CODE, rgb_encode, rgb_decode, metrics

MAX_GAP_NS=100_000_000
MAX_SPEED_DELTA=.25
REFERENCE_NS=16_000_000
SCENES=("steady","accelerating","reversing","irregular","reset","duplicate")
PHASES=(.25,.5,.75)


def admit(previous,current,prior_shift,shift,previous_meta,current_meta):
    """Metadata: generation, pair sequence, older timestamp, newer timestamp."""
    if previous is None or previous_meta is None:return "WARMUP"
    pg,ps,pa,pb=previous_meta
    g,s,a,b=current_meta
    if pg!=g or ps+1!=s or pb!=a or previous[2:5]!=current[2:5] or previous[1]!=current[0]:
        return "DISCONTINUITY"
    if not (0<=pa<pb<b and 0<pb-pa<=MAX_GAP_NS and 0<b-a<=MAX_GAP_NS):
        return "GAP"
    if previous[0]==previous[1] or current[0]==current[1]:return "DUPLICATE"
    if prior_shift is None or shift is None:return "AMBIGUOUS"
    v0=tuple(x*REFERENCE_NS/(8*(pb-pa)) for x in prior_shift)
    v1=tuple(x*REFERENCE_NS/(8*(b-a)) for x in shift)
    if sum(x*y for x,y in zip(v0,v1))<=0:return "DIRECTION"
    if max(abs(x-y) for x,y in zip(v0,v1))>MAX_SPEED_DELTA:return "ACCELERATION"
    return "READY"


def self_test():
    p=((0,0,0),);q=((1,0,0),);r=((2,0,0),)
    prev=(p,q,1,1,"sRGB");cur=(q,r,1,1,"sRGB")
    pm=(1,0,0,16_000_000);cm=(1,1,16_000_000,32_000_000)
    assert admit(None,cur,None,(4,0),None,cm)=="WARMUP"
    assert admit(prev,cur,(4,0),(4,0),pm,cm)=="READY"
    assert admit(prev,cur,(4,0),(8,0),pm,(1,1,16_000_000,48_000_000))=="READY"
    assert admit(prev,cur,(4,0),(8,0),pm,cm)=="ACCELERATION"
    assert admit(prev,cur,(4,0),(-4,0),pm,cm)=="DIRECTION"
    assert admit(prev,cur,None,(4,0),pm,cm)=="AMBIGUOUS"
    assert admit(prev,cur,(4,0),(4,0),pm,(2,1,16_000_000,32_000_000))=="DISCONTINUITY"
    assert admit(prev,cur,(4,0),(4,0),pm,(1,2,16_000_000,32_000_000))=="DISCONTINUITY"
    assert admit(prev,(p,r,1,1,"sRGB"),(4,0),(4,0),pm,cm)=="DISCONTINUITY"
    assert admit(prev,cur,(4,0),(4,0),pm,(1,1,16_000_000,116_000_001))=="GAP"
    assert admit(prev,(q,q,1,1,"sRGB"),(4,0),(4,0),pm,cm)=="DUPLICATE"
    assert admit(prev,(q,r,1,1,"PQ"),(4,0),(4,0),pm,cm)=="DISCONTINUITY"
    print("RGB_COHERENT_SEQUENCE: 12 policy checks passed",flush=True)


def scene(name,index,phase,w,h,tr):
    steps={
        "steady":(.5,.5,.5,.5),
        "accelerating":(.5,.5,1.25,1.25),
        "reversing":(.5,.5,-.5,-.5),
        "irregular":(.5,1.,.5,1.),
        "reset":(.5,.5,.5,.5),
        "duplicate":(.5,0.,.5,.5),
    }[name]
    pos=sum(steps[:index])+phase*steps[index]
    # Reset is a declared capture generation change at the second pair.
    # No semantic scene metadata enters the estimator.
    scale=1 if tr=="sRGB" else .18
    return tuple(tuple(scale*(.5+.15*math.sin(.31*(x-pos)+c)
                +.14*math.cos(.27*(y+.5*pos)+c*.6)
                +.09*math.sin(.22*(x-pos)+.39*(y+.5*pos)))
                for c in range(3)) for y in range(h) for x in range(w))


def run(binary,out):
    self_test()
    rows=[]
    for tr in TRANSFERS:
        w=h=24
        for name in SCENES:
            ts=[0]
            for i in range(4):
                ts.append(ts[-1]+(32_000_000 if name=="irregular" and i%2 else 16_000_000))
            previous=None;pm=None;prior_shift=None;prev_truth=None;prev_outputs={}
            for i in range(4):
                a,b=(tuple(rgb_encode(p,tr) for p in scene(name,i,t,w,h,tr)) for t in (0.,1.))
                pair=integer.prepare(a,b,w,h,tr,binary)
                shift=coherent.estimate(a,b,w,h,MAX_CODE[tr])
                cm=(2 if name=="reset" and i>=2 else 1,i,ts[i],ts[i+1])
                reason=admit(previous,pair,prior_shift,shift,pm,cm)
                for t in PHASES:
                    truth=scene(name,i,t,w,h,tr)
                    base=coverage.render(pair,None,t,"baseline")
                    candidate,n=coherent.reconstruct(a,b,w,h,MAX_CODE[tr],t,base,
                          lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr),shift)
                    guarded=candidate if reason=="READY" else base
                    if reason!="READY":assert guarded==base
                    for mode,output in (("integer",base),("coherent",candidate),("causal",guarded)):
                        rows.append(dict(transfer=tr,scene=name,pair=i,phase=t,mode=mode,
                            reason=reason,shift=shift,admitted=n if mode=="coherent" or
                            (mode=="causal" and reason=="READY") else 0,
                            changed=sum(x!=y for x,y in zip(base,output)),
                            **metrics(truth,output,tr,prev_truth,prev_outputs.get(mode))))
                        prev_outputs[mode]=output
                    prev_truth=truth
                previous,prior_shift,pm=pair,shift,cm
    assert len(rows)==432
    groups=[]
    for tr in TRANSFERS:
        for name in SCENES:
            for mode in ("integer","coherent","causal"):
                part=[r for r in rows if (r["transfer"],r["scene"],r["mode"])==(tr,name,mode)]
                assert len(part)==12
                group=dict(transfer=tr,scene=name,mode=mode,frames=len(part),
                           ready_frames=sum(r["reason"]=="READY" for r in part),
                           changed=sum(r["changed"] for r in part),
                           linear_rgb_mae=mean(r["linear_rgb_mae"] for r in part),
                           temporal_linear_delta_mae=mean(r["temporal_linear_delta_mae"]
                               for r in part if "temporal_linear_delta_mae" in r),
                           reasons={reason:sum(r["reason"]==reason for r in part)
                                    for reason in sorted({r["reason"] for r in part})})
                groups.append(group)
                print("RGB_COHERENT_SEQUENCE_GROUP",json.dumps(group,sort_keys=True),flush=True)
    (out/"coherent-sequence-report.json").write_text(json.dumps(
        {"schema":1,"results":rows,"groups":groups},indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("RGB_COHERENT_SEQUENCE frames=144 outputs=432",flush=True)
