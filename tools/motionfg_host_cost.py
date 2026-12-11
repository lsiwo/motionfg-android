"""Host-only cost baseline for actual native CLI and Python reconstruction.

Measures subprocess startup, serialization, solving and parsing together;
not a mobile GPU, JNI or capture-to-display latency estimate.
"""
import argparse
import json
import platform
from pathlib import Path
from statistics import median
from time import perf_counter_ns

REPEATS=5


def measure(fn):
    reference=fn()  # untimed warmup
    samples=[]
    for _ in range(REPEATS):
        start=perf_counter_ns();result=fn();end=perf_counter_ns()
        if result!=reference:raise AssertionError("Nondeterministic timed output")
        samples.append(end-start)
    return reference,dict(samples_ns=samples,median_ns=median(samples),max_ns=max(samples))


def self_test():
    x=[0]
    def f():x[0]+=1;return 7
    value,stats=measure(f)
    assert value==7 and x[0]==REPEATS+1 and len(stats["samples_ns"])==REPEATS
    assert 0<=stats["median_ns"]<=stats["max_ns"]
    try:measure(lambda:object())
    except AssertionError:pass
    else:raise AssertionError("Unstable result accepted")
    print("HOST_COST: measurement fixtures passed",flush=True)


def run(binary,out):
    import motionfg_rgb_motion as integer
    import motionfg_rgb_fractional as fractional
    import motionfg_rgb_coverage as coverage
    import motionfg_rgb_evidence_guard as evidence
    from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,rgb_encode
    self_test()
    rows=[]
    for tr in TRANSFERS:
        for w,h in ((24,24),(40,28)):
            for scene in ("pan","occlusion"):
                a,b=(tuple(rgb_encode(p,tr) for p in coverage.scene(scene,w,h,41021,t,tr)) for t in (0.,1.))
                base,bi=measure(lambda:integer.prepare(a,b,w,h,tr,binary))
                refined,fi=measure(lambda:fractional.prepare(a,b,w,h,tr,binary))
                fractional.verify_pair(a,b,w,h,tr,base,refined)
                (selected,diag),ei=measure(lambda:evidence.select(base,refined,MAX_CODE[tr],fractional.cost,fractional.cycle))
                for stage,stats in (("integer_cli",bi),("fractional_cli",fi),("evidence_selection",ei)):
                    rows.append(dict(transfer=tr,width=w,height=h,scene=scene,stage=stage,**stats))
                for mode,pair in (("integer",base),("fractional",refined),("evidence",selected)):
                    _,stats=measure(lambda:tuple(coverage.render(pair,None,t,"baseline") for t in coverage.PHASES))
                    rows.append(dict(transfer=tr,width=w,height=h,scene=scene,stage=mode+"_three_phases",
                                     selected_vectors=diag["selected"] if mode=="evidence" else None,**stats))
    assert len(rows)==48
    out.mkdir(parents=True,exist_ok=True)
    (out/"report.json").write_text(json.dumps(dict(schema=1,scope="host-only",platform=platform.platform(),
        python=platform.python_version(),repeats=REPEATS,results=rows),indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("HOST_COST groups=48 timed_samples=240",flush=True)


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__);p.add_argument("--binary",type=Path);p.add_argument("--out",type=Path)
    p.add_argument("--self-test",action="store_true");args=p.parse_args()
    if args.self_test:self_test()
    if args.binary and args.out:run(args.binary,args.out)
    elif not args.self_test:p.error("Provide --binary and --out or --self-test")
