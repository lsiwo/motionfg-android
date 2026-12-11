#!/usr/bin/env python3
"""Verify exact-cost RGB fractional refinement and compare same-input reconstruction."""
from __future__ import annotations
import argparse
import json
import math
from pathlib import Path
import struct
import subprocess
from statistics import mean

import motionfg_rgb_coverage as cov
import motionfg_rgb_motion as integer
import motionfg_rgb_effects_scene as effects
import motionfg_fractional_quality_gate as quality_gate
import motionfg_rgb_coherent as coherent
import motionfg_rgb_coherent_hybrid as coherent_hybrid
import motionfg_rgb_coherent_sequence as coherent_sequence
import motionfg_rgb_known_motion as known_motion
import motionfg_rgb_affine_epe as affine_epe
import motionfg_rgb_boundary_guard as boundary
import motionfg_rgb_evidence_guard as evidence_guard
from motionfg_rgb_temporal_aa import TRANSFERS,MAX_CODE,metrics,rgb_encode,rgb_decode,save

def sample64(p,w,h,x8,y8):
    x,u=divmod(x8,8)
    y,v=divmod(y8,8)
    xx,yy=min(x+1,w-1),min(y+1,h-1)
    ids=(y*w+x,y*w+xx,yy*w+x,yy*w+xx)
    weights=((8-u)*(8-v),u*(8-v),(8-u)*v,u*v)
    return tuple(sum(q*p[i][c] for i,q in zip(ids,weights)) for c in range(3))

def cost(a, b, w, h, i, dx, dy):
    y, x = divmod(i, w)
    left, right = max(0, x - 1), min(w - 1, x + 1)
    top, bottom = max(0, y - 1), min(h - 1, y + 1)
    if (abs(dx) > 32 or abs(dy) > 32
            or 8 * left + dx < 0 or 8 * right + dx > 8 * (w - 1)
            or 8 * top + dy < 0 or 8 * bottom + dy > 8 * (h - 1)):
        return None

    # An integer translation samples one texel. Keep the same /64 numerator
    # as the fractional branch so the independent oracle compares exact costs.
    if dx % 8 == 0 and dy % 8 == 0:
        offset = (dy // 8) * w + dx // 8
        total = 0
        for yy in range(top, bottom + 1):
            for index in range(yy * w + left, yy * w + right + 1):
                r, g, blue = a[index]
                tr, tg, tb = b[index + offset]
                total += abs(r - tr) + abs(g - tg) + abs(blue - tb)
        return 64 * total

    total = 0
    for yy in range(top, bottom + 1):
        for xx in range(left, right + 1):
            r, g, blue = a[yy * w + xx]
            tr, tg, tb = sample64(b, w, h, 8 * xx + dx, 8 * yy + dy)
            total += abs(64 * r - tr) + abs(64 * g - tg) + abs(64 * blue - tb)
    return total

def oracle(a,b,w,h,i,seed):
    sx,sy,c=seed
    sx,sy=sx*8,sy*8
    best=(sx,sy)
    score=cost(a,b,w,h,i,*best)
    if c<=0: return best
    for step in (2,1):
        cx,cy=best if step==1 else (sx,sy)
        radius=1 if step==1 else 4
        for j in range(-radius,radius+1):
            for k in range(-radius,radius+1):
                dx,dy=cx+k*step,cy+j*step
                if abs(dx-sx)>8 or abs(dy-sy)>8: continue
                v=cost(a,b,w,h,i,dx,dy)
                if v is not None and v<score:
                    best,score=(dx,dy),v
    return best

def prepare(a,b,w,h,tr,binary):
    maximum=MAX_CODE[tr]
    raw=struct.pack(">IIH",w,h,maximum)+b"".join(struct.pack(">HHH",*p) for p in a+b)
    proc=subprocess.run([str(Path(binary).resolve()),"--rgb-fractional"],input=raw,
                        capture_output=True,check=True,timeout=30)
    n=w*h
    if len(proc.stdout)!=48*n: raise ValueError("Invalid native output length")
    f,r,fc,rc=[],[],[],[]
    for k,(dx,dy,c,rel) in enumerate(struct.iter_unpack(">iidd",proc.stdout)):
        y,x=divmod(k%n,w)
        if not (-32<=dx<=32 and -32<=dy<=32 and 0<=8*x+dx<=8*(w-1)
                and 0<=8*y+dy<=8*(h-1) and math.isfinite(c) and 0<=c<=1
                and math.isfinite(rel) and 0<=rel<=1):
            raise ValueError("Invalid fractional evidence")
        (f if k<n else r).append((dx/8,dy/8,c))
        (fc if k<n else rc).append(rel)
    return a,b,w,h,tr,f,r,fc,rc

def cycle(field,other,w,h):
    out=[]
    for i,(dx,dy,c) in enumerate(field):
        y,x=divmod(i,w)
        u,v=x+dx,y+dy
        ix,iy=math.floor(u),math.floor(v)
        xx,yy=min(ix+1,w-1),min(iy+1,h-1)
        fx,fy=u-ix,v-iy
        ids=(iy*w+ix,iy*w+xx,yy*w+ix,yy*w+xx)
        weights=((1-fx)*(1-fy),fx*(1-fy),(1-fx)*fy,fx*fy)
        bx,by,bc=(sum(q*other[j][k] for j,q in zip(ids,weights)) for k in range(3))
        out.append(c*bc/(1+(dx+bx)**2+(dy+by)**2))
    return out

def verify_pair(a,b,w,h,tr,base,refined,full=False):
    changed=0
    for k,left,right in ((5,a,b),(6,b,a)):
        for i,(seed,m) in enumerate(zip(base[k],refined[k])):
            assert seed[2]==m[2]
            before=cost(left,right,w,h,i,seed[0]*8,seed[1]*8)
            dx,dy=round(m[0]*8),round(m[1]*8)
            after=cost(left,right,w,h,i,dx,dy)
            assert before is not None and after is not None and after<=before
            if (dx,dy)!=(seed[0]*8,seed[1]*8):
                assert after<before
                changed+=1
            if full: assert (dx,dy)==oracle(left,right,w,h,i,seed)
    for k,other,rel in ((5,6,7),(6,5,8)):
        expected=cycle(refined[k],refined[other],w,h)
        assert max(abs(a-b) for a,b in zip(expected,refined[rel]))<=2e-12
    return changed

# Fixed experimental policy, not fitted to the evaluation scenes.
MIN_RELIABILITY=.15
MIN_COST_GAIN=.10
MAX_CYCLE_PASSES=3
CYCLE_TOLERANCE=2e-12


def accept_refinement(seed,m,before,after,base_rel,new_rel):
    return (seed[:2]!=m[:2] and before is not None and after is not None
            and before>0 and after<before and after<=before*(1-MIN_COST_GAIN)
            and new_rel>=MIN_RELIABILITY and new_rel+CYCLE_TOLERANCE>=base_rel)


def guarded_pair(base,refined):
    """Select only evidence-supported subpixel vectors, then revalidate mixed cycle.

    No truth or region labels are used. Simultaneous pruning only removes
    proposed changes; an unresolved mixture falls back to the exact integer pair.
    """
    if base[:5]!=refined[:5]:raise ValueError("Mismatched fractional endpoints")
    a,b,w,h,tr,*_=base
    selected=[]
    for k,left,right in ((5,a,b),(6,b,a)):
        ids=set()
        for i,(seed,m) in enumerate(zip(base[k],refined[k])):
            if seed[:2]==m[:2]:continue
            before=cost(left,right,w,h,i,seed[0]*8,seed[1]*8)
            after=cost(left,right,w,h,i,round(m[0]*8),round(m[1]*8))
            if accept_refinement(seed,m,before,after,base[k+2][i],refined[k+2][i]):
                ids.add(i)
        selected.append(ids)
    proposed=sum(map(len,selected))
    for _ in range(MAX_CYCLE_PASSES):
        if not any(selected):return base,{"proposed":proposed,"selected":0,"pair_fallback":False}
        f,r=([refined[k][i] if i in ids else m for i,m in enumerate(base[k])]
             for k,ids in zip((5,6),selected))
        fc,rc=cycle(f,r,w,h),cycle(r,f,w,h)
        keep=[{i for i in ids if rel[i]>=MIN_RELIABILITY
               and rel[i]+CYCLE_TOLERANCE>=base[k][i]}
              for ids,rel,k in zip(selected,(fc,rc),(7,8))]
        if keep==selected:
            result=(*base[:5],f,r,fc,rc)
            return result,{"proposed":proposed,"selected":sum(map(len,selected)),"pair_fallback":False}
        selected=keep
    return base,{"proposed":proposed,"selected":0,"pair_fallback":True}


def verify_guarded(base,refined,result,diagnostics):
    a,b,w,h,tr,*_=base
    changes=0
    for k,left,right in ((5,a,b),(6,b,a)):
        for i,(seed,m) in enumerate(zip(base[k],result[k])):
            assert m==seed or m==refined[k][i]
            if m[:2]==seed[:2]:continue
            before=cost(left,right,w,h,i,seed[0]*8,seed[1]*8)
            after=cost(left,right,w,h,i,round(m[0]*8),round(m[1]*8))
            assert accept_refinement(seed,m,before,after,base[k+2][i],result[k+2][i])
            changes+=1
    assert changes==diagnostics["selected"]<=diagnostics["proposed"]
    if not changes:assert result==base
    else:
        for k,other,rel in ((5,6,7),(6,5,8)):
            assert max(abs(a-b) for a,b in zip(cycle(result[k],result[other],w,h),result[rel]))<=2e-12


def guard_self_test():
    seed=(0,0,1.);m=(.5,0,1.)
    assert accept_refinement(seed,m,100,80,.2,.3)
    assert not accept_refinement(seed,m,100,95,.2,.3)
    assert not accept_refinement(seed,m,100,80,.4,.3)
    assert not accept_refinement(seed,m,100,80,.1,.14)
    assert not accept_refinement(seed,seed,100,80,.2,.3)
    assert not accept_refinement(seed,m,0,0,.2,.3)
    assert not accept_refinement(seed,m,100,None,.2,.3)
    # Exact flat ambiguity must preserve original field and reliability.
    p=((0,0,0),)*9
    field=[(0,0,0.)]*9;rel=[0.]*9
    flat=(p,p,3,3,"sRGB",field,field,rel,rel)
    result,d=guarded_pair(flat,flat)
    assert result==flat and d["proposed"]==d["selected"]==0
    print("RGB_FRACTIONAL_GUARD: policy and flat fallback fixtures passed",flush=True)


def run_pairs(binary,out):
    guard_self_test()
    boundary.self_test()
    evidence_guard.self_test()
    quality_gate.self_test()
    coherent.self_test()
    coherent_hybrid.self_test()
    out.mkdir(parents=True,exist_ok=True)
    rows=[];coherent_rows=[];hybrid_rows=[];boundary_rows=[];evidence_rows=[]
    changed=0
    # A small independent oracle checks every selected candidate.
    for tr in TRANSFERS:
        w,h=8,6
        maximum=MAX_CODE[tr]
        b=tuple(((i*73+i*i*19)%maximum,(i*31+i*i*7)%maximum,(i*17+i*i*13)%maximum)
                for i in range(w*h))
        a=tuple(tuple((v+32)//64 for v in sample64(b,w,h,
                    min(8*(w-1),8*(i%w)+3),min(8*(h-1),8*(i//w)+2))) for i in range(w*h))
        base=integer.prepare(a,b,w,h,tr,binary)
        refined=prepare(a,b,w,h,tr,binary)
        changed+=verify_pair(a,b,w,h,tr,base,refined,True)
        guarded,d=guarded_pair(base,refined)
        verify_guarded(base,refined,guarded,d)
    if not changed: raise AssertionError("No fractional correction exercised")
    print("RGB_FRACTIONAL_PARITY",json.dumps({"oracle_vectors":192,"changed_vectors":changed}),flush=True)
    for raw in (b"",struct.pack(">IIH",1,1,255)+bytes(11),struct.pack(">IIH",1,1,255)+bytes(13),
                struct.pack(">IIH",65,65,1023)):
        p=subprocess.run([str(Path(binary).resolve()),"--rgb-fractional"],input=raw,capture_output=True,timeout=30)
        assert p.returncode!=0 and not p.stdout
    for tr in TRANSFERS:
        w,h=40,28
        cases=[("development",cov.SCENES[seed%len(cov.SCENES)],seed)
               for seed in range(cov.SEED+4000,cov.SEED+4006)]
        cases += [("heldout",cov.SCENES[seed%len(cov.SCENES)],seed)
                  for seed in range(cov.SEED+12000,cov.SEED+12006)]
        cases += [("heldout",name,seed) for name in effects.SCENES for seed in (12031,12032)]
        for split,name,seed in cases:
            def reference(t):
                if name in effects.SCENES:return effects.scene(name,w,h,seed,t,tr)[0]
                return cov.scene(name,w,h,seed,t,tr)
            a=tuple(rgb_encode(p,tr) for p in reference(0.))
            b=tuple(rgb_encode(p,tr) for p in reference(1.))
            base=integer.prepare(a,b,w,h,tr,binary)
            refined=prepare(a,b,w,h,tr,binary)
            corrected=verify_pair(a,b,w,h,tr,base,refined)
            guarded,d=guarded_pair(base,refined)
            verify_guarded(base,refined,guarded,d)
            # Direction reversal must preserve the same selected field.
            swap=lambda p:(p[1],p[0],*p[2:5],p[6],p[5],p[8],p[7])
            reversed_guard,reversed_d=guarded_pair(swap(base),swap(refined))
            assert reversed_guard==swap(guarded) and reversed_d==d
            border_pair,bd=boundary.select(base,refined,cost,cycle)
            reversed_border,rbd=boundary.select(swap(base),swap(refined),cost,cycle)
            assert reversed_border==swap(border_pair) and rbd==bd
            assert bd['proposed']==corrected
            previous_border=None
            evidence_pair,ed=evidence_guard.select(base,refined,MAX_CODE[tr],cost,cycle)
            reverse_evidence,red=evidence_guard.select(swap(base),swap(refined),MAX_CODE[tr],cost,cycle)
            assert reverse_evidence==swap(evidence_pair) and red==ed
            assert ed["boundary_selected"]==bd["selected"]
            assert ed["selected"]==sum(p[:2]!=q[:2] for k in (5,6) for p,q in zip(base[k],evidence_pair[k]))
            assert all(p==q or p==r for k in (5,6) for p,q,r in zip(evidence_pair[k],base[k],border_pair[k]))
            previous_evidence=None
            shift=coherent.estimate(a,b,w,h,MAX_CODE[tr])
            previous={}
            prev_truth=None
            previous_coherent=None
            previous_hybrid=None
            for t in cov.PHASES:
                truth=reference(t)
                prefix=(out if split=="development" else out/"heldout")/tr/name/str(seed)/str(t)
                for mode,pair in (("integer",base),("fractional",refined),("guarded",guarded)):
                    output=cov.render(pair,None,t,"baseline")
                    rows.append({"split":split,"transfer":tr,"scene":name,"seed":seed,"phase":t,"mode":mode,
                                 "refined_vectors":0 if mode=="integer" else corrected if mode=="fractional" else d["selected"],
                                 "proposed_vectors":d["proposed"] if mode=="guarded" else 0,
                                 "pair_fallback":d["pair_fallback"] if mode=="guarded" else False,
                                 **metrics(truth,output,tr,prev_truth,previous.get(mode))})
                    previous[mode]=output
                    if mode=="integer":baseline=output
                    save(prefix/(mode+".ppm"),output,w,h,tr)
                border_output=cov.render(border_pair,None,t,'baseline')
                if not bd['selected']:assert border_output==baseline
                boundary_rows.append(dict(split=split,transfer=tr,scene=name,seed=seed,phase=t,
                    mode='boundary',**bd,**metrics(truth,border_output,tr,prev_truth,previous_border)))
                previous_border=border_output
                evidence_output=cov.render(evidence_pair,None,t,'baseline')
                if not ed['selected']:assert evidence_output==baseline
                evidence_rows.append(dict(split=split,transfer=tr,scene=name,seed=seed,phase=t,
                    mode='evidence_guard',**ed,**metrics(truth,evidence_output,tr,prev_truth,previous_evidence)))
                previous_evidence=evidence_output
                candidate,admitted=coherent.reconstruct(a,b,w,h,MAX_CODE[tr],t,baseline,
                    lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr),shift)
                changed_pixels=sum(x!=y for x,y in zip(candidate,baseline))
                assert 0<=changed_pixels<=admitted<=w*h
                if shift is None:assert candidate==baseline
                coherent_rows.append({"split":split,"transfer":tr,"scene":name,"seed":seed,"phase":t,
                    "mode":"coherent","shift_eighths":shift,"admitted":admitted,"changed":changed_pixels,
                    **metrics(truth,candidate,tr,prev_truth,previous_coherent)})
                previous_coherent=candidate
                save(prefix/"coherent.ppm",candidate,w,h,tr)
                combined,counts=coherent_hybrid.reconstruct(base,t,baseline,candidate,shift,
                    lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr))
                assert 0<=counts["changed"]<=counts["admitted"]<=counts["proposed"]==changed_pixels
                assert sum(x!=y for x,y in zip(combined,baseline))==counts["changed"]
                assert all(x==z or x!=y for x,y,z in zip(baseline,candidate,combined))
                reverse,reverse_counts=coherent_hybrid.reconstruct(swap(base),1-t,baseline,candidate,
                    None if shift is None else tuple(-v for v in shift),
                    lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr))
                assert reverse==combined and reverse_counts==counts
                hybrid_rows.append({"split":split,"transfer":tr,"scene":name,"seed":seed,"phase":t,
                    "mode":"coherent_hybrid","shift_eighths":shift,**counts,
                    **metrics(truth,combined,tr,prev_truth,previous_hybrid)})
                previous_hybrid=combined
                save(prefix/"coherent-hybrid.ppm",combined,w,h,tr)
                save(prefix/"reference.ppm",tuple(rgb_encode(p,tr) for p in truth),w,h,tr)
                prev_truth=truth
    summaries=[]
    for tr in TRANSFERS:
        for mode in ("integer","fractional","guarded"):
            part=[r for r in rows if r["split"]=="development" and r["transfer"]==tr and r["mode"]==mode]
            summary={"transfer":tr,"mode":mode,"count":len(part),
                     "refined_vectors":sum(r["refined_vectors"] for r in part)//len(cov.PHASES),
                     "proposed_vectors":sum(r["proposed_vectors"] for r in part)//len(cov.PHASES),
                     "fallback_pairs":sum(r["pair_fallback"] for r in part)//len(cov.PHASES)}
            for k in ("linear_rgb_mae","linear_rgb_rmse","signal_rgb_mae","temporal_linear_delta_mae","luma_mae_nits"):
                values=[r[k] for r in part if k in r]
                if values: summary[k]=mean(values)
            summaries.append(summary)
            print("RGB_FRACTIONAL",json.dumps(summary,sort_keys=True),flush=True)
    development=[r for r in rows if r["split"]=="development"]
    heldout=[r for r in rows if r["split"]=="heldout"]
    assert len(development)==108 and len(heldout)==180
    # Keep the existing development report and its summary contract.
    (out/"report.json").write_text(json.dumps({"schema":1,"results":development,"summaries":summaries},
                                             indent=2,allow_nan=False)+"\n",encoding="utf-8")
    gate=quality_gate.assess(rows)
    (out/"quality-gate.json").write_text(json.dumps({"schema":1,"heldout_results":heldout,**gate},
                                                     indent=2,allow_nan=False)+"\n",encoding="utf-8")
    for group in gate["groups"]:
        print("RGB_FRACTIONAL_QUALITY_GROUP",json.dumps(group,sort_keys=True),flush=True)
    print("RGB_FRACTIONAL_QUALITY_GATE",gate["decision"],
          "regressions="+str(len(gate["regressions"])),flush=True)
    assert len(coherent_rows)==96
    # Same existing admission policy, independently applied to this candidate.
    coherent_gate=quality_gate.assess([r for r in rows if r["mode"]=="integer"]
                                     +[dict(r,mode="guarded") for r in coherent_rows])
    (out/"coherent-report.json").write_text(json.dumps({"schema":1,"results":coherent_rows,
        "baseline":[r for r in rows if r["mode"]=="integer"],**coherent_gate},
        indent=2,allow_nan=False)+"\n",encoding="utf-8")
    for group in coherent_gate["groups"]:
        selected=[r for r in coherent_rows if r["split"]==group["split"] and r["transfer"]==group["transfer"]]
        print("RGB_COHERENT_GROUP",json.dumps({**group,"admitted":sum(r["admitted"] for r in selected),
            "changed":sum(r["changed"] for r in selected),
            "shift_pairs":sum(r["shift_eighths"] is not None for r in selected)//len(cov.PHASES)},sort_keys=True),flush=True)
    print("RGB_COHERENT_GATE",coherent_gate["decision"],
          "regressions="+str(len(coherent_gate["regressions"])),flush=True)
    assert len(hybrid_rows)==96
    hybrid_gate=quality_gate.assess([r for r in rows if r["mode"]=="integer"]
                                   +[dict(r,mode="guarded") for r in hybrid_rows])
    (out/"coherent-hybrid-report.json").write_text(json.dumps({"schema":1,"results":hybrid_rows,
        "baseline":[r for r in rows if r["mode"]=="integer"],**hybrid_gate},
        indent=2,allow_nan=False)+"\n",encoding="utf-8")
    for group in hybrid_gate["groups"]:
        selected=[r for r in hybrid_rows if r["split"]==group["split"] and r["transfer"]==group["transfer"]]
        print("RGB_COHERENT_HYBRID_GROUP",json.dumps({**group,**{
            k:sum(r[k] for r in selected) for k in ("proposed","admitted","changed")}},
            sort_keys=True),flush=True)
    print("RGB_COHERENT_HYBRID_GATE",hybrid_gate["decision"],
          "regressions="+str(len(hybrid_gate["regressions"])),flush=True)
    assert len(boundary_rows)==96
    boundary_gate=quality_gate.assess([r for r in rows if r["mode"]=="integer"]
                                      +[dict(r,mode="guarded") for r in boundary_rows])
    (out/"boundary-guard-report.json").write_text(json.dumps(
        dict(schema=1,results=boundary_rows,**boundary_gate),indent=2,allow_nan=False)+"\n",encoding="utf-8")
    for group in boundary_gate["groups"]:
        selected=[r for r in boundary_rows if r["split"]==group["split"] and r["transfer"]==group["transfer"]]
        print("RGB_BOUNDARY_GUARD_GROUP",json.dumps({**group,**{
            k:sum(r[k] for r in selected)//len(cov.PHASES)
            for k in ("proposed","border_rejected","cost_rejected","selected")}},sort_keys=True),flush=True)
    print("RGB_BOUNDARY_GUARD_GATE",boundary_gate["decision"],
        "regressions="+str(len(boundary_gate["regressions"])),flush=True)
    assert len(evidence_rows)==96
    evidence_gate=quality_gate.assess([r for r in rows if r["mode"]=="integer"]
                                      +[dict(r,mode="guarded") for r in evidence_rows])
    (out/"evidence-guard-report.json").write_text(json.dumps(
        dict(schema=1,results=evidence_rows,**evidence_gate),indent=2,allow_nan=False)+"\n",encoding="utf-8")
    for group in evidence_gate["groups"]:
        selected=[r for r in evidence_rows if r["split"]==group["split"] and r["transfer"]==group["transfer"]]
        print("RGB_EVIDENCE_GUARD_GROUP",json.dumps({**group,**{
            k:sum(r[k] for r in selected)//len(cov.PHASES)
            for k in ("boundary_selected","proposed","selected","unresolved")}},sort_keys=True),flush=True)
    print("RGB_EVIDENCE_GUARD_GATE",evidence_gate["decision"],
        "regressions="+str(len(evidence_gate["regressions"])),flush=True)

def run_stage(stage,binary,out):
    out.mkdir(parents=True,exist_ok=True)
    if stage=="pairs":
        run_pairs(binary,out)
    elif stage=="known":
        known_motion.run(binary,out,prepare,guarded_pair,cost,cycle)
    elif stage=="affine":
        affine_epe.run(binary,out,integer.prepare,prepare,guarded_pair,verify_pair,verify_guarded,cost,cycle)
    elif stage=="sequence":
        coherent_sequence.run(binary,out)
    else:
        raise ValueError("Unknown fractional stage")


def run(binary,out,workers=1):
    from motionfg_parallel_stages import STAGES,run_stages
    if workers==1:
        for stage in STAGES:
            run_stage(stage,binary,out)
    else:
        run_stages(Path(__file__),binary,out,workers)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    parser.add_argument("--workers",type=int,choices=(1,2,3,4),default=1)
    parser.add_argument("--stage",choices=("pairs","known","affine","sequence"))
    args=parser.parse_args()
    if args.stage:
        if args.workers!=1:parser.error("--stage cannot be combined with parallel workers")
        run_stage(args.stage,args.binary,args.out)
    else:
        run(args.binary,args.out,args.workers)
