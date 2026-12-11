"""Direct affine motion error; analytic coordinates are evaluator-only."""
import json
import math
import motionfg_rgb_confidence_audit as confidence
import motionfg_rgb_boundary_guard as boundary
import motionfg_rgb_evidence_guard as evidence
import motionfg_rgb_paired_epe as paired
from statistics import mean

# name, dx, dy, angle in radians, scale
CASES=(("integer_control",2.,-1.,0.,1.),
       ("rotation",.375,-.25,.075,1.),
       ("zoom",-.375,.25,0.,1.065),
       ("combined",.625,-.375,-.065,.95))
BINS=(0.,.01,.05,.15,1.)
W=H=24


def transform(case,x,y,reverse=False):
    _,dx,dy,angle,scale=case
    cx,cy=(W-1)/2,(H-1)/2
    c,s=math.cos(angle),math.sin(angle)
    u,v=x-cx,y-cy
    if reverse:
        u,v=(u-dx)/scale,(v-dy)/scale
        return cx+c*u+s*v,cy-s*u+c*v
    return cx+scale*(c*u-s*v)+dx,cy+scale*(s*u+c*v)+dy


def frame(case,second,tr):
    scale=1. if tr=="sRGB" else .18
    def pixel(x,y):
        if second:x,y=transform(case,x,y,True)
        return tuple(scale*(.5+.18*math.sin(.37*x+.19*y+k*1.7)
            +.16*math.cos(.23*x-.43*y+k*.8)+.10*math.sin(.67*x+.57*y+k)) for k in range(3))
    return tuple(tuple(sum(p[k] for p in samples)/4 for k in range(3))
        for y in range(H) for x in range(W)
        for samples in ([pixel(x+ox,y+oy) for ox in (-.25,.25) for oy in (-.25,.25)],))


def reference(case,reverse=False):
    def inside(x,y):return 0<=x<=W-1 and 0<=y<=H-1
    result=[]
    for y in range(H):
        for x in range(W):
            u,v=transform(case,x,y,reverse)
            region="outside"
            if inside(u,v):
                full=all(inside(x+ox,y+oy) and inside(*transform(case,x+ox,y+oy,reverse))
                         for ox in (-1,1) for oy in (-1,1))
                region="interior" if full else "border"
            result.append((u-x,v-y,region))
    return result


def summarize(errors):
    return dict(count=len(errors),epe=mean(errors) if errors else None,
                rmse=math.sqrt(mean(e*e for e in errors)) if errors else None,
                above_half=sum(e>.5 for e in errors),above_one=sum(e>1. for e in errors))


def evaluate(field,reliability,truth):
    if len(field)!=len(truth) or len(reliability)!=len(truth):
        raise ValueError("Mismatched field")
    regions={k:[] for k in ("interior","border")}
    bins=[[] for _ in range(len(BINS)-1)]
    outside=0
    for (dx,dy,_),rel,(tx,ty,region) in zip(field,reliability,truth):
        if not all(math.isfinite(v) for v in (dx,dy,rel,tx,ty)) or not 0<=rel<=1:
            raise ValueError("Invalid field evidence")
        if region=="outside":outside+=1;continue
        error=math.hypot(dx-tx,dy-ty)
        regions[region].append(error)
        k=next(i for i in range(len(bins)) if rel<BINS[i+1] or i==len(bins)-1)
        bins[k].append(error)
    assert sum(map(len,regions.values()))+outside==len(truth)
    assert sum(map(len,bins))==len(truth)-outside
    return dict(regions={k:summarize(v) for k,v in regions.items()},outside=outside,
                reliability_bins=[dict(lo=BINS[i],hi=BINS[i+1],**summarize(v)) for i,v in enumerate(bins)])


def self_test():
    for case in CASES:
        for x,y in ((0,0),(12,13),(23,23)):
            q=transform(case,x,y)
            p=transform(case,*q,True)
            assert math.hypot(p[0]-x,p[1]-y)<1e-10
        for tr in ("sRGB","PQ"):
            a,b=(frame(case,t,tr) for t in (False,True))
            assert a!=b and len(a)==len(b)==W*H
            assert all(math.isfinite(c) and 0<=c<=1 for f in (a,b) for p in f for c in p)
        for rev in (False,True):
            truth=reference(case,rev)
            perfect=[(dx,dy,1.) for dx,dy,_ in truth]
            result=evaluate(perfect,[.15]*len(truth),truth)
            assert all(r["epe"]==0 for r in result["regions"].values() if r["count"])
            assert result["reliability_bins"][-1]["count"]==len(truth)-result["outside"]
            if case[0]=="integer_control":
                sign=-1 if rev else 1
                assert all(dx==sign*2 and dy==-sign for dx,dy,_ in truth)
    result=evaluate([(3.,4.,1.),(.5,0.,1.),(9.,9.,1.)],[.01,.05,1.],
                    [(0.,0.,"interior"),(0.,0.,"border"),(0.,0.,"outside")])
    assert result["regions"]["interior"]["epe"]==5
    assert result["regions"]["border"]["above_half"]==0
    assert result["reliability_bins"][1]["count"]==result["reliability_bins"][2]["count"]==1
    assert result["outside"]==1
    print("RGB_AFFINE_EPE: analytic geometry, region partition and reliability bin fixtures passed",flush=True)


def aggregate(parts):
    n=sum(p["count"] for p in parts)
    return dict(count=n,epe=sum(p["count"]*p["epe"] for p in parts if p["count"])/n if n else None,
                above_half=sum(p["above_half"] for p in parts),above_one=sum(p["above_one"] for p in parts))


def run(binary,out,integer_prepare,fractional_prepare,guarded_pair,verify_pair,verify_guarded,cost,cycle):
    from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,rgb_encode
    self_test()
    confidence.self_test()
    rows=[];audit={};border_rows=[];evidence_rows=[]
    for tr in TRANSFERS:
        for case in CASES:
            a,b=(tuple(rgb_encode(p,tr) for p in frame(case,t,tr)) for t in (False,True))
            base=integer_prepare(a,b,W,H,tr,binary)
            refined=fractional_prepare(a,b,W,H,tr,binary)
            verify_pair(a,b,W,H,tr,base,refined)
            guarded,d=guarded_pair(base,refined)
            verify_guarded(base,refined,guarded,d)
            border,bd=boundary.select(base,refined,cost,cycle)
            selected,ed=evidence.select(base,refined,MAX_CODE[tr],cost,cycle)
            pair_rows=[]
            for rev,j in ((False,5),(True,6)):
                result=paired.compare(base[j],selected[j],reference(case,rev))
                pair_rows.append(dict(transfer=tr,scene=case[0],direction='reverse' if rev else 'forward',**result))
            assert ed['selected']==sum(r['outside_changed']+sum(s['changed'] for s in r['regions'].values()) for r in pair_rows)
            evidence_rows.extend(pair_rows)
            for rev,k in ((False,5),(True,6)):
                border_rows.append(dict(transfer=tr,scene=case[0],direction='reverse' if rev else 'forward',
                    **evaluate(border[k],border[k+2],reference(case,rev))))
            for mode,pair in (("integer",base),("fractional",refined),("guarded",guarded)):
                # Evaluate the same vector field with two distinct evidence scores.
                # No changes to the vectors or renderer weights.
                new_scores=confidence.scores(pair,MAX_CODE[tr],cost) if mode!="guarded" else None
                for rev,k in ((False,5),(True,6)):
                    if new_scores is not None:
                        key=(tr,case[0],mode,"reverse" if rev else "forward")
                        audit[key]=confidence.observations(pair[k],pair[k+2],new_scores[int(rev)],reference(case,rev))
                    rows.append(dict(transfer=tr,scene=case[0],mode=mode,direction="reverse" if rev else "forward",
                        **evaluate(pair[k],pair[k+2],reference(case,rev))))
    assert len(rows)==48
    groups=[]
    for tr in TRANSFERS:
        for mode in ("integer","fractional","guarded"):
            part=[r for r in rows if r["transfer"]==tr and r["mode"]==mode]
            group=dict(transfer=tr,mode=mode,regions={k:aggregate([r["regions"][k] for r in part])
                for k in ("interior","border")},outside=sum(r["outside"] for r in part),
                reliability_bins=[dict(lo=BINS[i],hi=BINS[i+1],**aggregate([r["reliability_bins"][i] for r in part]))
                                  for i in range(len(BINS)-1)])
            groups.append(group)
            print("RGB_AFFINE_EPE_GROUP",json.dumps(group,sort_keys=True,allow_nan=False),flush=True)
    (out/"affine-epe-report.json").write_text(json.dumps(dict(schema=1,results=rows,groups=groups),
        indent=2,allow_nan=False)+"\n",encoding="utf-8")
    audit_rows=[];audit_groups=[]
    assert len(audit)==32
    for (tr,name,mode,direction),values in sorted(audit.items()):
        for source in ("legacy","experimental"):
            audit_rows.append(dict(transfer=tr,scene=name,mode=mode,direction=direction,
                source=source,thresholds=confidence.summarize(values,source)))
    for tr in TRANSFERS:
        for mode in ("integer","fractional"):
            values=[p for key,part in audit.items() if key[0]==tr and key[2]==mode for p in part]
            for source in ("legacy","experimental"):
                group=dict(transfer=tr,mode=mode,source=source,
                    thresholds=confidence.summarize(values,source))
                audit_groups.append(group)
                print("RGB_CONFIDENCE_AUDIT_GROUP",json.dumps(group,sort_keys=True,allow_nan=False),flush=True)
    (out/"confidence-audit-report.json").write_text(json.dumps(dict(schema=1,results=audit_rows,groups=audit_groups),
        indent=2,allow_nan=False)+"\n",encoding="utf-8")
    assert len(border_rows)==16
    border_groups=[]
    for tr in TRANSFERS:
        part=[r for r in border_rows if r["transfer"]==tr]
        group=dict(transfer=tr,regions={k:aggregate([r["regions"][k] for r in part])
                 for k in ("interior","border")},outside=sum(r["outside"] for r in part))
        border_groups.append(group)
        print("RGB_BOUNDARY_AFFINE_GROUP",json.dumps(group,sort_keys=True,allow_nan=False),flush=True)
    (out/"boundary-affine-report.json").write_text(json.dumps(dict(schema=1,results=border_rows,groups=border_groups),
        indent=2,allow_nan=False)+"\n",encoding="utf-8")
    assert len(evidence_rows)==16
    paired.report(evidence_rows,out,"affine")
    print("RGB_EVIDENCE_EPE_AFFINE fields=16",flush=True)
    print("RGB_AFFINE_EPE pairs=8 directional_fields=48",flush=True)


if __name__=="__main__":self_test()
