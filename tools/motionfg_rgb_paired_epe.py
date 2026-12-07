"""Paired motion error accounting on identical visible correspondences."""
import json
import math

REGIONS=('interior','border')
COUNTS=('count','changed','improved','worsened','tied','baseline_above_half',
        'candidate_above_half','baseline_above_one','candidate_above_one',
        'new_above_one','fixed_above_one')
SUMS=('baseline_sum','candidate_sum','changed_baseline_sum','changed_candidate_sum')


def empty():
    return {**dict.fromkeys(COUNTS,0),**dict.fromkeys(SUMS,0.)}


def compare(base,candidate,truth):
    if not len(base)==len(candidate)==len(truth):raise ValueError('Mismatched motion fields')
    regions={name:empty() for name in REGIONS}
    outside=outside_changed=0
    for p,q,(dx,dy,region) in zip(base,candidate,truth):
        if not all(math.isfinite(v) for v in (*p[:2],*q[:2],dx,dy)):
            raise ValueError('Nonfinite vector')
        changed=p[:2]!=q[:2]
        if region=='outside':
            outside+=1;outside_changed+=int(changed);continue
        if region not in regions:raise ValueError('Unknown region')
        s=regions[region]
        a=math.hypot(p[0]-dx,p[1]-dy);b=math.hypot(q[0]-dx,q[1]-dy)
        s['count']+=1;s['baseline_sum']+=a;s['candidate_sum']+=b
        s['baseline_above_half']+=int(a>.5);s['candidate_above_half']+=int(b>.5)
        s['baseline_above_one']+=int(a>1);s['candidate_above_one']+=int(b>1)
        s['new_above_one']+=int(a<=1<b);s['fixed_above_one']+=int(b<=1<a)
        if changed:
            s['changed']+=1;s['changed_baseline_sum']+=a;s['changed_candidate_sum']+=b
            s['improved' if b<a-1e-12 else 'worsened' if b>a+1e-12 else 'tied']+=1
    assert sum(s['count'] for s in regions.values())+outside==len(truth)
    assert sum(s['changed'] for s in regions.values())+outside_changed==sum(p[:2]!=q[:2] for p,q in zip(base,candidate))
    return dict(regions=regions,outside=outside,outside_changed=outside_changed)


def aggregate(parts):
    s={k:sum(p[k] for p in parts) for k in (*COUNTS,*SUMS)}
    assert s['changed']==s['improved']+s['worsened']+s['tied']
    assert s['candidate_above_one']-s['baseline_above_one']==s['new_above_one']-s['fixed_above_one']
    return dict(**s,baseline_epe=s['baseline_sum']/s['count'] if s['count'] else None,
                candidate_epe=s['candidate_sum']/s['count'] if s['count'] else None,
                changed_baseline_epe=s['changed_baseline_sum']/s['changed'] if s['changed'] else None,
                changed_candidate_epe=s['changed_candidate_sum']/s['changed'] if s['changed'] else None)


def report(rows,out,name):
    groups=[]
    for tr in ('sRGB','PQ'):
        part=[r for r in rows if r['transfer']==tr]
        for region in REGIONS:
            group=dict(transfer=tr,region=region,**aggregate([r['regions'][region] for r in part]))
            groups.append(group)
            print('RGB_PAIRED_EPE_GROUP',json.dumps(dict(dataset=name,**group),sort_keys=True,allow_nan=False),flush=True)
    (out/(name+'-evidence-epe-report.json')).write_text(json.dumps(dict(schema=1,results=rows,groups=groups),
        indent=2,allow_nan=False)+'\n',encoding='utf-8')


def self_test():
    a=[(0.,0.,1.)]*5
    b=[(.5,0.,1.),(2.,0.,1.),(-.5,0.,1.),a[3],(2.,0.,1.)]
    truth=[(.5,0.,'interior'),(0.,0.,'interior'),(-.25,0.,'border'),(0.,0.,'border'),(0.,0.,'outside')]
    r=compare(a,b,truth);i=r['regions']['interior'];e=r['regions']['border']
    assert i['count']==i['changed']==2 and i['improved']==i['worsened']==1
    assert i['new_above_one']==1 and i['fixed_above_one']==0
    assert e['count']==2 and e['changed']==e['tied']==1
    assert r['outside']==r['outside_changed']==1
    g=aggregate([i,i]);assert g['count']==4 and g['changed_candidate_epe']==1.
    g=aggregate([compare(a,a,truth)['regions']['interior']]);assert g['changed']==0 and g['changed_candidate_epe'] is None
    assert g['baseline_epe']==g['candidate_epe']
    assert aggregate([])['baseline_epe'] is None
    for args in ((a[:-1],b,truth),(a,b,[(float('nan'),0.,'interior')]*5),(a,b,[(0.,0.,'invalid')]*5)):
        try:compare(*args)
        except ValueError:pass
        else:raise AssertionError('Malformed input accepted')
    print('RGB_PAIRED_EPE: metric, accounting and malformed-input fixtures passed',flush=True)


if __name__=='__main__':self_test()
