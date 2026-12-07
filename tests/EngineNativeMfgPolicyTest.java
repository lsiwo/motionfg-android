package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

final class EngineNativeMfgPolicyTest {
    private static int checks;
    private static final double[] MIN={.2,.5,.8}; // test inputs, not production thresholds
    private static void check(boolean ok) { if(!ok) throw new AssertionError("check "+checks); checks++; }
    private static EngineNativeMfgPolicy.Plan plan(int requested,int previous,int cap,boolean reset,long now,
            long base,long period,long age,long phase,double confidence,double[] min) {
        return EngineNativeMfgPolicy.choose(requested,previous,cap,reset,0,100,now,base,period,age,2,10,phase,5,confidence,min);
    }
    private static void expect(EngineNativeMfgPolicy.Plan p,int m,EngineNativeMfgPolicy.Reason reason) {
        check(p.multiplier==m && p.reason==reason && p.targets().length==m-1 && p.deadlines().length==m-1);
    }
    private static EngineNativeMfgPolicy.Plan select(int prev,int cap,long base,long period,long phase,double confidence) {
        return plan(4,prev,cap,false,110,base,period,200,phase,confidence,MIN);
    }
    public static void main(String[] args) {
        EngineNativeMfgPolicy.Reason yes=EngineNativeMfgPolicy.Reason.SELECTED;
        expect(select(4,4,150,20,8,1),4,yes);
        expect(select(1,4,150,20,8,1),2,yes);
        expect(select(2,4,150,20,8,1),3,yes);
        expect(select(4,2,150,20,8,1),2,yes);
        expect(select(4,1,150,20,8,1),1,EngineNativeMfgPolicy.Reason.CAPACITY);
        expect(select(4,4,150,30,8,1),3,yes);
        expect(select(4,4,150,40,8,1),2,yes);
        expect(select(4,4,150,51,8,1),1,EngineNativeMfgPolicy.Reason.CAPACITY);
        expect(select(4,4,150,20,8,.6),3,yes);
        expect(select(4,4,150,20,8,.3),2,yes);
        expect(select(4,4,150,20,8,.1),1,EngineNativeMfgPolicy.Reason.CONFIDENCE);
        expect(select(4,4,110,20,8,1),3,yes);
        expect(select(4,4,95,20,8,1),2,yes);
        expect(select(4,4,80,20,8,1),1,EngineNativeMfgPolicy.Reason.BUDGET);
        expect(select(4,4,150,20,Long.MAX_VALUE,1),1,EngineNativeMfgPolicy.Reason.BUDGET);
        expect(select(4,4,Long.MAX_VALUE,20,8,1),1,EngineNativeMfgPolicy.Reason.INVALID);
        expect(plan(4,4,4,true,110,150,20,200,8,1,MIN),1,EngineNativeMfgPolicy.Reason.RESET);
        expect(plan(4,4,4,false,301,150,20,200,8,1,MIN),1,EngineNativeMfgPolicy.Reason.STALE);
        expect(plan(4,4,4,false,99,150,20,200,8,1,MIN),1,EngineNativeMfgPolicy.Reason.INVALID);
        expect(plan(4,4,4,false,110,150,20,200,8,Double.NaN,MIN),1,EngineNativeMfgPolicy.Reason.INVALID);
        expect(plan(4,4,4,false,110,150,20,200,8,1,new double[]{.8,.5,.2}),1,EngineNativeMfgPolicy.Reason.INVALID);
        expect(select(4,4,280,20,8,1),1,EngineNativeMfgPolicy.Reason.BUDGET);
        EngineNativeMfgPolicy.Plan p=select(4,4,150,20,8,1);
        check(Arrays.equals(p.targets(),new long[]{25,50,75}));
        check(Arrays.equals(p.deadlines(),new long[]{175,200,225}));
        long[] copy=p.targets();copy[0]=0;check(p.targets()[0]==25);
        EngineNativeFrameBatch.Identity id=new EngineNativeFrameBatch.Identity(1,1);
        EngineNativeFrameBatch.Request q=p.request(id,1,1,EngineRgbReconstructionReference.Transfer.SRGB_REC709,new short[3],new short[]{255,255,255});
        AtomicInteger solves=new AtomicInteger();
        EngineNativeFrameBatch.Result r=EngineNativeFrameBatch.run(q,(a,b,w,h,m)->{solves.incrementAndGet();return new byte[48];},()->110,()->id);
        check(r.size()==3 && solves.get()==1 && r.target(1)==50 && r.frameIfCurrent(1,id,120)[0]==188);
        check(EngineNativeFrameBatch.run(q,(a,b,w,h,m)->new byte[48],()->171,()->id).size()==0);
        try {select(4,1,150,20,8,1).request(id,1,1,EngineRgbReconstructionReference.Transfer.SRGB_REC709,new short[3],new short[3]);throw new AssertionError();}
        catch(IllegalStateException expected){checks++;}
        System.out.println("NATIVE_MFG_POLICY: "+checks+" checks passed");
    }
}
