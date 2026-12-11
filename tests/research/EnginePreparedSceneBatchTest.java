package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import dev.lsiwo.motionfg.EngineInferenceGate.Reason;
import dev.lsiwo.motionfg.EngineRgbReconstructionReference.Transfer;

final class EnginePreparedSceneBatchTest {
    private static final EngineNativeMotionConfidence.Limits MOTION=new EngineNativeMotionConfidence.Limits(.000001,1.,.000001);
    private static final EngineNativeSceneGuard.Limits SCENE=new EngineNativeSceneGuard.Limits(.5,.9,.9,.5,.9);
    private static final EngineNativeFrameBatch.Identity ID=new EngineNativeFrameBatch.Identity(4,1);
    private static int checks;
    private static void check(boolean valid,String message) {
        if(!valid)throw new AssertionError(message+" check="+(checks+1));checks++;
    }
    private static EngineNativeMfgPolicy.Plan plan(int multiplier) {
        return EngineNativeMfgPolicy.choose(multiplier,3,4,false,1,101,111,151,20,250,2,10,8,5,1.,new double[]{.1,.2,.3});
    }
    private static byte[] zeroField(int w,int h,double confidence) {
        ByteBuffer b=ByteBuffer.allocate(48*w*h);
        for(int i=0;i<2*w*h;i++)b.putInt(0).putInt(0).putDouble(confidence).putDouble(confidence*confidence);
        return b.array();
    }
    private static void fixtures() {
        for(Transfer tr:Transfer.values()) {
            short[] a={10,20,30},b={11,21,31};
            AtomicInteger calls=new AtomicInteger();
            AtomicReference<EngineNativeFrameBatch.Identity> current=new AtomicReference<>(ID);
            long[] now={111};
            EngineNativeFrameBatch.Solver good=(x,y,w,h,m)->{calls.incrementAndGet();return zeroField(w,h,1.);};
            for(int m=2;m<=4;m++) {
                EngineNativeMfgPolicy.Plan p=plan(m);
                check(p.multiplier==m,"Plan");
                EnginePreparedSceneBatch.Result actual=EnginePreparedSceneBatch.run(a,b,1,1,tr,p,ID,good,()->now[0],current::get,MOTION,SCENE);
                EngineNativeFrameBatch.Result expected=EngineNativeFrameBatch.runSceneGuarded(p.request(ID,1,1,tr,a,b),good,()->now[0],current::get,MOTION,SCENE);
                check(actual.status==EnginePreparedSceneBatch.Status.COMPLETE&&expected.status==EngineNativeFrameBatch.Status.COMPLETE&&actual.size()==m-1,"Batch");
                for(int i=0;i<m-1;i++)check(Arrays.equals(expected.frameIfCurrent(i,ID,121),actual.frameIfCurrent(i,ID,121)),"Exact phase");
                short[] copy=actual.frameIfCurrent(0,ID,121);copy[0]=99;
                check(Arrays.equals(expected.frameIfCurrent(0,ID,121),actual.frameIfCurrent(0,ID,121)),"Output ownership");
                check(actual.frameIfCurrent(0,new EngineNativeFrameBatch.Identity(4,2),121)==null,"Stale delivery");
                check(actual.frameIfCurrent(0,ID,p.deadlines()[0]-p.reserve+1)==null,"Late delivery");
                check(actual.frameIfCurrent(-1,ID,121)==null&&actual.frameIfCurrent(m-1,ID,121)==null,"Index bounds");
            }
            int before=calls.get();
            check(EnginePreparedSceneBatch.run(a,a,1,1,tr,plan(4),ID,good,()->111,current::get,MOTION,SCENE).status==EnginePreparedSceneBatch.Status.REAL_ONLY&&calls.get()==before,"Duplicate");
            check(EnginePreparedSceneBatch.run(a,b,1,1,tr,plan(1),ID,good,()->111,current::get,MOTION,SCENE).status==EnginePreparedSceneBatch.Status.REAL_ONLY&&calls.get()==before,"No synthetic plan");
            current.set(new EngineNativeFrameBatch.Identity(4,2));
            check(EnginePreparedSceneBatch.run(a,b,1,1,tr,plan(4),ID,good,()->111,current::get,MOTION,SCENE).reason==Reason.STALE&&calls.get()==before,"Stale before solve");
            current.set(ID);
            check(EnginePreparedSceneBatch.run(a,b,1,1,tr,plan(4),ID,good,()->160,current::get,MOTION,SCENE).reason==Reason.BUDGET&&calls.get()==before,"No budget");
            EngineNativeFrameBatch.Solver stale=(x,y,w,h,m)->{current.set(new EngineNativeFrameBatch.Identity(5,1));return zeroField(w,h,1.);};
            check(EnginePreparedSceneBatch.run(a,b,1,1,tr,plan(4),ID,stale,()->111,current::get,MOTION,SCENE).reason==Reason.STALE,"Stale during solve");
            current.set(ID);
            EngineNativeFrameBatch.Solver late=(x,y,w,h,m)->{now[0]=172;return zeroField(w,h,1.);};
            check(EnginePreparedSceneBatch.run(a,b,1,1,tr,plan(4),ID,late,()->now[0],current::get,MOTION,SCENE).reason==Reason.DEADLINE,"Late solve");
            now[0]=111;
            check(EnginePreparedSceneBatch.run(a,b,1,1,tr,plan(4),ID,(x,y,w,h,m)->new byte[1],()->111,current::get,MOTION,SCENE).reason==Reason.BAD_OUTPUT,"Bad field");
            check(EnginePreparedSceneBatch.run(a,b,1,1,tr,plan(4),ID,(x,y,w,h,m)->zeroField(w,h,0.),()->111,current::get,MOTION,SCENE).reason==Reason.LOW_CONFIDENCE,"Low confidence");
        }
    }
    static String runNative() {
        EngineNativeFrameBatch.Solver nativeSolver=EngineNativeFrameBatch.openNative();
        if(nativeSolver==null)throw new AssertionError("JNI missing");
        int exact=0;
        for(Transfer tr:Transfer.values()) {
            int w=16,h=12,scale=tr.maximum==255?1:4;
            short[] a=new short[3*w*h],b=new short[a.length];
            for(int i=0;i<w*h;i++) {
                int v=(int)((i*73L+i*i*19L)%251);
                a[3*i]=(short)(scale*v);a[3*i+1]=(short)(scale*(250-v));a[3*i+2]=(short)(scale*v);
            }
            for(int i=0;i<w*h;i++)System.arraycopy(a,3*(i/w*w+Math.max(0,i%w-2)),b,3*i,3);
            for(int m=2;m<=4;m++) {
                EngineNativeMfgPolicy.Plan p=plan(m);
                AtomicInteger calls=new AtomicInteger();
                EngineNativeFrameBatch.Solver counted=(x,y,ww,hh,max)->{calls.incrementAndGet();return nativeSolver.estimate(x,y,ww,hh,max);};
                EnginePreparedSceneBatch.Result actual=EnginePreparedSceneBatch.run(a,b,w,h,tr,p,ID,counted,()->111,()->ID,MOTION,SCENE);
                EngineNativeFrameBatch.Result reference=EngineNativeFrameBatch.runSceneGuarded(p.request(ID,w,h,tr,a,b),nativeSolver,()->111,()->ID,MOTION,SCENE);
                if(actual.status!=EnginePreparedSceneBatch.Status.COMPLETE||reference.status!=EngineNativeFrameBatch.Status.COMPLETE||calls.get()!=1)
                    throw new AssertionError("Native scene batch "+tr+" multiplier="+m+" candidate="+actual.status+"/"+actual.reason+" reference="+reference.status+"/"+reference.reason);
                for(int i=0;i<m-1;i++) {
                    short[] expected=reference.frameIfCurrent(i,ID,121),candidate=actual.frameIfCurrent(i,ID,121);
                    if(expected==null||!Arrays.equals(expected,candidate))throw new AssertionError("Native prepared phase mismatch");
                    exact++;
                }
            }
        }
        if(exact!=12)throw new AssertionError("Incomplete native integration");
        return "PREPARED_SCENE_NATIVE: 12 exact guarded JNI phases, multipliers 2/3/4, SDR/PQ (synthetic clock)";
    }
    public static void main(String[] args) {
        fixtures();
        System.out.println("PREPARED_SCENE_FIXTURES: "+checks+" checks passed");
        if(args.length==1&&"--native".equals(args[0]))System.out.println(runNative());
        else if(args.length!=0)throw new IllegalArgumentException("Unknown option");
    }
}
