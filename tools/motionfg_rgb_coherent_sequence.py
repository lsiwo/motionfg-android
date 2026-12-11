"""Causal three-capture translation consistency reference; no future frame."""
import json
import math
from statistics import mean

import motionfg_rgb_coherent as coherent
import motionfg_rgb_causal_taper as taper
import motionfg_rgb_cut_evidence as cut
import motionfg_rgb_regional as regional
import motionfg_rgb_visibility as visibility
import motionfg_sequence_quality_gate as sequence_quality
import motionfg_rgb_cut_timing as cut_timing
import motionfg_rgb_independent_sequences as independent
import motionfg_rgb_coverage as coverage
import motionfg_rgb_motion as integer
from motionfg_rgb_temporal_aa import TRANSFERS, MAX_CODE, rgb_encode, rgb_decode, metrics

MAX_GAP_NS=100_000_000
MAX_SPEED_DELTA=.25
REFERENCE_NS=16_000_000
SCENES=("steady","accelerating","reversing","irregular","reset","duplicate","parallax","visual_cut","hard_cut","flash","disocclusion")
MODES=("integer","coherent","causal","causal_taper","scene_safe","regional_safe","visibility_safe","cut_midpoint")
PHASES=(.25,.5,.75)


def admit(previous,current,prior_shift,shift,previous_meta,current_meta):
    """Metadata: generation, pair sequence, older timestamp, newer timestamp."""
    if previous is None or previous_meta is None:return "WARMUP"
    pg,ps,pa,pb=previous_meta
    g,s,a,b=current_meta
    if pg!=g or ps+1!=s or pb!=a or previous[2:5]!=current[2:5] or previous[1]!=current[0]:
        return "DISCONTINUITY"
    if not (0<=pa<pb<b and 0<pb-pa<=MAX_GAP_NS and 0<b-a<=MAX_GAP_NS):
        return "GAP"
    if previous[0]==previous[1] or current[0]==current[1]:return "DUPLICATE"
    if prior_shift is None or shift is None:return "AMBIGUOUS"
    v0=tuple(x*REFERENCE_NS/(8*(pb-pa)) for x in prior_shift)
    v1=tuple(x*REFERENCE_NS/(8*(b-a)) for x in shift)
    if sum(x*y for x,y in zip(v0,v1))<=0:return "DIRECTION"
    if max(abs(x-y) for x,y in zip(v0,v1))>MAX_SPEED_DELTA:return "ACCELERATION"
    return "READY"


def self_test():
    p=((0,0,0),);q=((1,0,0),);r=((2,0,0),)
    prev=(p,q,1,1,"sRGB");cur=(q,r,1,1,"sRGB")
    pm=(1,0,0,16_000_000);cm=(1,1,16_000_000,32_000_000)
    assert admit(None,cur,None,(4,0),None,cm)=="WARMUP"
    assert admit(prev,cur,(4,0),(4,0),pm,cm)=="READY"
    assert admit(prev,cur,(4,0),(8,0),pm,(1,1,16_000_000,48_000_000))=="READY"
    assert admit(prev,cur,(4,0),(8,0),pm,cm)=="ACCELERATION"
    assert admit(prev,cur,(4,0),(-4,0),pm,cm)=="DIRECTION"
    assert admit(prev,cur,None,(4,0),pm,cm)=="AMBIGUOUS"
    assert admit(prev,cur,(4,0),(4,0),pm,(2,1,16_000_000,32_000_000))=="DISCONTINUITY"
    assert admit(prev,cur,(4,0),(4,0),pm,(1,2,16_000_000,32_000_000))=="DISCONTINUITY"
    assert admit(prev,(p,r,1,1,"sRGB"),(4,0),(4,0),pm,cm)=="DISCONTINUITY"
    assert admit(prev,cur,(4,0),(4,0),pm,(1,1,16_000_000,116_000_001))=="GAP"
    assert admit(prev,(q,q,1,1,"sRGB"),(4,0),(4,0),pm,cm)=="DUPLICATE"
    assert admit(prev,(q,r,1,1,"PQ"),(4,0),(4,0),pm,cm)=="DISCONTINUITY"
    print("RGB_COHERENT_SEQUENCE: 12 policy checks passed",flush=True)


def scene(name,index,phase,w,h,tr):
    steps={
        "steady":(.5,.5,.5,.5),
        "accelerating":(.5,.5,1.25,1.25),
        "reversing":(.5,.5,-.5,-.5),
        "irregular":(.5,1.,.5,1.),
        "reset":(.5,.5,.5,.5),
        "duplicate":(.5,0.,.5,.5),
        "parallax":(.5,.5,.5,.5),
        "visual_cut":(.5,.5,.5,.5),
        "hard_cut":(.5,.5,.5,.5),
        "flash":(.5,.5,.5,.5),
        "disocclusion":(.5,.5,.5,.5),
    }[name]
    pos=sum(steps[:index])+phase*steps[index]
    # Reset is a declared capture generation change at the second pair.
    # No semantic scene metadata enters the estimator.
    scale=1 if tr=="sRGB" else .18
    background=tuple(tuple(scale*(.5+.15*math.sin(.31*(x-pos)+c)
                +.14*math.cos(.27*(y+.5*pos)+c*.6)
                +.09*math.sin(.22*(x-pos)+.39*(y+.5*pos)))
                for c in range(3)) for y in range(h) for x in range(w))
    time=index+phase
    if name=="parallax":
        # Separate foreground moves opposite the camera/background shift.
        result=[]
        for i,p in enumerate(background):
            y,x=divmod(i,w)
            alpha=max(0.,min(1.,4.5-math.hypot(x-(16.-1.25*time),y-(9.+.5*time))))
            result.append(tuple((1-alpha)*v+alpha*scale*c for v,c in zip(p,(.92,.1,.2))))
        return tuple(result)
    if name=="visual_cut" and time>=2.:
        # Abrupt content change without a declared generation reset.
        return tuple(tuple(scale*(.42+.2*math.cos(.51*x+.38*y+c*1.7)
                +.12*math.sin(.25*x-.62*y+pos+c))
                for c in range(3)) for y in range(h) for x in range(w))
    if name=="hard_cut":
        return tuple((p[0],p[1]*.015,p[2]*.015) if time<1.5 else
                     (p[0]*.015,p[1]*.015,p[2]) for p in background)
    if name=="flash":
        return tuple(tuple(v*(1. if 2.<=time<3. else .002) for v in p) for p in background)
    if name=="disocclusion":
        # A translating opaque object covers and uncovers a textured world.
        # Its analytic mask is never passed to inference.
        result=[]
        for i,p in enumerate(background):
            y,x=divmod(i,w)
            left=4+2.25*time
            alpha=max(0.,min(1.,x-left+.5,left+7-x+.5,y-5.5,18.5-y))
            world=tuple(.65*v+.35*scale*(.5+.25*math.sin(1.2*(x-pos)+.8*y+c))
                        for c,v in enumerate(p))
            result.append(tuple((1-alpha)*v+alpha*scale*c for v,c in zip(world,(.08,.82,.22))))
        return tuple(result)
    return background


def run(binary,out):
    self_test()
    taper.self_test()
    cut.self_test()
    regional.self_test()
    visibility.self_test()
    sequence_quality.self_test()
    cut_timing.self_test()
    # Analytic reference continuity at the shared real capture, including cuts.
    for tr in TRANSFERS:
        for name in SCENES:
            for i in range(3):
                assert scene(name,i,1.,24,24,tr)==scene(name,i+1,0.,24,24,tr)
        assert scene("visual_cut",1,.75,24,24,tr)!=scene("visual_cut",1,1.,24,24,tr)
    rows=[]
    for tr in TRANSFERS:
        w=h=24
        for name in SCENES:
            ts=[0]
            for i in range(4):
                ts.append(ts[-1]+(32_000_000 if name=="irregular" and i%2 else 16_000_000))
            previous=None;pm=None;prior_shift=None;prev_truth=None;prev_outputs={}
            previous_kind=None
            for i in range(4):
                a,b=(tuple(rgb_encode(p,tr) for p in scene(name,i,t,w,h,tr)) for t in (0.,1.))
                pair=integer.prepare(a,b,w,h,tr,binary)
                shift=coherent.estimate(a,b,w,h,MAX_CODE[tr])
                cm=(2 if name=="reset" and i>=2 else 1,i,ts[i],ts[i+1])
                reason=admit(previous,pair,prior_shift,shift,pm,cm)
                evidence=cut.evaluate(pair,MAX_CODE[tr])
                kind=evidence["kind"]
                held=kind!="CONTINUE"
                history_reset=previous_kind in ("CUT_CANDIDATE","EXPOSURE_STEP")
                proposals=regional.estimate(a,b,w,h,MAX_CODE[tr]) if not held and not history_reset else ()
                anchor_a,anchor_b=scene(name,i,0.,w,h,tr),scene(name,i,1.,w,h,tr)
                for t in PHASES:
                    truth=scene(name,i,t,w,h,tr)
                    base=coverage.render(pair,None,t,"baseline")
                    candidate,n=coherent.reconstruct(a,b,w,h,MAX_CODE[tr],t,base,
                          lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr),shift)
                    guarded=candidate if reason=="READY" else base
                    tapered=taper.blend(base,candidate,t,reason,
                           lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr))
                    scene_safe=cut.select(a,base if history_reset else tapered,evidence)
                    midpoint,endpoint=cut_timing.select(a,b,base if history_reset else tapered,t,kind)
                    if held:assert endpoint in ("A","B") and midpoint==(a if endpoint=="A" else b)
                    else:assert endpoint is None and midpoint==scene_safe
                    regional_output,rd=regional.reconstruct(a,b,w,h,MAX_CODE[tr],t,base,
                           lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr),proposals)
                    assert sum(rd[k] for k in ("unsupported","conflict","residual","admitted"))==w*h
                    assert rd["changed"]==sum(x!=y for x,y in zip(base,regional_output))<=rd["admitted"]
                    regional_safe=cut.select(a,regional_output,evidence)
                    if held:assert regional_safe==a
                    elif history_reset:assert regional_safe==base
                    if held or history_reset:
                        visible,vmask=base,()
                    else:
                        visible,vmask=visibility.reconstruct(pair,t,base,MAX_CODE[tr],
                            lambda p:rgb_decode(p,tr),lambda p:rgb_encode(p,tr))
                    vchanged=tuple(j for j,(p,q) in enumerate(zip(base,visible)) if p!=q)
                    assert set(vchanged)<=set(vmask) and len(vmask)==len(set(vmask))
                    assert all(0<=c<=MAX_CODE[tr] for p in visible for c in p)
                    # Score the identical set of changed positions for both methods.
                    # Truth is used only here, after inference.
                    vbase_error=sum(abs(truth[j][c]-rgb_decode(base[j],tr)[c])
                                    for j in vchanged for c in range(3))
                    vout_error=sum(abs(truth[j][c]-rgb_decode(visible[j],tr)[c])
                                   for j in vchanged for c in range(3))
                    visibility_safe=cut.select(a,visible,evidence)
                    if held:assert visibility_safe==a
                    elif history_reset:assert visibility_safe==base
                    if held:assert scene_safe==a
                    elif history_reset:assert scene_safe==base
                    if reason!="READY":assert guarded==tapered==base
                    assert all(p==q or p!=r for p,r,q in zip(base,candidate,tapered))
                    for mode,output in (("integer",base),("coherent",candidate),
                                        ("causal",guarded),("causal_taper",tapered),("scene_safe",scene_safe),
                                        ("regional_safe",regional_safe),("visibility_safe",visibility_safe),("cut_midpoint",midpoint)):
                        previous_output=prev_outputs.get(mode)
                        original=metrics(truth,output,tr,prev_truth,previous_output)
                        # Actual display order has a real capture between each batch.
                        # Each pair contributes exactly four timeline transitions:
                        # real A -> .25 -> .5 -> .75 -> real B.
                        start=t==PHASES[0];end=t==PHASES[-1]
                        edge=metrics(truth,output,tr,anchor_a,a)["temporal_linear_delta_mae"] if start else original["temporal_linear_delta_mae"]
                        final=metrics(anchor_b,b,tr,truth,output)["temporal_linear_delta_mae"] if end else None
                        timeline=[edge]+([final] if end else [])
                        boundary=([edge] if start else [])+([final] if end else [])
                        rows.append(dict(transfer=tr,scene=name,pair=i,phase=t,mode=mode,
                            reason=reason,shift=shift,cut_kind=kind,cut_evidence=evidence,
                            real_hold=mode in ("scene_safe","regional_safe","visibility_safe","cut_midpoint") and held,
                            history_reset=mode in ("scene_safe","regional_safe","visibility_safe","cut_midpoint") and history_reset,
                            endpoint_repeat=endpoint if mode=="cut_midpoint" else None,
                            visibility_changed=len(vchanged) if mode=="visibility_safe" else 0,
                            visibility_base_error=vbase_error if mode=="visibility_safe" else 0.,
                            visibility_output_error=vout_error if mode=="visibility_safe" else 0.,
                            regional_proposals=len(proposals) if mode=="regional_safe" else 0,
                            regional_counts=rd if mode=="regional_safe" else {},
                            admitted=len(vmask) if mode=="visibility_safe" else rd["admitted"] if mode=="regional_safe" else n if mode=="coherent" or
                            (mode in ("causal","causal_taper") and reason=="READY") or
                            (mode in ("scene_safe","cut_midpoint") and reason=="READY" and not held and not history_reset) else 0,
                            changed=sum(x!=y for x,y in zip(base,output)),
                            timeline_edges=timeline,capture_boundary_edges=boundary,**original))
                        prev_outputs[mode]=output
                    prev_truth=truth
                previous,prior_shift,pm=pair,shift,cm
                previous_kind=kind
    assert len(rows)==2112
    groups=[]
    for tr in TRANSFERS:
        for name in SCENES:
            for mode in MODES:
                part=[r for r in rows if (r["transfer"],r["scene"],r["mode"])==(tr,name,mode)]
                assert len(part)==12
                timeline=[v for r in part for v in r["timeline_edges"]]
                boundary=[v for r in part for v in r["capture_boundary_edges"]]
                assert len(timeline)==16 and len(boundary)==8
                group=dict(transfer=tr,scene=name,mode=mode,frames=len(part),
                           capture_timeline_delta_mae=mean(timeline),
                           capture_boundary_delta_mae=mean(boundary),
                           ready_frames=sum(r["reason"]=="READY" for r in part),
                           changed=sum(r["changed"] for r in part),
                           held_phases=sum(r["real_hold"] for r in part),
                           history_reset_phases=sum(r["history_reset"] for r in part),
                           cut_kinds={k:sum(r["cut_kind"]==k for r in part) for k in sorted({r["cut_kind"] for r in part})},
                           linear_rgb_mae=mean(r["linear_rgb_mae"] for r in part),
                           temporal_linear_delta_mae=mean(r["temporal_linear_delta_mae"]
                               for r in part if "temporal_linear_delta_mae" in r),
                           reasons={reason:sum(r["reason"]==reason for r in part)
                                    for reason in sorted({r["reason"] for r in part})})
                if mode=="regional_safe":
                    group["proposal_pairs_sum"]=sum(r["regional_proposals"] for r in part)//len(PHASES)
                    group["regional_counts"]={k:sum(r["regional_counts"][k] for r in part)
                                              for k in ("unsupported","conflict","residual","admitted","changed")}
                if mode=="visibility_safe":
                    count=sum(r["visibility_changed"] for r in part)
                    group["visibility_changed"]=count
                    group["visibility_admitted"]=sum(r["admitted"] for r in part)
                    group["changed_region_base_mae"]=sum(r["visibility_base_error"] for r in part)/(3*count) if count else None
                    group["changed_region_output_mae"]=sum(r["visibility_output_error"] for r in part)/(3*count) if count else None
                if mode=="cut_midpoint":
                    group["endpoint_repeats"]={k:sum(r["endpoint_repeat"]==k for r in part) for k in ("A","B")}
                groups.append(group)
                print("RGB_COHERENT_SEQUENCE_GROUP",json.dumps(group,sort_keys=True),flush=True)
    (out/"coherent-sequence-report.json").write_text(json.dumps(
        {"schema":1,"results":rows,"groups":groups},indent=2,allow_nan=False)+"\n",encoding="utf-8")
    # Evaluation-only analytic events, never used to select a frame.
    events={("visual_cut",1),("hard_cut",1),("flash",1),("flash",2),("duplicate",1)}
    report=sequence_quality.assess(rows,SCENES,MODES,events)
    (out/"sequence-quality-gate.json").write_text(json.dumps(report,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    for result in report["candidates"]:
        print("RGB_SEQUENCE_QUALITY_GATE",json.dumps({
            "mode":result["mode"],"decision":result["decision"],
            "regressions":len(result["regressions"]),
            "false_hold_phases":len(result["false_hold_phases"]),
            "missed_event_phases":len(result["missed_event_phases"]),
            "groups":result["groups"]},sort_keys=True),flush=True)
    print("RGB_COHERENT_SEQUENCE frames=264 outputs=2112",flush=True)
    cut_uncertainty(binary,out)
    independent.run(binary,out,admit)


def cut_uncertainty(binary,out):
    """Same captured endpoints, four possible hidden step times; no fitting."""
    rows=[]
    for tr in TRANSFERS:
        w=h=24
        for name in ("chromatic","spatial_permutation"):
            if name=="chromatic":
                a,b=(tuple(rgb_encode(p,tr) for p in scene("hard_cut",1,t,w,h,tr)) for t in (0.,1.))
            else:
                scale=1. if tr=="sRGB" else .18
                colors=[rgb_encode(tuple(scale*c for c in p),tr) for p in ((.8,.05,.1),(.1,.6,.8))]
                a=tuple(colors[x%2] for y in range(h) for x in range(w))
                b=tuple(colors[1-x%2] for y in range(h) for x in range(w))
            pair=integer.prepare(a,b,w,h,tr,binary)
            evidence=cut.evaluate(pair,MAX_CODE[tr])
            la,lb=tuple(rgb_decode(p,tr) for p in a),tuple(rgb_decode(p,tr) for p in b)
            outputs=[]
            for t in cut_timing.PHASES:
                base=coverage.render(pair,None,t,"baseline")
                old=cut.select(a,base,evidence)
                midpoint,endpoint=cut_timing.select(a,b,base,t,evidence["kind"])
                outputs.append((t,base,old,midpoint,endpoint))
            # The hidden event time affects only truth and metrics, never output.
            for instant in cut_timing.CUT_PHASES:
                for t,base,old,midpoint,endpoint in outputs:
                    truth=cut_timing.truth(la,lb,t,instant)
                    for mode,output in (("integer",base),("older_hold",old),("cut_midpoint",midpoint)):
                        rows.append(dict(transfer=tr,scene=name,cut_phase=instant,phase=t,mode=mode,
                            kind=evidence["kind"],endpoint_repeat=endpoint if mode=="cut_midpoint" else None,
                            **metrics(truth,output,tr)))
    assert len(rows)==144
    groups=[]
    for tr in TRANSFERS:
        for name in ("chromatic","spatial_permutation"):
            for mode in ("integer","older_hold","cut_midpoint"):
                part=[r for r in rows if (r["transfer"],r["scene"],r["mode"])==(tr,name,mode)]
                assert len(part)==12
                by_instant=[dict(cut_phase=t,mae=mean(r["linear_rgb_mae"] for r in part if r["cut_phase"]==t))
                            for t in cut_timing.CUT_PHASES]
                group=dict(transfer=tr,scene=name,mode=mode,kind=part[0]["kind"],
                    mean_mae=mean(r["mae"] for r in by_instant),
                    worst_case_mae=max(r["mae"] for r in by_instant),by_instant=by_instant)
                groups.append(group)
                print("RGB_CUT_UNCERTAINTY",json.dumps(group,sort_keys=True),flush=True)
    (out/"cut-uncertainty-report.json").write_text(json.dumps(
        {"schema":1,"results":rows,"groups":groups},indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print("RGB_CUT_UNCERTAINTY phases=48 outputs=144",flush=True)
