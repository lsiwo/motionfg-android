"""Independent robust-loss deep SR training candidate; CPU grayscale research only."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import random
from statistics import mean

DELTA=.05
EPOCHS=10


def huber(e):
    a=abs(e)
    return .5*e*e if a<=DELTA else DELTA*(a-.5*DELTA)


def projected_gradient(errors):
    slopes=[max(-DELTA,min(DELTA,e)) for e in errors]
    center=mean(slopes)
    return [v-center for v in slopes]


def gradients(model,x,target,forward):
    acts=forward(model,x)
    error=[a-b for a,b in zip(acts[-1],target)]
    delta=projected_gradient(error)
    weights=model['weights'];result=[None]*len(weights)
    for layer in range(len(weights)-1,-1,-1):
        a=acts[layer]
        result[layer]=[[d*v for v in a] for d in delta]
        if layer:
            delta=[(1-v*v)*sum(d*row[j] for d,row in zip(delta,weights[layer])) for j,v in enumerate(a)]
    return result


def objective(model,rows,forward):
    return mean(sum(huber(a-b) for a,b in zip(forward(model,x)[-1],target)) for x,target in rows)


def self_test():
    def forward(model,x):
        a=[math.tanh(sum(u*v for u,v in zip(row,x))) for row in model['weights'][0]]
        z=[sum(u*v for u,v in zip(row,a)) for row in model['weights'][1]]
        return [x,a,[v-mean(z) for v in z]]
    model={'weights':[[[.2,-.4],[.1,.3]],[[.3,.5],[-.2,.7],[.4,-.1],[.2,.2]]]}
    x=[.8,-.4];target=[.3,-.25,.04,-.09];rows=[(x,target)]
    g=gradients(model,x,target,forward)
    for layer,matrix in enumerate(model['weights']):
        for i,row in enumerate(matrix):
            for j,old in enumerate(row):
                row[j]=old+1e-6;a=objective(model,rows,forward)
                row[j]=old-1e-6;b=objective(model,rows,forward);row[j]=old
                assert abs((a-b)/2e-6-g[layer][i][j])<1e-8
    assert abs(sum(projected_gradient([.2,-.1,.01,0.])))<1e-12
    assert huber(0.)==0. and huber(.1)==huber(-.1)
    print('DEEP_SR_HUBER: finite-difference and robust-loss fixtures passed',flush=True)


def run(out):
    import motionfg_deep_sr as deep
    from motionfg_deep_sr_guard import compare
    from motionfg_spatial_sr import DEGRADATIONS,degrade,box_downsample
    from motionfg_benchmark import image_metrics,edge_mae
    self_test()
    seed=deep.SEED
    train=list(deep.training_rows(range(seed,seed+24)))
    validation=list(deep.training_rows(range(seed+1000,seed+1008)))
    model=deep.initialize();rng=random.Random(seed+7);order=list(range(len(train)))
    trace=[]
    for epoch in range(EPOCHS+1):
        trace.append(dict(epoch=epoch,train_loss=objective(model,train,deep.forward),
            validation_loss=objective(model,validation,deep.forward)))
        if not all(math.isfinite(trace[-1][k]) for k in ('train_loss','validation_loss')):raise ValueError('Nonfinite loss')
        if epoch==EPOCHS:break
        rng.shuffle(order);rate=.012/(1+.15*epoch)
        for i in order:
            g=gradients(model,*train[i],deep.forward)
            for matrix,gm in zip(model['weights'],g):
                for row,gr in zip(matrix,gm):
                    for j,v in enumerate(gr):row[j]-=rate*v
    raw=deep.serialize(model);out.mkdir(parents=True,exist_ok=True)
    (out/'model.json').write_bytes(raw)
    results={}
    for split,start in (('validation',seed+1000),('fresh-seeds',seed+4000)):
        base={};candidate={};w,h=24,18
        for s in range(start,start+8):
            high=deep.training_image(w*2,h*2,s)
            for d in DEGRADATIONS:
                low=degrade(high,w*2,h*2,2,d)
                for mode,rows in (('bounded-projection',base),('deep-projected',candidate)):
                    p=deep.infer(model,low,w,h,mode)
                    rows[(s,d)]=dict(mae=image_metrics(high,p)['mae'],edge_mae=edge_mae(high,p,w*2,h*2),
                        observation_mae=image_metrics(low,box_downsample(p,w*2,h*2,2))['mae'])
        results[split]=compare(base,candidate)
    report=dict(schema=1,model_sha256=hashlib.sha256(raw).hexdigest(),delta=DELTA,trace=trace,
        train_seeds=[seed,seed+23],validation_seeds=[seed+1000,seed+1007],test_seeds=[seed+4000,seed+4007],
        comparisons=results,decision='PASS_RESEARCH_ONLY' if all(r['passed'] for r in results.values()) else 'KEEP_ANALYTIC')
    (out/'report.json').write_text(json.dumps(report,indent=2,allow_nan=False)+'\n',encoding='utf-8')
    print('DEEP_SR_HUBER',json.dumps(dict(decision=report['decision'],groups={k:v['groups'] for k,v in results.items()},
        regressions={k:len(v['regressions']) for k,v in results.items()}),sort_keys=True),flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--out',type=Path);p.add_argument('--self-test',action='store_true');args=p.parse_args()
    if args.self_test:self_test()
    if args.out:run(args.out)
    elif not args.self_test:p.error('Provide --out or --self-test')
