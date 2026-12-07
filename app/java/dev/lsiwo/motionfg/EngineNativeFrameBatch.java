package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Optional synchronous research coordinator; never call on the GL thread. */
final class EngineNativeFrameBatch {
    static final int MAX_PHASES = 3;
    interface Solver {
        byte[] estimate(short[] a, short[] b, int w, int h, int maximum);
    }
    static Solver openNative() {
        EngineNativeMotionReference bridge = EngineNativeMotionReference.open();
        return bridge == null ? null : bridge::estimate;
    }
    static final class Identity {
        final long generation, sequence;
        Identity(long generation, long sequence) {
            if (generation < 0 || sequence < 0) throw new IllegalArgumentException("Invalid identity");
            this.generation = generation; this.sequence = sequence;
        }
    }
    static final class Request {
        final Identity id;
        final int w, h;
        final EngineRgbReconstructionReference.Transfer transfer;
        final long older, newer, maxAge, pre, flow, reconstruction, reserve;
        final boolean reset;
        private final short[] a, b;
        private final long[] targets, deadlines;
        Request(Identity id, int w, int h, EngineRgbReconstructionReference.Transfer transfer,
                short[] a, short[] b, long older, long newer, long[] targets, long[] deadlines,
                boolean reset, long maxAge, long pre, long flow, long reconstruction, long reserve) {
            long n = (long) w * h;
            if (id == null || w <= 0 || h <= 0 || n > EngineNativeMotionReference.MAX_PIXELS
                    || transfer == null || a == null || b == null || a.length != 3*n || b.length != 3*n
                    || older < 0 || newer <= older || targets == null || deadlines == null
                    || targets.length == 0 || targets.length > MAX_PHASES || targets.length != deadlines.length
                    || maxAge <= 0 || pre <= 0 || flow <= 0 || reconstruction <= 0 || reserve <= 0)
                throw new IllegalArgumentException("Invalid native frame batch");
            this.a = a.clone(); this.b = b.clone(); this.targets = targets.clone(); this.deadlines = deadlines.clone();
            for (short[] frame : new short[][]{this.a, this.b}) for (short code : frame)
                if (code < 0 || code > transfer.maximum) throw new IllegalArgumentException("Invalid RGB code");
            long previous = older, priorDeadline = -1;
            for (int i = 0; i < this.targets.length; i++) {
                long target = this.targets[i], deadline = this.deadlines[i];
                if (target <= previous || target >= newer || deadline <= priorDeadline || deadline < newer)
                    throw new IllegalArgumentException("Invalid target/deadline order");
                previous = target; priorDeadline = deadline;
            }
            this.id=id; this.w=w; this.h=h; this.transfer=transfer; this.older=older; this.newer=newer;
            this.reset=reset; this.maxAge=maxAge; this.pre=pre; this.flow=flow; this.reconstruction=reconstruction; this.reserve=reserve;
        }
    }
    enum Status { COMPLETE, REAL_ONLY, REJECTED }
    static final class Result {
        final Status status;
        final EngineInferenceGate.Reason reason;
        private final Request request;
        private final long completed;
        private final short[][] frames;
        final EngineNativeMotionConfidence.Evidence evidence;
        final EngineNativeSceneGuard.Evidence sceneEvidence;
        final EngineNativeSceneGuard.SequenceEvidence sequenceEvidence;
        private Result(Status status, EngineInferenceGate.Reason reason, Request request, long completed, short[][] frames) {
            this(status,reason,request,completed,frames,null);
        }
        private Result(Status status, EngineInferenceGate.Reason reason, Request request, long completed,
                short[][] frames, EngineNativeMotionConfidence.Evidence evidence) {
            this(status,reason,request,completed,frames,evidence,null);
        }
        private Result(Status status, EngineInferenceGate.Reason reason, Request request, long completed,
                short[][] frames, EngineNativeMotionConfidence.Evidence evidence, EngineNativeSceneGuard.Evidence sceneEvidence) {
            this(status,reason,request,completed,frames,evidence,sceneEvidence,null);
        }
        private Result(Status status, EngineInferenceGate.Reason reason, Request request, long completed,
                short[][] frames, EngineNativeMotionConfidence.Evidence evidence, EngineNativeSceneGuard.Evidence sceneEvidence,
                EngineNativeSceneGuard.SequenceEvidence sequenceEvidence) {
            this.status=status; this.reason=reason; this.request=request; this.completed=completed; this.frames=frames;
            this.evidence=evidence;this.sceneEvidence=sceneEvidence;this.sequenceEvidence=sequenceEvidence;
        }
        int size() { return frames == null ? 0 : frames.length; }
        boolean recoveredAfterDiscontinuity() {
            return status==Status.COMPLETE&&sequenceEvidence!=null
                    &&sequenceEvidence.kind==EngineNativeSceneGuard.SequenceKind.DISCONTINUITY;
        }
        long target(int index) {
            if (frames == null) throw new IllegalStateException("No synthetic batch");
            return request.targets[index];
        }
        /** Revalidate at presentation; caller must coordinate with context changes. */
        short[] frameIfCurrent(int index, Identity current, long now) {
            if (frames == null || index < 0 || index >= frames.length || current == null) return null;
            return check(request,current,completed,now,request.deadlines[index],true)==EngineInferenceGate.Reason.READY
                    ? frames[index].clone() : null;
        }
    }
    private EngineNativeFrameBatch() {}
    private static EngineInferenceGate.Reason check(Request q, Identity current, long previous, long now, long deadline, boolean valid) {
        if (current == null) return EngineInferenceGate.Reason.INVALID;
        return EngineInferenceGate.after(q.id.generation,q.id.sequence,current.generation,current.sequence,
                q.newer,previous,now,deadline,q.maxAge,q.reserve,valid);
    }
    private static Result rejected(EngineInferenceGate.Reason reason) {
        return new Result(Status.REJECTED,reason,null,0,null);
    }
    /** All-or-nothing batch: one solve, finish every phase before the earliest
     * presentation deadline. Reconstruction cost covers the whole batch. */
    static Result run(Request q, Solver solver, LongSupplier clock, Supplier<Identity> current) {
        return runInternal(q,solver,clock,current,null,null);
    }
    /** Explicit experimental admission; no implicit thresholds or unguarded fallback. */
    static Result runGuarded(Request q, Solver solver, LongSupplier clock, Supplier<Identity> current,
            EngineNativeMotionConfidence.Limits limits) {
        if (limits == null) return rejected(EngineInferenceGate.Reason.INVALID);
        return runInternal(q,solver,clock,current,limits,null);
    }
    /** Explicit pre-solve scene check plus post-solve confidence admission. */
    static Result runSceneGuarded(Request q, Solver solver, LongSupplier clock, Supplier<Identity> current,
            EngineNativeMotionConfidence.Limits limits, EngineNativeSceneGuard.Limits sceneLimits) {
        if(limits==null||sceneLimits==null)return rejected(EngineInferenceGate.Reason.INVALID);
        return runInternal(q,solver,clock,current,limits,sceneLimits);
    }
    private static Result runInternal(Request q, Solver solver, LongSupplier clock, Supplier<Identity> current,
            EngineNativeMotionConfidence.Limits limits, EngineNativeSceneGuard.Limits sceneLimits) {
        return runInternal(q,solver,clock,current,limits,sceneLimits,null,null,null);
    }
    /** Optional sequence admission. The preceding immutable request supplies only history,
     * not its timing budget or its synthetic output. No future-frame wait. */
    static Result runSequenceGuarded(Request q, Request history, Solver solver, LongSupplier clock,
            Supplier<Identity> current, EngineNativeMotionConfidence.Limits limits,
            EngineNativeSceneGuard.Limits sceneLimits, EngineNativeSceneGuard.SequenceLimits sequenceLimits) {
        if(history==null||limits==null||sceneLimits==null||sequenceLimits==null)
            return rejected(EngineInferenceGate.Reason.INVALID);
        return runInternal(q,solver,clock,current,limits,sceneLimits,history,sequenceLimits,null);
    }
    /** Opt-in recovery for the first ordinary pair after a discontinuity.
     * Recovery confidence must be strictly stronger, with spatial coverage. */
    static Result runRecoveryGuarded(Request q, Request history, Solver solver, LongSupplier clock,
            Supplier<Identity> current, EngineNativeMotionConfidence.Limits limits,
            EngineNativeSceneGuard.Limits sceneLimits, EngineNativeSceneGuard.SequenceLimits sequenceLimits,
            EngineNativeMotionConfidence.Limits recoveryLimits) {
        if(history==null||sceneLimits==null||sequenceLimits==null||!stronger(limits,recoveryLimits))
            return rejected(EngineInferenceGate.Reason.INVALID);
        return runInternal(q,solver,clock,current,limits,sceneLimits,history,sequenceLimits,recoveryLimits);
    }
    private static boolean stronger(EngineNativeMotionConfidence.Limits base,EngineNativeMotionConfidence.Limits recovery) {
        if(base==null||recovery==null||recovery.tileEdge==0
                ||recovery.minReliability<base.minReliability||recovery.maxCodeResidual>base.maxCodeResidual
                ||recovery.minTrustedFraction<base.minTrustedFraction
                ||(base.tileEdge!=0&&(recovery.tileEdge!=base.tileEdge
                ||recovery.minTileTrustedFraction<base.minTileTrustedFraction)))return false;
        return base.tileEdge==0||recovery.minReliability>base.minReliability
                ||recovery.maxCodeResidual<base.maxCodeResidual||recovery.minTrustedFraction>base.minTrustedFraction
                ||recovery.minTileTrustedFraction>base.minTileTrustedFraction;
    }
    private static boolean continuous(Request q,Request h) {
        return !h.reset&&q.id.generation==h.id.generation&&q.id.sequence>0
                &&h.id.sequence==q.id.sequence-1&&q.older==h.newer
                &&q.w==h.w&&q.h==h.h&&q.transfer==h.transfer&&Arrays.equals(h.b,q.a);
    }
    private static Result runInternal(Request q, Solver solver, LongSupplier clock, Supplier<Identity> current,
            EngineNativeMotionConfidence.Limits limits, EngineNativeSceneGuard.Limits sceneLimits,
            Request history, EngineNativeSceneGuard.SequenceLimits sequenceLimits,
            EngineNativeMotionConfidence.Limits recoveryLimits) {
        if (q == null || clock == null || current == null) return rejected(EngineInferenceGate.Reason.INVALID);
        if (q.reset || q.newer-q.older > 100_000_000L || (history==null&&Arrays.equals(q.a,q.b)))
            return new Result(Status.REAL_ONLY,null,null,0,null);
        try {
            long previous=clock.getAsLong(), deadline=q.deadlines[0]; Identity id=current.get();
            if (id == null) return rejected(EngineInferenceGate.Reason.INVALID);
            EngineInferenceGate.Reason reason=EngineInferenceGate.before(true,solver!=null,q.id.generation,q.id.sequence,
                    id.generation,id.sequence,q.newer,previous,deadline,q.maxAge,q.pre,q.flow,q.reconstruction,q.reserve);
            if (reason != EngineInferenceGate.Reason.READY) return rejected(reason);
            EngineNativeSceneGuard.Evidence scene=null;
            EngineNativeSceneGuard.SequenceEvidence sequence=null;
            boolean recovering=false;
            if(sceneLimits!=null) {
                if(history!=null) {
                    if(!continuous(q,history))return rejected(EngineInferenceGate.Reason.INVALID);
                    sequence=EngineNativeSceneGuard.evaluateSequence(history.a,q.a,q.b,q.w,q.h,q.transfer.maximum,
                            history.older,q.older,q.newer,sceneLimits,sequenceLimits);
                    scene=sequence.second;
                } else {
                    scene=EngineNativeSceneGuard.evaluate(q.a,q.b,q.w,q.h,q.transfer.maximum,sceneLimits);
                }
                long checked=clock.getAsLong();
                reason=check(q,current.get(),previous,checked,deadline,true);
                if(reason!=EngineInferenceGate.Reason.READY)return rejected(reason);
                recovering=recoveryLimits!=null&&sequence!=null
                        &&sequence.kind==EngineNativeSceneGuard.SequenceKind.DISCONTINUITY
                        &&scene.kind==EngineNativeSceneGuard.Kind.CONTINUE
                        &&(sequence.first.kind==EngineNativeSceneGuard.Kind.CUT_CANDIDATE
                        ||sequence.first.kind==EngineNativeSceneGuard.Kind.EXPOSURE_STEP);
                if(scene.kind!=EngineNativeSceneGuard.Kind.CONTINUE
                        ||(sequence!=null&&sequence.kind!=EngineNativeSceneGuard.SequenceKind.CONTINUE&&!recovering))
                    return new Result(Status.REAL_ONLY,null,null,0,null,null,scene,sequence);
                // Recheck remaining cost and identity after scene analysis.
                id=current.get();
                if(id==null)return rejected(EngineInferenceGate.Reason.INVALID);
                reason=EngineInferenceGate.before(true,true,q.id.generation,q.id.sequence,
                        id.generation,id.sequence,q.newer,checked,deadline,q.maxAge,q.pre,q.flow,q.reconstruction,q.reserve);
                if(reason!=EngineInferenceGate.Reason.READY)return rejected(reason);
                previous=checked;
            }
            byte[] field=solver.estimate(q.a.clone(),q.b.clone(),q.w,q.h,q.transfer.maximum);
            boolean valid=EngineNativeMotionReference.valid(field,q.w,q.h);
            long now=clock.getAsLong();
            reason=check(q,current.get(),previous,now,deadline,valid);
            if (reason != EngineInferenceGate.Reason.READY) return rejected(reason);
            previous=now;
            EngineNativeMotionConfidence.Evidence evidence=null;
            if (limits != null) {
                evidence=EngineNativeMotionConfidence.evaluate(q.a,q.b,q.w,q.h,q.transfer.maximum,field,recovering?recoveryLimits:limits);
                now=clock.getAsLong();
                reason=check(q,current.get(),previous,now,deadline,true);
                if (reason != EngineInferenceGate.Reason.READY) return rejected(reason);
                if (!evidence.admitted) return new Result(Status.REJECTED,EngineInferenceGate.Reason.LOW_CONFIDENCE,null,0,null,evidence,scene,sequence);
                previous=now;
            }
            short[][] frames=new short[q.targets.length][];
            for (int i=0;i<frames.length;i++) {
                now=clock.getAsLong();
                reason=check(q,current.get(),previous,now,deadline,true);
                if (reason != EngineInferenceGate.Reason.READY) return rejected(reason);
                previous=now;
                double t=(double)(q.targets[i]-q.older)/(q.newer-q.older);
                frames[i]=EngineRgbReconstructionReference.render(q.a,q.b,q.w,q.h,q.transfer,t,q.newer-q.older,false,field);
            }
            now=clock.getAsLong();
            reason=check(q,current.get(),previous,now,deadline,true);
            return reason==EngineInferenceGate.Reason.READY
                    ? new Result(Status.COMPLETE,reason,q,now,frames,evidence,scene,sequence) : rejected(reason);
        } catch (RuntimeException failure) {
            return rejected(EngineInferenceGate.Reason.BAD_OUTPUT);
        }
    }
}
