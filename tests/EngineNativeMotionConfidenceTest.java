package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

final class EngineNativeMotionConfidenceTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok) throw new AssertionError("check "+checks);checks++;}
    private static void reject(Runnable r) {
        try {r.run();} catch(IllegalArgumentException expected) {checks++;return;}
        throw new AssertionError("Invalid confidence input accepted");
    }
    private static byte[] swap(byte[] field) {
        byte[] out=new byte[field.length];int half=field.length/2;
        System.arraycopy(field,half,out,0,half);System.arraycopy(field,0,out,half,half);return out;
    }
    // Exact 2-pixel swap in both directions. Each link has confidence c and reliability c*c.
    private static byte[] field(double c) {
        ByteBuffer b=ByteBuffer.allocate(96);
        for(int k=0;k<2;k++) for(int i=0;i<2;i++) b.putInt(i==0?1:-1).putInt(0).putDouble(c).putDouble(c*c);
        return b.array();
    }
    private static final EngineNativeMotionConfidence.Limits LIMITS=new EngineNativeMotionConfidence.Limits(.25,.02,1.);
    private static final EngineNativeFrameBatch.Identity ID=new EngineNativeFrameBatch.Identity(1,1);
    private static EngineNativeMotionConfidence.Evidence eval(short[] a,short[] b,int max,byte[] field,EngineNativeMotionConfidence.Limits limits) {
        return EngineNativeMotionConfidence.evaluate(a,b,2,1,max,field,limits);
    }
    public static void main(String[] args) {
        for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
            short max=(short)tr.maximum;short[] a={max,0,0,0,0,max},b={0,0,max,max,0,0};
            byte[] good=field(.5),weak=field(.25);
            EngineNativeMotionConfidence.Evidence e=eval(a,b,max,good,LIMITS);
            check(e.admitted&&e.pixels==2&&e.reciprocalPairs==2&&e.trustedPairs==2&&e.trustedMovingPairs==2);
            check(e.trustedFraction==1&&e.forwardMeanReliability==.25&&e.reverseMeanReliability==.25);
            check(!eval(a,b,max,weak,LIMITS).admitted);
            check(!eval(a,b,max,new byte[96],LIMITS).admitted);
            short[] mismatch=b.clone();mismatch[0]=max;
            e=eval(a,mismatch,max,good,LIMITS);check(!e.admitted&&e.trustedFraction==.5);
            e=eval(a,mismatch,max,good,new EngineNativeMotionConfidence.Limits(.25,.02,.5));check(e.admitted&&e.trustedPairs==1);
            e=eval(mismatch,a,max,swap(good),LIMITS);check(e.trustedPairs==1&&e.reciprocalPairs==2);
            byte[] bad=good.clone();ByteBuffer.wrap(bad).putDouble(16,.5);
            reject(()->eval(a,b,max,bad,LIMITS));
            reject(()->eval(a,b,max,new byte[95],LIMITS));
            short[] invalid=a.clone();invalid[0]=-1;reject(()->eval(invalid,b,max,good,LIMITS));
            // Valid many-to-one field: only the 0->1->0 link is exactly reciprocal.
            ByteBuffer non=ByteBuffer.allocate(96);
            non.putInt(1).putInt(0).putDouble(1).putDouble(1);
            non.putInt(0).putInt(0).putDouble(1).putDouble(.5);
            non.putInt(0).putInt(0).putDouble(1).putDouble(.5);
            non.putInt(-1).putInt(0).putDouble(1).putDouble(1);
            e=eval(a,b,max,non.array(),LIMITS);check(e.reciprocalPairs==1&&e.trustedPairs==1&&!e.admitted);
            EngineNativeFrameBatch.Request q=new EngineNativeFrameBatch.Request(ID,2,1,tr,a,b,0,100,new long[]{25,50,75},new long[]{150,160,170},false,100,2,10,8,5);
            AtomicInteger solves=new AtomicInteger();
            EngineNativeFrameBatch.Result r=EngineNativeFrameBatch.runGuarded(q,(x,y,w,h,m)->{solves.incrementAndGet();return good;},()->110,()->ID,LIMITS);
            check(r.status==EngineNativeFrameBatch.Status.COMPLETE&&r.size()==3&&r.evidence.admitted&&solves.get()==1);
            for(int i=0;i<3;i++) check(Arrays.equals(r.frameIfCurrent(i,ID,120),EngineRgbReconstructionReference.render(a,b,2,1,tr,.25*(i+1),100,false,good)));
            r=EngineNativeFrameBatch.runGuarded(q,(x,y,w,h,m)->weak,()->110,()->ID,LIMITS);
            check(r.status==EngineNativeFrameBatch.Status.REJECTED&&r.reason==EngineInferenceGate.Reason.LOW_CONFIDENCE&&r.size()==0&&r.evidence.trustedPairs==0);
            check(r.frameIfCurrent(0,ID,120)==null);
            r=EngineNativeFrameBatch.runGuarded(q,(x,y,w,h,m)->bad,()->110,()->ID,LIMITS);
            check(r.reason==EngineInferenceGate.Reason.BAD_OUTPUT&&r.size()==0);
            AtomicInteger ticks=new AtomicInteger();
            r=EngineNativeFrameBatch.runGuarded(q,(x,y,w,h,m)->good,()->ticks.incrementAndGet()>=3?146:110,()->ID,LIMITS);
            check(r.reason==EngineInferenceGate.Reason.DEADLINE&&r.size()==0);
            r=EngineNativeFrameBatch.runGuarded(q,(x,y,w,h,m)->good,()->110,()->ID,null);
            check(r.reason==EngineInferenceGate.Reason.INVALID&&r.size()==0);
        }
        reject(()->new EngineNativeMotionConfidence.Limits(0,.1,.1));
        reject(()->new EngineNativeMotionConfidence.Limits(.1,Double.NaN,.1));
        reject(()->new EngineNativeMotionConfidence.Limits(.1,.1,0));
        System.out.println("NATIVE_CONFIDENCE: "+checks+" checks passed");
        if(args.length!=0) {
            EngineNativeFrameBatch.Solver solver=EngineNativeFrameBatch.openNative();check(solver!=null);
            int cases=0;
            for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
                int w=17,h=19,n=w*h;short[] a=new short[3*n],b=new short[3*n];
                for(int i=0;i<a.length;i++) a[i]=(short)((i*73L+i*19L)%(tr.maximum+1));
                for(int i=0;i<n;i++) System.arraycopy(a,3*(i/w*w+Math.max(0,i%w-8)),b,3*i,3);
                byte[] f=solver.estimate(a,b,w,h,tr.maximum);check(f!=null);
                EngineNativeMotionConfidence.Evidence e=EngineNativeMotionConfidence.evaluate(a,b,w,h,tr.maximum,f,LIMITS);
                EngineNativeMotionConfidence.Evidence rev=EngineNativeMotionConfidence.evaluate(b,a,w,h,tr.maximum,swap(f),LIMITS);
                check(e.reciprocalPairs==rev.reciprocalPairs&&e.trustedPairs==rev.trustedPairs&&e.trustedMovingPairs==rev.trustedMovingPairs);
                check(e.forwardMeanReliability==rev.reverseMeanReliability&&e.reverseMeanReliability==rev.forwardMeanReliability);
                cases++;
            }
            System.out.println("NATIVE_CONFIDENCE: "+cases+" actual JNI direction-swap evidence cases passed");
        }
    }
}
