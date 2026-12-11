"""Research-only neural admission on complete paired synthetic reports."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

RELATIVE_SLACK=.005
MIN_GAIN=.01

CONTRACTS={
    "fg":(("nearest","crossfade","splat","neural"),(.25,.5,.75),("splat",),"neural"),
    "repair":(("baseline","context","learned"),(.25,1/3,.5,2/3,.75),("baseline","context"),"learned"),
}


def seed_range(report,key):
    lo,hi=report[key]
    if type(lo) is not int or type(hi) is not int or not 0<=lo<=hi or hi-lo>10000:
        raise ValueError("Invalid seed range")
    return set(range(lo,hi+1))


def assess(report,model_bytes,kind):
    modes,phases,baselines,candidate=CONTRACTS[kind]
    digest=hashlib.sha256(model_bytes).hexdigest()
    if report["schema"]!=1 or report["model_sha256"]!=digest:
        raise ValueError("Model/report binding mismatch")
    train,validation,test=(seed_range(report,k) for k in ("train_seeds","validation_seeds","test_seeds"))
    if train&validation or train&test or validation&test or len(test)!=9:
        raise ValueError("Invalid split separation")
    index={};scenes={}
    for r in report["results"]:
        seed,t,mode=r["seed"],r["phase"],r["mode"]
        key=(seed,t,mode)
        if seed not in test or t not in phases or mode not in modes or key in index:
            raise ValueError("Unexpected or duplicate result")
        if scenes.setdefault(seed,r["scene"])!=r["scene"]:raise ValueError("Scene identity changed")
        for metric in ("mae","edge_mae","temporal_delta_mae"):
            v=r.get(metric)
            if metric=="temporal_delta_mae" and t==phases[0]:
                if v is not None:raise ValueError("Unexpected first temporal metric")
                continue
            if type(v) not in (int,float) or not math.isfinite(v) or v<0:
                raise ValueError("Invalid image metric")
        index[key]=r
    if len(index)!=len(test)*len(phases)*len(modes):raise ValueError("Incomplete report")
    comparisons=[]
    for baseline in baselines:
        regressions=[];a=[];b=[];changed=0
        for seed in sorted(test):
            for t in phases:
                p,q=index[(seed,t,baseline)],index[(seed,t,candidate)]
                a.append(p["mae"]);b.append(q["mae"])
                changed+=int(p["sha256"]!=q["sha256"])
                for metric in ("mae","edge_mae","temporal_delta_mae"):
                    x,y=p.get(metric),q.get(metric)
                    if x is None:continue
                    if y-x>max(1e-6,RELATIVE_SLACK*x):
                        regressions.append(dict(seed=seed,phase=t,metric=metric,baseline=x,candidate=y))
        gain=(mean(a)-mean(b))/mean(a) if mean(a)>0 else None
        comparisons.append(dict(baseline=baseline,candidate=candidate,frames=len(a),changed_frames=changed,
            baseline_mae=mean(a),candidate_mae=mean(b),relative_gain=gain,regressions=regressions,
            passed=not regressions and changed>0 and gain is not None and gain>=MIN_GAIN))
    return dict(schema=1,kind=kind,model_sha256=digest,comparisons=comparisons,
        decision="PASS_RESEARCH_ONLY" if all(c["passed"] for c in comparisons) else "KEEP_ANALYTIC")


def self_test():
    raw=b"fixture";modes,phases,_,_=CONTRACTS["fg"]
    rows=[dict(seed=s,phase=t,scene="fixture",mode=m,mae=9.8 if m=="neural" else 10.,
               edge_mae=10.,temporal_delta_mae=None if t==phases[0] else 10.,sha256=m)
          for s in range(20,29) for t in phases for m in modes]
    report=dict(schema=1,model_sha256=hashlib.sha256(raw).hexdigest(),train_seeds=[0,5],
                validation_seeds=[10,15],test_seeds=[20,28],results=rows)
    assert assess(report,raw,"fg")["decision"]=="PASS_RESEARCH_ONLY"
    bad=[dict(r) for r in rows];bad[-1]["edge_mae"]=11.
    assert assess(dict(report,results=bad),raw,"fg")["decision"]=="KEEP_ANALYTIC"
    noop=[dict(r,mae=10.) for r in rows]
    assert assess(dict(report,results=noop),raw,"fg")["decision"]=="KEEP_ANALYTIC"
    for r,m in ((dict(report,results=rows[:-1]),raw),(dict(report,results=rows+[rows[0]]),raw),
                (dict(report,validation_seeds=[18,21]),raw),(report,b"wrong")):
        try:assess(r,m,"fg")
        except ValueError:pass
        else:raise AssertionError("Invalid report accepted")
    print("NEURAL_QUALITY_AUDIT: 7 fixtures passed",flush=True)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root",type=Path)
    parser.add_argument("--self-test",action="store_true")
    args=parser.parse_args()
    if args.self_test:self_test()
    if args.root:
        reports=[]
        for kind,name in (("fg","motionfg-neural-fg-v1"),("repair","motionfg-fg-repair-v1")):
            root=args.root/name
            result=assess(json.loads((root/"report.json").read_text(encoding="utf-8")),
                          (root/"model.json").read_bytes(),kind)
            reports.append(result)
            print("NEURAL_QUALITY_AUDIT",json.dumps(dict(kind=kind,decision=result["decision"],
                comparisons=[dict(c,regressions=len(c["regressions"])) for c in result["comparisons"]]),sort_keys=True),flush=True)
        (args.root/"neural-quality-audit.json").write_text(json.dumps(reports,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    elif not args.self_test:parser.error("Provide --root or --self-test")


if __name__=="__main__":main()
