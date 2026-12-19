"""Research-only paired sequence admission; holds are not generated-frame gains."""
import math
from statistics import mean

RELATIVE_SLACK=.005
ABSOLUTE_SLACK=1e-6
MIN_GAIN=.01
TRANSFERS=('sRGB','PQ')
PHASES=(.25,.5,.75)


def assess(rows,scenes,modes,expected_holds):
    if len(set(scenes))!=len(scenes) or len(set(modes))!=len(modes) or 'integer' not in modes:
        raise ValueError('Invalid evaluation manifest')
    keys={(tr,scene,i,t) for tr in TRANSFERS for scene in scenes for i in range(4) for t in PHASES}
    index={}
    for r in rows:
        key=tuple(r[k] for k in ('transfer','scene','pair','phase'))
        mode=r['mode']; identity=(*key,mode)
        if key not in keys or mode not in modes or identity in index:
            raise ValueError('Unexpected or duplicate sequence row')
        t=key[-1]
        edges=r['timeline_edges'];boundary=r['capture_boundary_edges']
        if len(edges)!=(2 if t==.75 else 1) or len(boundary)!=(0 if t==.5 else 1):
            raise ValueError('Invalid timeline cardinality')
        if boundary and boundary[0]!=edges[-1]:
            raise ValueError('Invalid capture boundary edge')
        if any(isinstance(v,bool) or not isinstance(v,(int,float)) or not math.isfinite(v) or v<0
            for v in [r['linear_rgb_mae'],*edges,*boundary]):
            raise ValueError('Invalid sequence metric')
        if type(r['real_hold']) is not bool or (mode=='integer' and r['real_hold']):
            raise ValueError('Invalid hold accounting')
        index[identity]=r
    if len(index)!=len(keys)*len(modes) or not keys:
        raise ValueError('Incomplete sequence comparison')
    reports=[]
    for mode in modes:
        if mode=='integer':continue
        regressions=[];false_holds=[];missed_holds=[];groups=[]
        for key in sorted(keys):
            a=index[(*key,'integer')];b=index[(*key,mode)]
            tr,scene,i,t=key
            expected=(scene,i) in expected_holds
            if b['real_hold'] and not expected:false_holds.append(list(key))
            if expected and not b['real_hold']:missed_holds.append(list(key))
            pairs=[('linear_rgb_mae',a['linear_rgb_mae'],b['linear_rgb_mae'])]
            pairs.extend((f'timeline_edge_{j}',x,y) for j,(x,y) in enumerate(zip(a['timeline_edges'],b['timeline_edges'])))
            for metric,x,y in pairs:
                if y-x>max(ABSOLUTE_SLACK,RELATIVE_SLACK*x):
                    regressions.append(dict(transfer=tr,scene=scene,pair=i,phase=t,metric=metric,baseline=x,candidate=y))
        for tr in TRANSFERS:
            part=[(index[(*k,'integer')],index[(*k,mode)]) for k in sorted(keys) if k[0]==tr]
            eligible=[(a,b) for a,b in part if not b['real_hold'] and (b['scene'],b['pair']) not in expected_holds]
            x=mean(a['linear_rgb_mae'] for a,b in part);y=mean(b['linear_rgb_mae'] for a,b in part)
            bx=mean(a['linear_rgb_mae'] for a,b in eligible) if eligible else None
            by=mean(b['linear_rgb_mae'] for a,b in eligible) if eligible else None
            gain=(bx-by)/bx if bx else None
            groups.append(dict(transfer=tr,phases=len(part),held_phases=sum(b['real_hold'] for a,b in part),
                non_event_nonheld_phases=len(eligible),baseline_mae=x,candidate_mae=y,
                nonheld_baseline_mae=bx,nonheld_candidate_mae=by,nonheld_gain=gain,
                aggregate_pass=y<=x and gain is not None and gain>=MIN_GAIN))
        passed=not regressions and not false_holds and all(g['aggregate_pass'] for g in groups)
        reports.append(dict(mode=mode,decision='PASS_RESEARCH_ONLY' if passed else 'KEEP_INTEGER',
            groups=groups,regressions=regressions,false_hold_phases=false_holds,missed_event_phases=missed_holds))
    return dict(schema=1,policy=dict(relative_slack=RELATIVE_SLACK,absolute_slack=ABSOLUTE_SLACK,
        minimum_nonheld_gain=MIN_GAIN),expected_hold_pairs=sorted(expected_holds),candidates=reports)


def self_test():
    modes=('integer','candidate');scenes=('test',);events={('test',1)}
    rows=[]
    for tr in TRANSFERS:
        for i in range(4):
            for t in PHASES:
                for mode,e in (('integer',.1),('candidate',.098)):
                    rows.append(dict(transfer=tr,scene='test',pair=i,phase=t,mode=mode,
                        linear_rgb_mae=e,timeline_edges=[e,e] if t==.75 else [e],
                        capture_boundary_edges=[] if t==.5 else [e],real_hold=False))
    def evaluate(data):return assess(data,scenes,modes,events)['candidates'][0]
    assert evaluate(rows)['decision']=='PASS_RESEARCH_ONLY'
    bad=[dict(r) for r in rows];bad[-1]['timeline_edges']=[.11,.098]
    assert evaluate(bad)['decision']=='KEEP_INTEGER' and len(evaluate(bad)['regressions'])==1
    bad=[dict(r) for r in rows];bad[-1]['real_hold']=True
    assert evaluate(bad)['decision']=='KEEP_INTEGER' and len(evaluate(bad)['false_hold_phases'])==1
    hold_only=[dict(r,linear_rgb_mae=.1) if r['mode']=='candidate' and r['pair']!=1 else
               dict(r,real_hold=True) if r['mode']=='candidate' else dict(r) for r in rows]
    assert evaluate(hold_only)['decision']=='KEEP_INTEGER'
    for invalid in (rows[:-1],rows+[rows[0]], [dict(r,linear_rgb_mae=float('nan')) for r in rows],
                    [dict(r,timeline_edges=[]) for r in rows],
                    [dict(r,capture_boundary_edges=[.99]) if r['phase']==.25 else r for r in rows]):
        try:evaluate(invalid)
        except ValueError:pass
        else:raise AssertionError('Malformed sequence accepted')
    print('RGB_SEQUENCE_QUALITY: 9 policy fixtures passed',flush=True)


if __name__=='__main__':self_test()
