"""Frozen synthetic validation sequences for coherent and causal motion."""
import json
import math
import random

FAMILIES=('translation','rotation','zoom','parallax','transparency','periodic')
SEEDS=(29101,29102)
SCENES=tuple(f'{family}_{seed}' for family in FAMILIES for seed in SEEDS)
PHASES=(.25,.5,.75)
MODES=('integer','coherent','causal')


def scene(name,w,h,time,tr):
    family,seed=name.rsplit('_',1)
    if family not in FAMILIES or int(seed) not in SEEDS or tr not in ('sRGB','PQ') or not 0<=time<=4:
        raise ValueError('Invalid independent scene')
    rng=random.Random(int(seed))
    phase=rng.uniform(0,6.28)
    sx,sy=rng.choice((-.625,.625)),rng.choice((-.375,.375))
    scale=1. if tr=='sRGB' else .18
    def pixel(x,y):
        u,v=x-w/2-time*sx,y-h/2-time*sy
        if family=='rotation':
            c,s=math.cos(.065*time),math.sin(.065*time)
            u,v=c*u+s*v,-s*u+c*v
        elif family=='zoom':
            u,v=u/(1+.055*time),v/(1+.055*time)
        if family=='periodic':
            bg=tuple(.5+.32*math.sin(math.pi*u/2+k*2.1)*math.cos(math.pi*v/3+phase) for k in range(3))
        else:
            bg=tuple(.49+.17*math.sin(.49*u+.12*v+phase+k*1.9)
                     +.14*math.cos(.18*u-.61*v+k*.8)+.09*math.sin(.83*u+.49*v+k) for k in range(3))
        if family in ('parallax','transparency'):
            alpha=max(0.,min(1.,5.-math.hypot(x-(w*.65-1.1*time),y-(h*.42+.6*time))))
            if family=='transparency':alpha*=.48
            fg=tuple(.5+.4*math.cos(.72*(x+1.1*time)+k*2.1) for k in range(3))
            bg=tuple((1-alpha)*a+alpha*b for a,b in zip(bg,fg))
        return tuple(scale*c for c in bg)
    # Four spatial samples keep thin/high-frequency features anti-aliased.
    return tuple(tuple(sum(p[k] for p in samples)/4 for k in range(3))
                 for y in range(h) for x in range(w)
                 for samples in ([pixel(x+dx,y+dy) for dx in (.25,.75) for dy in (.25,.75)],))


def self_test():
    checks=0
    for tr in ('sRGB','PQ'):
        for name in SCENES:
            a=scene(name,24,24,0.,tr);b=scene(name,24,24,1.,tr)
            assert a==scene(name,24,24,0.,tr);checks+=1
            assert a!=b and len(a)==len(b)==576;checks+=1
            assert all(math.isfinite(c) and 0<=c<=1 for frame in (a,b,scene(name,24,24,.5,tr)) for p in frame for c in p);checks+=1
    print(f'RGB_INDEPENDENT_SEQUENCE: {checks} scene checks passed',flush=True)


def run(binary,out,admit):
    import motionfg_rgb_motion as integer
    import motionfg_rgb_coverage as coverage
    import motionfg_rgb_coherent as coherent
    import motionfg_sequence_quality_gate as gate
    from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,rgb_encode,rgb_decode,metrics
    self_test()
    rows=[];w=h=24
    for tr in TRANSFERS:
        for name in SCENES:
            previous=pm=prior_shift=None
            for i in range(4):
                ta,tb=scene(name,w,h,float(i),tr),scene(name,w,h,float(i+1),tr)
                a,b=(tuple(rgb_encode(p,tr) for p in f) for f in (ta,tb))
                pair=integer.prepare(a,b,w,h,tr,binary)
                shift=coherent.estimate(a,b,w,h,MAX_CODE[tr])
                cm=(1,i,i*16_000_000,(i+1)*16_000_000)
                reason=admit(previous,pair,prior_shift,shift,pm,cm)
                prior_truth=ta;prior_outputs={mode:a for mode in MODES}
                for t in PHASES:
                    truth=scene(name,w,h,i+t,tr)
                    base=coverage.render(pair,None,t,'baseline')
                    candidate,n=coherent.reconstruct(a,b,w,h,MAX_CODE[tr],t,base,
                           lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr),shift)
                    causal=candidate if reason=='READY' else base
                    for mode,output in (('integer',base),('coherent',candidate),('causal',causal)):
                        m=metrics(truth,output,tr,prior_truth,prior_outputs[mode])
                        edge=m['temporal_linear_delta_mae']
                        final=metrics(tb,b,tr,truth,output)['temporal_linear_delta_mae'] if t==.75 else None
                        rows.append(dict(transfer=tr,scene=name,pair=i,phase=t,mode=mode,
                            real_hold=False,reason=reason,shift=shift,
                            changed=sum(p!=q for p,q in zip(base,output)),
                            timeline_edges=[edge]+([final] if t==.75 else []),
                            capture_boundary_edges=[edge] if t==.25 else [final] if t==.75 else [],**m))
                        prior_outputs[mode]=output
                    prior_truth=truth
                previous,pm,prior_shift=pair,cm,shift
    assert len(rows)==864
    report=gate.assess(rows,SCENES,MODES,set())
    (out/'independent-sequence-report.json').write_text(json.dumps({'schema':1,'results':rows,'quality_gate':report},indent=2,allow_nan=False)+'\n',encoding='utf-8')
    for result in report['candidates']:
        print('RGB_INDEPENDENT_SEQUENCE_GATE',json.dumps({'mode':result['mode'],'decision':result['decision'],
              'regressions':len(result['regressions']),'groups':result['groups']},sort_keys=True),flush=True)
    print('RGB_INDEPENDENT_SEQUENCE phases=288 outputs=864',flush=True)


if __name__=='__main__':self_test()
