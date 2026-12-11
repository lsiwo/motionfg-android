"""Compare matched display-present traces; no device capture or release certification."""
import argparse
import json
from pathlib import Path
from fractions import Fraction
from motionfg_cadence_trace import analyze

IDENTITY=('device_alias','scenario','workload','width','height')
MIN_DEVICE_SPAN=1800*10**9


def compare(base,candidate):
    a,b=analyze(base),analyze(candidate)
    am,bm=base['metadata'],candidate['metadata']
    for meta in (am,bm):
        if any(not isinstance(meta[k],str) or not meta[k].strip() for k in IDENTITY[:3]+('run_id','build_id')):
            raise ValueError('Missing identity')
        if any(type(meta[k]) is not int or meta[k]<=0 for k in IDENTITY[3:]):raise ValueError('Invalid geometry')
    if (any(am[k]!=bm[k] for k in IDENTITY) or am['run_id']==bm['run_id']
            or a['source']!=b['source'] or a['target_period_ns']!=b['target_period_ns']):
        raise ValueError('Unmatched traces')
    sa,sb=a['observation_span_ns'],b['observation_span_ns']
    if 20*abs(sa-sb)>max(sa,sb):raise ValueError('Observation durations differ by more than 5%')
    checks=[]
    def add(name,x,y,lower=True):
        checks.append(dict(metric=name,baseline=float(x),candidate=float(y),passed=y<=x if lower else y>=x))
    for section in ('intervals','represented_content_age'):
        for p in ('p95_ns','p99_ns'):
            add(section+'_'+p,a[section][p],b[section][p])
    add('long_interval_fraction',Fraction(a['long_intervals'],a['present_count']-1),Fraction(b['long_intervals'],b['present_count']-1))
    def rate(trace,report,kind):
        return Fraction((report['counts'][kind]-(trace['presents'][0]['kind']==kind))*10**9,report['observation_span_ns'])
    add('genuine_present_rate_hz',rate(base,a,'genuine'),rate(candidate,b,'genuine'),False)
    add('repeat_present_rate_hz',rate(base,a,'repeat'),rate(candidate,b,'repeat'))
    sustained=a['source']=='device' and min(sa,sb)>=MIN_DEVICE_SPAN
    return dict(schema=1,source=a['source'],checks=checks,sustained_duration_met=sustained,
        decision='PASS_TRACE_ONLY' if all(c['passed'] for c in checks) else 'REGRESSION',
        baseline={k:a[k] for k in ('counts','observation_span_ns','observed_present_rate_hz')},
        candidate={k:b[k] for k in ('counts','observation_span_ns','observed_present_rate_hz')})


def self_test():
    import copy
    trace=dict(schema=1,clock='monotonic_ns',observation='display_present',source='synthetic_fixture',target_period_ns=10,
        metadata=dict(device_alias='test',scenario='fixture',workload='fixed',width=24,height=24,run_id='a',build_id='a'),
        captures=[dict(id=i,time_ns=i*10) for i in range(4)],presents=[
            dict(id=i,time_ns=40+i*10,kind='genuine',a=i,b=i,content_time_ns=i*10) for i in range(4)])
    other=copy.deepcopy(trace);other['metadata']['run_id']='b'
    assert compare(trace,other)['decision']=='PASS_TRACE_ONLY'
    assert not compare(trace,other)['sustained_duration_met']
    other['presents'][1]['time_ns']=56
    assert compare(trace,other)['decision']=='REGRESSION'
    other['presents'][1]['time_ns']=50
    other['presents'][1].update(kind='repeat',a=0,b=0,content_time_ns=0)
    assert compare(trace,other)['decision']=='REGRESSION'
    for key,value in (('width',25),('run_id','a'),('workload','different')):
        bad=copy.deepcopy(other);bad['metadata'][key]=value
        try:compare(trace,bad)
        except ValueError:pass
        else:raise AssertionError('Unmatched trace accepted')
    print('CADENCE_COMPARE: paired timing and identity fixtures passed',flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--baseline',type=Path);p.add_argument('--candidate',type=Path);p.add_argument('--out',type=Path);p.add_argument('--self-test',action='store_true');args=p.parse_args()
    if args.self_test:self_test()
    if args.baseline and args.candidate:
        report=compare(*(json.loads(x.read_text(encoding='utf-8')) for x in (args.baseline,args.candidate)))
        result=json.dumps(report,indent=2,allow_nan=False)+'\n'
        if args.out:args.out.write_text(result,encoding='utf-8')
        else:print(result,end='')
    elif not args.self_test:p.error('Provide --baseline and --candidate or --self-test')
