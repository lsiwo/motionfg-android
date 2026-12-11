"""Complete-manifest research gates for the existing three grayscale SR models."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

METRICS=("mae","edge_mae","observation_mae")
SLACK=.005
MIN_GAIN=.01


def assess(report,raw,cases,modes,baseline,candidates,conditions,reset=None):
    if report["schema"]!=1 or report["model_sha256"]!=hashlib.sha256(raw).hexdigest():
        raise ValueError("Checkpoint/report mismatch")
    expected={(*case,c,m) for case in cases for c in conditions for m in modes}
    index={}
    for r in report["results"]:
        key=(r["split"],r["scene"],r["condition"],r["mode"])
        if key not in expected or key in index:raise ValueError("Unexpected or duplicate SR row")
        digest=r["sha256"]
        if len(digest)!=64 or any(c not in "0123456789abcdef" for c in digest):
            raise ValueError("Invalid output digest")
        for metric in METRICS:
            v=r[metric]
            if type(v) not in (int,float) or not math.isfinite(v) or v<0:
                raise ValueError("Invalid SR metric")
        index[key]=r
    if set(index)!=expected or not expected:raise ValueError("Incomplete SR manifest")
    results=[]
    for mode in candidates:
        groups=[];violations=[]
        for split in sorted({s for s,n in cases}):
            for condition in conditions:
                keys=[(s,n,condition) for s,n in cases if s==split]
                a=[];b=[];changed=0
                for key in keys:
                    p,q=index[(*key,baseline)],index[(*key,mode)]
                    a.append(p["mae"]);b.append(q["mae"])
                    different=p["sha256"]!=q["sha256"];changed+=int(different)
                    if condition==reset and different:
                        violations.append(dict(key=key,metric="reset_identity"))
                    for metric in METRICS:
                        x,y=p[metric],q[metric]
                        if y-x>max(1e-6,SLACK*x):
                            violations.append(dict(key=key,metric=metric,baseline=x,candidate=y))
                gain=(mean(a)-mean(b))/mean(a) if mean(a)>0 else None
                groups.append(dict(split=split,condition=condition,count=len(a),changed=changed,
                    baseline_mae=mean(a),candidate_mae=mean(b),relative_gain=gain,
                    passed=(changed==0 if condition==reset else gain is not None and gain>=MIN_GAIN)))
        results.append(dict(mode=mode,baseline=baseline,groups=groups,violations=violations,
            decision="PASS_RESEARCH_ONLY" if not violations and all(g["passed"] for g in groups) else "KEEP_ANALYTIC"))
    return results


def self_test():
    raw=b"fixture";cases=[("test","one"),("test","two")];modes=("base","candidate")
    rows=[dict(split=s,scene=n,condition=c,mode=m,sha256=("b" if m=="candidate" and c!="reset" else "a")*64,
        mae=.98 if m=="candidate" and c!="reset" else 1.,edge_mae=1.,observation_mae=1.)
        for s,n in cases for c in ("normal","reset") for m in modes]
    r=dict(schema=1,model_sha256=hashlib.sha256(raw).hexdigest(),results=rows)
    def run(report):return assess(report,raw,cases,modes,"base",("candidate",),("normal","reset"),"reset")[0]
    assert run(r)["decision"]=="PASS_RESEARCH_ONLY"
    bad=[dict(x) for x in rows];bad[-1]["sha256"]="b"*64
    assert run(dict(r,results=bad))["decision"]=="KEEP_ANALYTIC"
    bad=[dict(x) for x in rows];bad[1]["edge_mae"]=1.1
    assert run(dict(r,results=bad))["decision"]=="KEEP_ANALYTIC"
    for broken in (dict(r,results=rows[:-1]),dict(r,results=rows+[rows[0]]),
                   dict(r,model_sha256="wrong")):
        try:run(broken)
        except ValueError:pass
        else:raise AssertionError("Invalid SR report accepted")
    print("NEURAL_SR_QUALITY: 6 policy fixtures passed",flush=True)


def run(root):
    import motionfg_neural_sr as shallow
    import motionfg_deep_sr as deep
    import motionfg_neural_temporal_sr as temporal
    from motionfg_spatial_sr import SCENES,DEGRADATIONS
    dev=[("development",name+"-"+str(v)) for name in SCENES for v in (0,1)]
    reports=[]
    for kind,name,module in (("shallow","motionfg-neural-sr-v1",shallow),
                             ("deep","motionfg-deep-sr-v1",deep),
                             ("temporal","motionfg-neural-temporal-sr-v1",temporal)):
        folder=root/name;raw=(folder/"model.json").read_bytes()
        model=json.loads(raw)
        report=json.loads((folder/"report.json").read_text(encoding="utf-8"))
        if kind=="shallow":
            shallow.validate_model(model)
            cases=dev;conditions=DEGRADATIONS
            modes=("bilinear","lanczos3","bounded-projection","neural","neural-projected")
            baseline="bounded-projection";candidates=("neural","neural-projected");reset=None
            if report["training_seeds"]!=[shallow.TRAIN_SEED,shallow.TRAIN_SEED+23] or report["validation_seeds"]!=[shallow.TRAIN_SEED+1000,shallow.TRAIN_SEED+1007]:
                raise ValueError("Unexpected shallow seed manifest")
            rows=[dict(r,split="development",scene=r["scene"]+"-"+str(r["variant"]),
                       condition=r["degradation"],sha256=r["output_sha256"]) for r in report["results"]]
        else:
            module.validate(model)
            seed=module.SEED
            ntrain=23 if kind=="deep" else 15
            nval=7 if kind=="deep" else 5
            if (report["train_seeds"]!=[seed,seed+ntrain] or report["validation_seeds"]!=[seed+1000,seed+1000+nval]
                    or report["test_seeds"]!=[seed+2000,seed+2007]):
                raise ValueError("Unexpected deep/temporal seed manifest")
            cases=dev+[("unseen-seeds",str(s)) for s in range(seed+2000,seed+2008)]
            modes=module.MODES;candidates=modes[1:] if kind=="deep" else modes[2:]
            baseline="bounded-projection" if kind=="deep" else "temporal"
            conditions=DEGRADATIONS if kind=="deep" else temporal.CONDITIONS
            reset=None if kind=="deep" else "reset"
            rows=[dict(r,condition=r["degradation"]) for r in report["results"]] if kind=="deep" else report["results"]
        results=assess(dict(report,results=rows),raw,cases,modes,baseline,candidates,conditions,reset)
        reports.append(dict(kind=kind,model_sha256=report["model_sha256"],results=results))
        for r in results:
            print("NEURAL_SR_QUALITY",json.dumps(dict(kind=kind,mode=r["mode"],decision=r["decision"],
                violations=len(r["violations"]),groups=r["groups"]),sort_keys=True,allow_nan=False),flush=True)
    (root/"neural-sr-quality.json").write_text(json.dumps(reports,indent=2,allow_nan=False)+"\n",encoding="utf-8")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__);p.add_argument("--root",type=Path);p.add_argument("--self-test",action="store_true")
    args=p.parse_args()
    if args.self_test:self_test()
    if args.root:run(args.root)
    elif not args.self_test:p.error("Provide --root or --self-test")
