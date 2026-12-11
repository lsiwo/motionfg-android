package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

final class EngineNativeSceneBatchTest {
    private static final EngineNativeFrameBatch.Identity ID=new EngineNativeFrameBatch.Identity(1,1);
    private static final EngineNativeSceneGuard.Limits SCENE=new EngineNativeSceneGuard.Limits(.2,.7,.5,.2,.8);
    private static final EngineNativeMotionConfidence.Limits MOTION=new EngineNativeMotionConfidence.Limits(.5,.1,1);
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static EngineNativeFrameBatch.Request request(short[] a,short[] b,EngineRgbReconstructionReference.Transfer tr){
        return new EngineNativeFrameBatch.Request(ID,1,1,tr,a,b,0,100,new long[]{50},new long[]{150},false,100,2,10,8,5);
    }

    private static EngineNativeFrameBatch.Request pair(EngineNativeFrameBatch.Identity id,short[] a,short[] b,
            long older,long newer,boolean reset,EngineRgbReconstructionReference.Transfer tr) {
        return new EngineNativeFrameBatch.Request(id,1,1,tr,a,b,older,newer,
                new long[]{older+(newer-older)/2},new long[]{newer+50},reset,100,2,10,8,5);
    }
    private static void sequenceTests(EngineRgbReconstructionReference.Transfer tr) {
        short[] dark=new short[3],bright={(short)tr.maximum,(short)tr.maximum,(short)tr.maximum},dim={1,1,1};
        EngineNativeFrameBatch.Identity priorId=new EngineNativeFrameBatch.Identity(1,0);
        EngineNativeSceneGuard.SequenceLimits seq=new EngineNativeSceneGuard.SequenceLimits(60,100,100,.01,1);
        AtomicInteger calls=new AtomicInteger();
        EngineNativeFrameBatch.Solver solver=(a,b,w,h,m)->{
            calls.incrementAndGet();ByteBuffer f=ByteBuffer.allocate(48);
            for(int i=0;i<2;i++)f.putInt(0).putInt(0).putDouble(1).putDouble(1);
            return f.array();
        };
        EngineNativeFrameBatch.Request first=pair(priorId,dark,bright,0,50,false,tr);
        EngineNativeFrameBatch.Request q=pair(ID,bright,dark,50,100,false,tr);
        EngineNativeFrameBatch.Result r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,seq);
        check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&r.sequenceEvidence.kind==EngineNativeSceneGuard.SequenceKind.FLASH_CANDIDATE&&calls.get()==0);
        check(r.frameIfCurrent(0,ID,110)==null);
        first=pair(priorId,dark,dark,0,50,false,tr);
        q=pair(ID,dark,dark,50,100,false,tr);
        r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,seq);
        check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&r.sequenceEvidence.kind==EngineNativeSceneGuard.SequenceKind.FREEZE_CANDIDATE&&calls.get()==0);
        q=pair(ID,dark,dim,50,100,false,tr);
        r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,seq);
        check(r.status==EngineNativeFrameBatch.Status.COMPLETE&&r.sequenceEvidence.kind==EngineNativeSceneGuard.SequenceKind.CONTINUE&&calls.get()==1);
        check(r.frameIfCurrent(0,ID,110)!=null&&r.frameIfCurrent(0,new EngineNativeFrameBatch.Identity(1,2),110)==null);
        EngineNativeFrameBatch.Request[] invalid={
            pair(new EngineNativeFrameBatch.Identity(2,0),dark,dark,0,50,false,tr),
            pair(new EngineNativeFrameBatch.Identity(1,1),dark,dark,0,50,false,tr),
            pair(priorId,dark,dark,0,49,false,tr),
            pair(priorId,dark,bright,0,50,false,tr),
            pair(priorId,dark,dark,0,50,true,tr),
            null
        };
        for(EngineNativeFrameBatch.Request history:invalid) {
            r=EngineNativeFrameBatch.runSequenceGuarded(q,history,solver,()->110,()->ID,MOTION,SCENE,seq);
            check(r.reason==EngineInferenceGate.Reason.INVALID&&calls.get()==1);
        }
        AtomicInteger ticks=new AtomicInteger();
        r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->ticks.incrementAndGet()==1?110:146,()->ID,MOTION,SCENE,seq);
        check(r.reason==EngineInferenceGate.Reason.DEADLINE&&calls.get()==1);
        ticks.set(0);
        r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->ticks.incrementAndGet()==1?110:130,()->ID,MOTION,SCENE,seq);
        check(r.reason==EngineInferenceGate.Reason.BUDGET&&calls.get()==1);
        AtomicInteger identities=new AtomicInteger();
        r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->110,
                ()->identities.incrementAndGet()==1?ID:new EngineNativeFrameBatch.Identity(1,2),MOTION,SCENE,seq);
        check(r.reason==EngineInferenceGate.Reason.STALE&&calls.get()==1);
        r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,
                new EngineNativeSceneGuard.SequenceLimits(49,100,100,.01,1));
        check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&r.sequenceEvidence.kind==EngineNativeSceneGuard.SequenceKind.GAP&&calls.get()==1);
    }

    private static void recoveryTests(EngineRgbReconstructionReference.Transfer tr) {
        short max=(short)tr.maximum;
        short[] dark=new short[3],bright={max,max,max},near={(short)(max-1),max,max};
        short[] red={max,0,0},blue={0,0,max},nearBlue={0,0,(short)(max-1)};
        short[] drift={(short)(max-max/20),max,max};
        EngineNativeFrameBatch.Identity priorId=new EngineNativeFrameBatch.Identity(1,0);
        EngineNativeSceneGuard.SequenceLimits seq=new EngineNativeSceneGuard.SequenceLimits(60,100,100,.01,1);
        EngineNativeMotionConfidence.Limits strict=new EngineNativeMotionConfidence.Limits(.8,.01,1,1,1);
        AtomicInteger calls=new AtomicInteger();
        EngineNativeFrameBatch.Solver solver=(a,b,w,h,m)->{
            calls.incrementAndGet();ByteBuffer f=ByteBuffer.allocate(48);
            for(int i=0;i<2;i++)f.putInt(0).putInt(0).putDouble(1).putDouble(1);
            return f.array();
        };
        EngineNativeFrameBatch.Request first=pair(priorId,dark,bright,0,50,false,tr);
        EngineNativeFrameBatch.Request q=pair(ID,bright,near,50,100,false,tr);
        EngineNativeFrameBatch.Result r=EngineNativeFrameBatch.runSequenceGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,seq);
        check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&calls.get()==0&&!r.recoveredAfterDiscontinuity());
        r=EngineNativeFrameBatch.runRecoveryGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,seq,strict);
        check(r.status==EngineNativeFrameBatch.Status.COMPLETE&&r.recoveredAfterDiscontinuity()&&r.evidence.spatialAdmitted&&calls.get()==1);
        check(r.frameIfCurrent(0,ID,110)!=null&&r.frameIfCurrent(0,ID,146)==null);
        r=EngineNativeFrameBatch.runRecoveryGuarded(pair(ID,bright,drift,50,100,false,tr),first,solver,()->110,()->ID,MOTION,SCENE,seq,strict);
        check(r.reason==EngineInferenceGate.Reason.LOW_CONFIDENCE&&r.size()==0&&!r.recoveredAfterDiscontinuity()&&calls.get()==2);
        r=EngineNativeFrameBatch.runRecoveryGuarded(pair(ID,blue,nearBlue,50,100,false,tr),
                pair(priorId,red,blue,0,50,false,tr),solver,()->110,()->ID,MOTION,SCENE,seq,strict);
        check(r.recoveredAfterDiscontinuity()&&calls.get()==3);
        r=EngineNativeFrameBatch.runRecoveryGuarded(pair(ID,bright,dark,50,100,false,tr),first,solver,()->110,()->ID,MOTION,SCENE,seq,strict);
        check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&r.sequenceEvidence.kind==EngineNativeSceneGuard.SequenceKind.FLASH_CANDIDATE&&calls.get()==3);
        r=EngineNativeFrameBatch.runRecoveryGuarded(pair(ID,bright,bright,50,100,false,tr),first,solver,()->110,()->ID,MOTION,SCENE,seq,strict);
        check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&calls.get()==3);
        r=EngineNativeFrameBatch.runRecoveryGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,
                new EngineNativeSceneGuard.SequenceLimits(49,100,100,.01,1),strict);
        check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&calls.get()==3);
        EngineNativeMotionConfidence.Limits[] invalid={MOTION,null,
            new EngineNativeMotionConfidence.Limits(.4,.01,1,1,1),
            new EngineNativeMotionConfidence.Limits(.8,.2,1,1,1)};
        for(EngineNativeMotionConfidence.Limits limit:invalid) {
            r=EngineNativeFrameBatch.runRecoveryGuarded(q,first,solver,()->110,()->ID,MOTION,SCENE,seq,limit);
            check(r.reason==EngineInferenceGate.Reason.INVALID&&calls.get()==3);
        }
        AtomicInteger ticks=new AtomicInteger();
        r=EngineNativeFrameBatch.runRecoveryGuarded(q,first,solver,()->ticks.incrementAndGet()==1?110:130,()->ID,MOTION,SCENE,seq,strict);
        check(r.reason==EngineInferenceGate.Reason.BUDGET&&calls.get()==3);
        r=EngineNativeFrameBatch.runRecoveryGuarded(q,first,solver,()->110,()->ID,strict,SCENE,seq,strict);
        check(r.reason==EngineInferenceGate.Reason.INVALID&&calls.get()==3);
        r=EngineNativeFrameBatch.runRecoveryGuarded(q,first,solver,()->110,()->ID,strict,SCENE,seq,
                new EngineNativeMotionConfidence.Limits(.9,.01,1,2,1));
        check(r.reason==EngineInferenceGate.Reason.INVALID&&calls.get()==3);
        r=EngineNativeFrameBatch.runRecoveryGuarded(pair(ID,dark,new short[]{1,1,1},50,100,false,tr),
                pair(priorId,dark,dark,0,50,false,tr),solver,()->110,()->ID,MOTION,SCENE,seq,strict);
        check(r.status==EngineNativeFrameBatch.Status.COMPLETE&&!r.recoveredAfterDiscontinuity()&&calls.get()==4);
    }
    public static void main(String[] args){
        for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()){
            sequenceTests(tr);
            recoveryTests(tr);
            short max=(short)tr.maximum;AtomicInteger calls=new AtomicInteger();
            EngineNativeFrameBatch.Solver solver=(a,b,w,h,m)->{
                calls.incrementAndGet();ByteBuffer f=ByteBuffer.allocate(48);
                for(int i=0;i<2;i++)f.putInt(0).putInt(0).putDouble(1).putDouble(1);
                return f.array();
            };
            EngineNativeFrameBatch.Request flash=request(new short[3],new short[]{max,max,max},tr);
            EngineNativeFrameBatch.Result r=EngineNativeFrameBatch.runSceneGuarded(flash,solver,()->110,()->ID,MOTION,SCENE);
            check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&r.sceneEvidence.kind==EngineNativeSceneGuard.Kind.EXPOSURE_STEP&&calls.get()==0);
            r=EngineNativeFrameBatch.runSceneGuarded(request(new short[]{max,0,0},new short[]{0,0,max},tr),solver,()->110,()->ID,MOTION,SCENE);
            check(r.status==EngineNativeFrameBatch.Status.REAL_ONLY&&r.sceneEvidence.kind==EngineNativeSceneGuard.Kind.CUT_CANDIDATE&&calls.get()==0);
            EngineNativeFrameBatch.Request normal=request(new short[3],new short[]{1,1,1},tr);
            r=EngineNativeFrameBatch.runSceneGuarded(normal,solver,()->110,()->ID,MOTION,SCENE);
            check(r.size()==1&&r.sceneEvidence.kind==EngineNativeSceneGuard.Kind.CONTINUE&&r.evidence.admitted&&calls.get()==1);
            AtomicInteger ticks=new AtomicInteger();
            r=EngineNativeFrameBatch.runSceneGuarded(normal,solver,()->ticks.incrementAndGet()==1?110:146,()->ID,MOTION,SCENE);
            check(r.reason==EngineInferenceGate.Reason.DEADLINE&&calls.get()==1);
            ticks.set(0);
            r=EngineNativeFrameBatch.runSceneGuarded(normal,solver,()->ticks.incrementAndGet()==1?110:130,()->ID,MOTION,SCENE);
            check(r.reason==EngineInferenceGate.Reason.BUDGET&&calls.get()==1);
            r=EngineNativeFrameBatch.runSceneGuarded(normal,solver,()->110,()->ID,MOTION,null);
            check(r.reason==EngineInferenceGate.Reason.INVALID&&calls.get()==1);
        }
        System.out.println("NATIVE_SCENE_BATCH: "+checks+" checks passed");
    }
}
