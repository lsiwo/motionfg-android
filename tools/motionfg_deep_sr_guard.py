"""Frozen validation selection for locally guarded deep SR residuals."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

MODES=('base','half','aligned_half','aligned_full')
METRICS=('mae','edge_mae','observation_mae')


def correction(base,residual,mode):
    if mode not in MODES or len(base)!=4 or len(residual)!=4:
        raise ValueError('Invalid correction')
    if not all(math.isfinite(x) for x in (*base,*residual)):
        raise ValueError('Nonfinite correction')
    alpha=0. if mode=='base' else 1. if mode=='aligned_full' else .5
    if mode.startswith('aligned'):
        center=mean(base)
        if sum((x-center)*r for x,r in zip(base,residual))<=0:
            alpha=0.
    return [x+255*alpha*r for x,r in zip(base,residual)]


def compare(base,candidate):
    if not base or set(base)!=set(candidate):raise ValueError('Incomplete pair')
    regressions=[];groups=[]
    for key in sorted(base):
        a,b=base[key],candidate[key]
        for metric in METRICS:
            x,y=a[metric],b[metric]
            if not all(math.isfinite(v) and v>=0 for v in (x,y)):raise ValueError('Invalid metric')
            if y-x>max(1e-6,.005*x):regressions.append(dict(key=key,metric=metric,baseline=x,candidate=y))
    for degradation in sorted({k[1] for k in base}):
        keys=[k for k in base if k[1]==degradation]
        a=mean(base[k]['mae'] for k in keys);b=mean(candidate[k]['mae'] for k in keys)
        gain=(a-b)/a if a else None
        groups.append(dict(degradation=degradation,count=len(keys),gain=gain,
            baseline_mae=a,candidate_mae=b,passed=gain is not None and gain>=.01))
    return dict(groups=groups,regressions=regressions,passed=not regressions and all(g['passed'] for g in groups))


def choose(rows):
    if set(rows)!=set(MODES):raise ValueError('Missing mode')
    results={m:compare(rows['base'],rows[m]) for m in MODES}
    accepted=[m for m in MODES[1:] if results[m]['passed']]
    return (min(accepted,key=lambda m:(mean(g['candidate_mae'] for g in results[m]['groups']),MODES.index(m))) if accepted else 'base'),results


def self_test():
    a=[10.,20.,30.,40.];r=[-.1,-.05,.05,.1]
    assert correction(a,r,'base')==a
    assert correction(a,r,'aligned_half')==correction(a,r,'half')
    assert correction(a,[-x for x in r],'aligned_full')==a
    assert correction([20.]*4,r,'aligned_full')==[20.]*4
    rows={m:{(1,d):dict(mae=10-i*.1,edge_mae=1.,observation_mae=0.) for d in ('box','blur_box')} for i,m in enumerate(MODES)}
    assert choose(rows)[0]=='aligned_full'
    rows['aligned_full'][(1,'box')]['edge_mae']=2.
    assert choose(rows)[0]=='aligned_half'
    rows['aligned_half'][(1,'box')]['mae']=10.
    rows['half'][(1,'box')]['mae']=10.
    assert choose(rows)[0]=='base'
    print('DEEP_SR_GUARD: local correction and selection fixtures passed',flush=True)


def evaluate(model,seeds,modes):
    import motionfg_deep_sr as deep
    from motionfg_spatial_sr import DEGRADATIONS,degrade,box_downsample
    from motionfg_benchmark import image_metrics,edge_mae
    w,h=24,18;rows={m:{} for m in modes}
    for seed in seeds:
        high=deep.training_image(w*2,h*2,seed)
        for d in DEGRADATIONS:
            low=degrade(high,w*2,h*2,2,d);base=deep.base_image(low,w,h)
            outputs={m:base.copy() for m in modes}
            if any(m!='base' for m in modes):
                for y in range(h):
                    for x in range(w):
                        idx=deep.block_indices(w,x,y)
                        r=deep.forward(model,deep.features(low,base,w,h,x,y))[-1]
                        for m in modes:
                            if m=='base':continue
                            for i,v in zip(idx,correction([base[i] for i in idx],r,m)):outputs[m][i]=v
            for m,output in outputs.items():
                pred=deep.quantize(deep.project_box(output,low,w,h,2) if output!=base else base)
                rows[m][(seed,d)]=dict(mae=image_metrics(high,pred)['mae'],edge_mae=edge_mae(high,pred,w*2,h*2),
                    observation_mae=image_metrics(low,box_downsample(pred,w*2,h*2,2))['mae'])
    assert all(len(r)==len(seeds)*len(DEGRADATIONS) for r in rows.values())
    return rows


def run(root):
    import motionfg_deep_sr as deep
    folder=root/'motionfg-deep-sr-v1';raw=(folder/'model.json').read_bytes();model=json.loads(raw);deep.validate(model)
    prior=json.loads((folder/'report.json').read_text(encoding='utf-8'));digest=hashlib.sha256(raw).hexdigest()
    seed=deep.SEED
    if prior['model_sha256']!=digest or prior['train_seeds']!=[seed,seed+23] or prior['validation_seeds']!=[seed+1000,seed+1007] or prior['test_seeds']!=[seed+2000,seed+2007]:
        raise ValueError('Unexpected checkpoint or seed manifest')
    validation=list(range(seed+1000,seed+1008));test=list(range(seed+3000,seed+3008))
    mode,results=choose(evaluate(model,validation,MODES))
    heldout=evaluate(model,test,tuple(dict.fromkeys(('base',mode))))
    final=compare(heldout['base'],heldout[mode])
    report=dict(schema=1,model_sha256=digest,validation_seeds=validation,test_seeds=test,selected=mode,
        validation=results,test=final,decision='PASS_RESEARCH_ONLY' if mode!='base' and final['passed'] else 'KEEP_ANALYTIC')
    (root/'deep-sr-guard-report.json').write_text(json.dumps(report,indent=2,allow_nan=False)+'\n',encoding='utf-8')
    print('DEEP_SR_GUARD',json.dumps(dict(selected=mode,decision=report['decision'],groups=final['groups'],regressions=len(final['regressions'])),sort_keys=True),flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--root',type=Path);p.add_argument('--self-test',action='store_true');args=p.parse_args()
    if args.self_test:self_test()
    if args.root:run(args.root)
    elif not args.self_test:p.error('Provide --root or --self-test')
