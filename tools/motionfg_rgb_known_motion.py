"""Known continuous translation: direct vector accuracy, not image-error proxy."""
import json
import math
from statistics import mean
import motionfg_rgb_confidence_audit as confidence
import motionfg_rgb_alias_audit as alias
import motionfg_rgb_evidence_guard as evidence
import motionfg_rgb_paired_epe as paired

PATTERNS = ('smooth', 'chroma', 'periodic')
SHIFTS = ((.5, -.25), (1.375, .625), (-2.25, 1.75))
W = H = 24


def scene(pattern, dx, dy, tr):
    scale = 1. if tr == 'sRGB' else .18
    def pixel(x, y):
        u, v = x-dx, y-dy
        if pattern == 'smooth':
            c = tuple(.5+.18*math.sin(.31*u+.27*v+k)+.14*math.cos(.23*u-.39*v+k*1.7) for k in range(3))
        elif pattern == 'chroma':
            c = (.5+.28*math.sin(.61*u+.17*v), .5+.07*math.cos(.37*v-.19*u), .5+.29*math.cos(.13*u+.73*v))
        elif pattern == 'periodic':
            c = tuple(.5+.32*math.sin(math.pi*u/2+k)*math.cos(math.pi*v/3) for k in range(3))
        else:
            raise ValueError('Unknown motion pattern')
        return tuple(scale*x for x in c)
    return tuple(pixel(x, y) for y in range(H) for x in range(W))


def evaluate(field, reliability, w, h, dx, dy):
    if len(field)!=w*h or len(reliability)!=w*h:
        raise ValueError('Invalid motion field size')
    regions = {'interior': [], 'border': []}
    outside = 0
    for i, ((u,v,_), r) in enumerate(zip(field,reliability)):
        y,x = divmod(i,w)
        if not all(math.isfinite(z) for z in (u,v,r)) or not 0<=r<=1:
            raise ValueError('Invalid motion evidence')
        if not (0<=x+dx<=w-1 and 0<=y+dy<=h-1):
            outside += 1
            continue
        region = 'interior' if 5<=x<w-5 and 5<=y<h-5 else 'border'
        regions[region].append((math.hypot(u-dx,v-dy),r))
    result = {}
    for name, part in regions.items():
        errors = sorted(e for e,r in part)
        trusted = [e for e,r in part if r>=.15]
        result[name] = dict(count=len(part), epe=mean(errors) if errors else None,
            p95=errors[math.ceil(.95*len(errors))-1] if errors else None,
            above_half=sum(e>.5 for e in errors), trusted_count=len(trusted),
            trusted_epe=mean(trusted) if trusted else None)
    assert sum(x['count'] for x in result.values())+outside==w*h
    return dict(regions=result, outside_truth=outside)


def self_test():
    f=[(.5,-.25,1.)]*576; rel=[.2]*576
    result=evaluate(f,rel,24,24,.5,-.25)
    assert result['regions']['interior']['count']==196
    assert result['outside_truth']==47
    assert all(r['epe']==r['p95']==0 and r['trusted_count']==r['count'] for r in result['regions'].values())
    wrong=evaluate([(0.,0.,1.)]*576,[0.]*576,24,24,.5,-.25)
    assert all(abs(r['epe']-math.hypot(.5,.25))<1e-12 and r['above_half']==r['count'] and r['trusted_epe'] is None for r in wrong['regions'].values())
    for tr in ('sRGB','PQ'):
        for pattern in PATTERNS:
            a=scene(pattern,0.,0.,tr);b=scene(pattern,.5,-.25,tr)
            assert a!=b and a==scene(pattern,0.,0.,tr)
            assert len(a)==len(b)==576 and all(0<=c<=1 for frame in (a,b) for p in frame for c in p)
    print('RGB_KNOWN_MOTION: metric and scene fixtures passed',flush=True)


def run(binary,out,prepare_fractional,guarded_pair,cost,cycle):
    import motionfg_rgb_motion as integer
    import motionfg_rgb_coherent as coherent
    from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,rgb_encode
    self_test()
    alias.self_test()
    paired.self_test()
    rows=[];global_rows=[];audit={};evidence_rows=[]
    for tr in TRANSFERS:
        for pattern in PATTERNS:
            for dx,dy in SHIFTS:
                a,b=(tuple(rgb_encode(p,tr) for p in scene(pattern,x,y,tr)) for x,y in ((0.,0.),(dx,dy)))
                base=integer.prepare(a,b,W,H,tr,binary)
                refined=prepare_fractional(a,b,W,H,tr,binary)
                guarded,diag=guarded_pair(base,refined)
                selected,ed=evidence.select(base,refined,MAX_CODE[tr],cost,cycle)
                pair_rows=[]
                for direction,j,sign in (('forward',5,1),('reverse',6,-1)):
                    tx,ty=sign*dx,sign*dy
                    truth=[(tx,ty,('interior' if 5<=x<W-5 and 5<=y<H-5 else 'border')
                            if 0<=x+tx<=W-1 and 0<=y+ty<=H-1 else 'outside')
                           for y in range(H) for x in range(W)]
                    result=paired.compare(base[j],selected[j],truth)
                    pair_rows.append(dict(transfer=tr,pattern=pattern,truth=[dx,dy],direction=direction,**result))
                assert ed['selected']==sum(r['outside_changed']+sum(s['changed'] for s in r['regions'].values()) for r in pair_rows)
                evidence_rows.extend(pair_rows)
                for mode,pair in (('integer',base),('fractional',refined)):
                    f,r=pair[5:7]
                    p=confidence.raw_scores(a,b,W,H,MAX_CODE[tr],f,cost)
                    q=confidence.raw_scores(b,a,W,H,MAX_CODE[tr],r,cost)
                    pa=alias.raw_scores(a,b,W,H,MAX_CODE[tr],f,cost,p)
                    qa=alias.raw_scores(b,a,W,H,MAX_CODE[tr],r,cost,q)
                    for direction,field,other,raw,other_raw,araw,aother,rel,sign in (
                        ('forward',f,r,p,q,pa,qa,pair[7],1),
                        ('reverse',r,f,q,p,qa,pa,pair[8],-1)):
                        local=confidence.reciprocal(field,other,raw,other_raw,W,H)
                        distant=confidence.reciprocal(field,other,araw,aother,W,H)
                        assert all(0<=v<=u+1e-12 for u,v in zip(local,distant))
                        truth=[(sign*dx,sign*dy,'interior' if 0<=x+sign*dx<W-1+1e-12
                                 and 0<=y+sign*dy<H-1+1e-12 else 'outside')
                                for y in range(H) for x in range(W)]
                        key=(tr,pattern,dx,dy,mode,direction)
                        audit[key]=(confidence.observations(field,rel,local,truth),
                                    confidence.observations(field,rel,distant,truth))
                shift=coherent.estimate(a,b,W,H,MAX_CODE[tr])
                global_rows.append(dict(transfer=tr,pattern=pattern,truth=[dx,dy],estimate=shift,
                    epe=None if shift is None else math.hypot(shift[0]/8-dx,shift[1]/8-dy)))
                for mode,pair in (('integer',base),('fractional',refined),('guarded',guarded)):
                    for direction,k,sign in (('forward',5,1),('reverse',6,-1)):
                        rows.append(dict(transfer=tr,pattern=pattern,truth=[dx,dy],mode=mode,direction=direction,
                            **evaluate(pair[k],pair[k+2],W,H,sign*dx,sign*dy)))
    assert len(rows)==108 and len(global_rows)==18
    groups=[]
    for tr in TRANSFERS:
        for mode in ('integer','fractional','guarded'):
            part=[r for r in rows if r['transfer']==tr and r['mode']==mode]
            for region in ('interior','border'):
                samples=[r['regions'][region] for r in part]
                n=sum(r['count'] for r in samples);trusted=sum(r['trusted_count'] for r in samples)
                group=dict(transfer=tr,mode=mode,region=region,count=n,
                    epe=sum(r['epe']*r['count'] for r in samples if r['count'])/n,
                    above_half=sum(r['above_half'] for r in samples),trusted_count=trusted,
                    trusted_epe=sum(r['trusted_epe']*r['trusted_count'] for r in samples if r['trusted_count'])/trusted if trusted else None)
                groups.append(group)
                print('RGB_KNOWN_MOTION_GROUP',json.dumps(group,sort_keys=True),flush=True)
        selected=[r for r in global_rows if r['transfer']==tr]
        accepted=[r['epe'] for r in selected if r['epe'] is not None]
        print('RGB_KNOWN_MOTION_GLOBAL',json.dumps(dict(transfer=tr,pairs=len(selected),accepted=len(accepted),
            accepted_epe=mean(accepted) if accepted else None),sort_keys=True),flush=True)
    (out/'known-motion-report.json').write_text(json.dumps(dict(schema=1,results=rows,groups=groups,global_estimates=global_rows),indent=2,allow_nan=False)+'\n',encoding='utf-8')
    assert len(audit)==72
    audit_rows=[];audit_groups=[]
    for key,(local,distant) in sorted(audit.items()):
        tr,pattern,dx,dy,mode,direction=key
        for source,values,label in (('legacy',local,'legacy'),('experimental',local,'local'),
                                    ('experimental',distant,'alias_aware')):
            audit_rows.append(dict(transfer=tr,pattern=pattern,truth=[dx,dy],mode=mode,direction=direction,
                source=label,thresholds=confidence.summarize(values,source)))
    for tr in TRANSFERS:
        for pattern in PATTERNS:
            for mode in ('integer','fractional'):
                pairs=[p for key,p in audit.items() if key[:2]==(tr,pattern) and key[4]==mode]
                assert len(pairs)==6
                local=[v for p in pairs for v in p[0]]
                distant=[v for p in pairs for v in p[1]]
                for source,values,label in (('legacy',local,'legacy'),('experimental',local,'local'),
                                            ('experimental',distant,'alias_aware')):
                    group=dict(transfer=tr,pattern=pattern,mode=mode,source=label,
                        thresholds=confidence.summarize(values,source))
                    audit_groups.append(group)
                    print('RGB_ALIAS_AUDIT_GROUP',json.dumps(group,sort_keys=True,allow_nan=False),flush=True)
    (out/'translation-confidence-audit-report.json').write_text(json.dumps(
        dict(schema=1,results=audit_rows,groups=audit_groups),indent=2,allow_nan=False)+'\n',encoding='utf-8')
    print('RGB_ALIAS_AUDIT fields=72 score_comparisons=216',flush=True)
    assert len(evidence_rows)==36
    paired.report(evidence_rows,out,'translation')
    print('RGB_EVIDENCE_EPE_TRANSLATION fields=36',flush=True)
    print('RGB_KNOWN_MOTION pairs=18 directional_fields=108',flush=True)


if __name__=='__main__':self_test()
