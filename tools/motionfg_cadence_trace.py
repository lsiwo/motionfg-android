"""Offline evaluator for a future same-clock display-present trace.

No Android capture producer; synthetic fixtures do not certify a device.
"""
import argparse
import json
import math
from pathlib import Path


def positive_int(x):
    return type(x) is int and x>0


def distribution(values):
    if not values:return dict(count=0,p50_ns=None,p95_ns=None,p99_ns=None,max_ns=None)
    ordered=sorted(values);n=len(ordered)
    return dict(count=n,**{f'p{p}_ns':ordered[math.ceil(n*p/100)-1] for p in (50,95,99)},max_ns=ordered[-1])


def analyze(trace):
    if trace['schema']!=1 or trace['clock']!='monotonic_ns' or trace['observation']!='display_present':
        raise ValueError('Unsupported trace contract')
    period=trace['target_period_ns']
    if not positive_int(period) or trace['source'] not in ('synthetic_fixture','device'):
        raise ValueError('Invalid trace metadata')
    captures={};last=-1
    for row in trace['captures']:
        i,t=row['id'],row['time_ns']
        if type(i) is not int or i!=len(captures) or type(t) is not int or t<=last:
            raise ValueError('Capture IDs/timestamps must be continuous and ordered')
        captures[i]=t;last=t
    if not captures or len(trace['presents'])<2:raise ValueError('Insufficient observations')
    counts=dict(genuine=0,generated=0,repeat=0);times=[];newest_age=[];represented_age=[]
    seen=set();previous=None;last_content_time=-1
    for row in trace['presents']:
        i,t,kind,a,b,content=row['id'],row['time_ns'],row['kind'],row['a'],row['b'],row['content_time_ns']
        if type(i) is not int or i!=len(times) or type(t) is not int or t<0 or (times and t<=times[-1]):
            raise ValueError('Present IDs/timestamps must be continuous and ordered')
        if kind not in counts or type(a) is not int or type(b) is not int or a not in captures or b not in captures or type(content) is not int:
            raise ValueError('Invalid frame provenance')
        ta,tb=captures[a],captures[b]
        if not ta<=content<=tb<=t or content<last_content_time:
            raise ValueError('Future source or reversed content time')
        key=(a,b,content)
        if kind=='repeat':
            if key!=previous:raise ValueError('Repeat does not match previous content')
        elif key in seen:raise ValueError('Repeated content must be labelled repeat')
        elif kind=='genuine' and not a==b:raise ValueError('Genuine frame must use one source')
        elif kind=='generated' and not (b==a+1 and ta<content<tb):
            raise ValueError('Generated frame requires adjacent bracketing captures')
        seen.add(key);previous=key;last_content_time=content
        counts[kind]+=1;times.append(t);newest_age.append(t-tb);represented_age.append(t-content)
    intervals=[b-a for a,b in zip(times,times[1:])]
    return dict(schema=1,source=trace['source'],present_count=len(times),counts=counts,
        observation_span_ns=times[-1]-times[0],observed_present_rate_hz=(len(times)-1)*1e9/(times[-1]-times[0]),
        target_period_ns=period,intervals=distribution(intervals),
        long_intervals=sum(2*d>3*period for d in intervals),
        newest_source_age=distribution(newest_age),represented_content_age=distribution(represented_age))


def self_test():
    import copy
    trace=dict(schema=1,clock='monotonic_ns',observation='display_present',source='synthetic_fixture',target_period_ns=10,
        captures=[dict(id=0,time_ns=0),dict(id=1,time_ns=20)],presents=[
            dict(id=0,time_ns=20,kind='genuine',a=0,b=0,content_time_ns=0),
            dict(id=1,time_ns=30,kind='generated',a=0,b=1,content_time_ns=10),
            dict(id=2,time_ns=50,kind='repeat',a=0,b=1,content_time_ns=10),
            dict(id=3,time_ns=60,kind='genuine',a=1,b=1,content_time_ns=20)])
    result=analyze(trace)
    assert result['counts']==dict(genuine=2,generated=1,repeat=1)
    assert result['long_intervals']==1 and result['intervals']['p95_ns']==20
    assert result['newest_source_age']['max_ns']==40 and result['represented_content_age']['max_ns']==40
    assert distribution([])['p99_ns'] is None
    for index,key,value in ((1,'time_ns',19),(2,'kind','generated'),(2,'content_time_ns',11),
                            (3,'a',0),(1,'id',2),(1,'content_time_ns',20)):
        bad=copy.deepcopy(trace);bad['presents'][index][key]=value
        try:analyze(bad)
        except ValueError:pass
        else:raise AssertionError('Malformed trace accepted')
    print('CADENCE_TRACE: timing, provenance and invalid-input fixtures passed',flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--trace',type=Path);p.add_argument('--out',type=Path)
    p.add_argument('--self-test',action='store_true');args=p.parse_args()
    if args.self_test:self_test()
    if args.trace:
        result=json.dumps(analyze(json.loads(args.trace.read_text(encoding='utf-8'))),indent=2,allow_nan=False)+'\n'
        if args.out:args.out.write_text(result,encoding='utf-8')
        else:print(result,end='')
    elif not args.self_test:p.error('Provide --trace or --self-test')
