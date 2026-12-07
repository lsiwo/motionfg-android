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
    public static void main(String[] args){
        for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()){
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
