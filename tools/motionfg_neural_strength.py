"""Validation-only strength selection for existing grayscale FG models."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

STRENGTHS=(0.,.25,.5,.75,1.)
PHASES=(.25,.5,.75)
MIN_GAIN=.01
SLACK=.005


def blend(a,b,alpha,decode,encode):
    if len(a)!=len(b) or alpha not in STRENGTHS:raise ValueError('Invalid blend')
    if alpha==0:return a
    if alpha==1:return b
    return bytes(x if x==y else encode((1-alpha)*decode[x]+alpha*decode[y]) for x,y in zip(a,b))


def compare(base,candidate):
    if not base or set(base)!=set(candidate):raise ValueError('Incomplete paired metrics')
    regressions=[]
    for key in sorted(base):
        a,b=base[key],candidate[key]
        if set(a)!=set(b) or 'mae' not in a:raise ValueError('Metric mismatch')
        for metric in a:
            x,y=a[metric],b[metric]
            if not all(math.isfinite(z) and z>=0 for z in (x,y)):raise ValueError('Invalid metric')
            if y-x>max(1e-6,SLACK*x):regressions.append(dict(key=key,metric=metric,baseline=x,candidate=y))
    x=mean(a['mae'] for a in base.values());y=mean(a['mae'] for a in candidate.values())
    gain=(x-y)/x if x else None
    return dict(baseline_mae=x,candidate_mae=y,gain=gain,regressions=regressions,
                passed=not regressions and gain is not None and gain>=MIN_GAIN)


def choose(rows):
    if set(rows)!=set(STRENGTHS):raise ValueError('Incomplete strength sweep')
    results={a:compare(rows[0.],rows[a]) for a in STRENGTHS}
    accepted=[a for a in STRENGTHS[1:] if results[a]['passed']]
    return (min(accepted,key=lambda a:(results[a]['candidate_mae'],a)) if accepted else 0.),results


def self_test():
    table=[i/255 for i in range(256)];code=lambda x:round(x*255)
    a,b=bytes([0,40]),bytes([100,40])
    assert blend(a,b,0.,table,code) is a and blend(a,b,1.,table,code) is b
    assert blend(a,b,.5,table,code)==bytes([50,40])
    rows={s:{(1,.25):dict(mae=10-2*s,edge=10.,temporal=10.)} for s in STRENGTHS}
    assert choose(rows)[0]==1.
    rows[1.][(1,.25)]['edge']=11.
    assert choose(rows)[0]==.75
    for s in STRENGTHS[1:]:rows[s][(1,.25)]['edge']=11.
    assert choose(rows)[0]==0.
    try:compare(rows[0.],{})
    except ValueError:pass
    else:raise AssertionError('Incomplete rows accepted')
    print('NEURAL_STRENGTH: validation selection and fallback fixtures passed',flush=True)


def evaluate(model,kind,seeds,strengths):
    import motionfg_neural_fg as fg
    import motionfg_fg_repair as repair
    from motionfg_benchmark import image_metrics,edge_mae,temporal_pair_metrics
    w,h=40,24
    rows={s:{} for s in strengths}
    for seed in seeds:
        name,frames=fg.dataset(seed,w,h)
        pair=fg.prepare(frames[0],frames[-1],w,h)
        prev_truth=frames[0];prev={s:frames[0] for s in strengths}
        for t,truth in zip(PHASES,frames[1:-1]):
            if kind=='fg':
                inputs=fg.phase_inputs(pair,t)
                a=fg.render(pair,None,t,'splat',prepared=inputs)
                b=fg.render(pair,model,t,'neural',prepared=inputs)
            else:
                inputs=repair.phase_inputs(pair,t)
                a=repair.render(pair,model,t,'baseline',prepared=inputs)
                b=repair.render(pair,model,t,'learned',prepared=inputs)
            for s in strengths:
                output=blend(a,b,s,fg.LINEAR,fg.code)
                m=dict(mae=image_metrics(truth,output)['mae'],edge=edge_mae(truth,output,w,h),
                    temporal=temporal_pair_metrics(prev_truth,truth,prev[s],output)['temporal_delta_mae'])
                if t==.75:m['final_anchor']=temporal_pair_metrics(truth,frames[-1],output,frames[-1])['temporal_delta_mae']
                rows[s][(seed,t)]=m
                prev[s]=output
            prev_truth=truth
    assert all(len(r)==len(seeds)*len(PHASES) for r in rows.values())
    return rows


def run(root):
    import motionfg_neural_fg as fg
    import motionfg_fg_repair as repair
    reports=[]
    for kind,name,module in (('fg','motionfg-neural-fg-v1',fg),('repair','motionfg-fg-repair-v1',repair)):
        raw=(root/name/'model.json').read_bytes();model=json.loads(raw)
        report=json.loads((root/name/'report.json').read_text(encoding='utf-8'))
        digest=hashlib.sha256(raw).hexdigest()
        if digest!=report['model_sha256']:raise ValueError('Checkpoint mismatch')
        (fg.validate_model if kind=='fg' else repair.validate)(model)
        validation=list(range(module.SEED+1000,module.SEED+1006))
        test=list(range(module.SEED+3000,module.SEED+3006))
        if report['validation_seeds']!=[validation[0],validation[-1]]:raise ValueError('Validation seed mismatch')
        for key in ('train_seeds','validation_seeds','test_seeds'):
            lo,hi=report[key]
            if any(lo<=s<=hi for s in test):raise ValueError('Test seed overlap')
        alpha,validation_results=choose(evaluate(model,kind,validation,STRENGTHS))
        heldout=evaluate(model,kind,test,tuple(sorted({0.,alpha})))
        result=compare(heldout[0.],heldout[alpha])
        record=dict(kind=kind,model_sha256=digest,validation_seeds=validation,test_seeds=test,
            strength=alpha,validation=validation_results,test=result,
            decision='PASS_RESEARCH_ONLY' if alpha>0 and result['passed'] else 'KEEP_ANALYTIC')
        reports.append(record)
        print('NEURAL_STRENGTH',json.dumps(dict(kind=kind,strength=alpha,decision=record['decision'],
              gain=result['gain'],regressions=len(result['regressions'])),sort_keys=True),flush=True)
    (root/'neural-strength-report.json').write_text(json.dumps(reports,indent=2,allow_nan=False)+'\n',encoding='utf-8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--root',type=Path);p.add_argument('--self-test',action='store_true');args=p.parse_args()
    if args.self_test:self_test()
    if args.root:run(args.root)
    elif not args.self_test:p.error('Provide --root or --self-test')
