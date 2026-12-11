package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import dev.lsiwo.motionfg.EngineInferenceGate.Reason;
import dev.lsiwo.motionfg.EngineRgbReconstructionReference.Transfer;

/** Research-only prepared batch integration. No GL, runtime activation or queue.
 * Reuses existing plan, scene and confidence policies. Publication remains the
 * caller's responsibility and must be serialized with capture identity changes. */
final class EnginePreparedSceneBatch {
    enum Status { COMPLETE, REAL_ONLY, REJECTED }
    static final class Result {
        final Status status;
        final Reason reason;
        private final EngineNativeFrameBatch.Identity id;
        private final EngineNativeMfgPolicy.Plan plan;
        private final long completed;
        private final short[][] frames;
        private Result(Status status,Reason reason,EngineNativeFrameBatch.Identity id,
                EngineNativeMfgPolicy.Plan plan,long completed,short[][] frames) {
            this.status=status;this.reason=reason;this.id=id;this.plan=plan;this.completed=completed;this.frames=frames;
        }
        int size() {return frames==null?0:frames.length;}
        short[] frameIfCurrent(int index,EngineNativeFrameBatch.Identity current,long now) {
            if(frames==null||index<0||index>=frames.length||current==null)return null;
            return EngineInferenceGate.after(id.generation,id.sequence,current.generation,current.sequence,
                    plan.older,completed,now,plan.deadlines()[index],plan.maxAge,plan.reserve,true)==Reason.READY
                    ?frames[index].clone():null;
        }
    }
    private static Result rejected(Reason reason) {return new Result(Status.REJECTED,reason,null,null,0,null);}
    private static Result realOnly() {return new Result(Status.REAL_ONLY,null,null,null,0,null);}
    private EnginePreparedSceneBatch() {}
    static Result run(short[] sourceA,short[] sourceB,int w,int h,Transfer tr,
            EngineNativeMfgPolicy.Plan plan,EngineNativeFrameBatch.Identity id,EngineNativeFrameBatch.Solver solver,
            LongSupplier clock,Supplier<EngineNativeFrameBatch.Identity> current,
            EngineNativeMotionConfidence.Limits motion,EngineNativeSceneGuard.Limits scene) {
        long pixels=(long)w*h;
        if(plan==null||id==null||clock==null||current==null||motion==null||scene==null||tr==null
                ||w<=0||h<=0||pixels>EngineNativeMotionReference.MAX_PIXELS||sourceA==null||sourceB==null
                ||sourceA.length!=3*pixels||sourceB.length!=3*pixels)return rejected(Reason.INVALID);
        if(plan.multiplier==1)return realOnly();
        if(plan.reason!=EngineNativeMfgPolicy.Reason.SELECTED||plan.multiplier<2||plan.multiplier>4)
            return rejected(Reason.INVALID);
        long[] targets=plan.targets(),deadlines=plan.deadlines();
        if(targets.length!=plan.multiplier-1||deadlines.length!=targets.length)return rejected(Reason.INVALID);
        try {
            // Snapshot all caller-owned pixel input before any external callbacks.
            short[] a=sourceA.clone(),b=sourceB.clone();
            for(short[] f:new short[][]{a,b})for(short v:f)if(v<0||v>tr.maximum)return rejected(Reason.INVALID);
            if(Arrays.equals(a,b))return realOnly();
            long started=clock.getAsLong();
            if(started<plan.now)return rejected(Reason.INVALID);
            long[] last={started};
            LongSupplier sampled=()->last[0]=clock.getAsLong();
            Supplier<EnginePreparedDeadlineGate.Identity> identity=()->{
                EngineNativeFrameBatch.Identity actual=current.get();
                return actual==null?null:new EnginePreparedDeadlineGate.Identity(actual.generation,actual.sequence);
            };
            EnginePreparedDeadlineGate gate=new EnginePreparedDeadlineGate(
                    new EnginePreparedDeadlineGate.Identity(id.generation,id.sequence),
                    plan.older,plan.newer,started,deadlines[0],plan.maxAge,plan.reserve,sampled,identity);
            long reconstruction=plan.perPhase*targets.length;
            if(!gate.getAsBoolean())return rejected(gate.reason());
            Reason reason=before(plan,id,current.get(),last[0],deadlines[0],solver!=null,reconstruction);
            if(reason!=Reason.READY)return rejected(reason);
            EngineNativeSceneGuard.Evidence evidence=EngineNativeSceneGuard.evaluate(a,b,w,h,tr.maximum,scene);
            if(!gate.getAsBoolean())return rejected(gate.reason());
            if(evidence.kind!=EngineNativeSceneGuard.Kind.CONTINUE)return realOnly();
            reason=before(plan,id,current.get(),last[0],deadlines[0],true,reconstruction);
            if(reason!=Reason.READY)return rejected(reason);
            byte[] field=solver.estimate(a.clone(),b.clone(),w,h,tr.maximum);
            if(!gate.getAsBoolean())return rejected(gate.reason());
            if(!EngineNativeMotionReference.valid(field,w,h))return rejected(Reason.BAD_OUTPUT);
            EngineNativeMotionConfidence.Evidence confidence=EngineNativeMotionConfidence.evaluate(a,b,w,h,tr.maximum,field,motion);
            if(!gate.getAsBoolean())return rejected(gate.reason());
            if(!confidence.admitted)return rejected(Reason.LOW_CONFIDENCE);
            // Do not start reconstruction when the remaining estimated cost cannot fit.
            if(reconstruction>deadlines[0]-last[0]-plan.reserve)return rejected(Reason.BUDGET);
            double[] phases=new double[targets.length];
            for(int i=0;i<targets.length;i++)phases[i]=(double)(targets[i]-plan.older)/(plan.newer-plan.older);
            short[][] frames=EngineRgbLutCandidate.renderBatchGuarded(a,b,w,h,tr,phases,plan.newer-plan.older,false,field,gate);
            if(frames==null)return rejected(gate.reason());
            if(!gate.getAsBoolean())return rejected(gate.reason());
            return new Result(Status.COMPLETE,Reason.READY,id,plan,last[0],frames);
        } catch(RuntimeException failure) {return rejected(Reason.BAD_OUTPUT);}
    }
    private static Reason before(EngineNativeMfgPolicy.Plan p,EngineNativeFrameBatch.Identity id,
            EngineNativeFrameBatch.Identity current,long now,long deadline,boolean available,long reconstruction) {
        if(current==null)return Reason.STALE;
        return EngineInferenceGate.before(true,available,id.generation,id.sequence,current.generation,current.sequence,
                p.older,now,deadline,p.maxAge,p.pre,p.flow,reconstruction,p.reserve);
    }
}
