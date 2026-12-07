package dev.lsiwo.motionfg;

import java.util.Arrays;

final class EngineNativeCapturePlannerTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static final double[] MIN={.1,.2,.3};
    private static EngineNativeCapturePlanner.Decision plan(EngineNativeCapturePair.Offer pair,int previous,int cap,
            long now,long age,long period,double confidence) {
        return EngineNativeCapturePlanner.choose(pair,4,previous,cap,now,151,period,age,2,10,8,5,confidence,MIN);
    }
    public static void main(String[] args) {
        EngineNativeCapturePair pairs=new EngineNativeCapturePair();pairs.reset(3);
        byte[] a={10,20,30,-1},b={11,21,31,-1};
        EngineNativeCapturePair.Offer prime=pairs.accept(new EngineNativeCapturePair.Frame(3,0,1,1,1,a));
        check(plan(prime,3,4,111,250,20,1).status==EngineNativeCapturePlanner.Status.NO_PAIR);
        EngineNativeCapturePair.Offer pair=pairs.accept(new EngineNativeCapturePair.Frame(3,1,101,1,1,b));
        EngineNativeCapturePlanner.Decision full=plan(pair,3,4,111,250,20,1);
        check(full.status==EngineNativeCapturePlanner.Status.READY&&full.plan.multiplier==4);
        check(Arrays.equals(full.plan.targets(),new long[]{26,51,76}));
        check(Arrays.equals(full.plan.deadlines(),new long[]{176,201,226}));
        check(full.request.id.generation==3&&full.request.id.sequence==1&&full.request.w==1&&full.request.h==1);
        check(full.request.older==1&&full.request.newer==101&&full.request.reconstruction==24);
        check(full.request.transfer==EngineRgbReconstructionReference.Transfer.SRGB_REC709&&full.request.maxAge==250);
        check(plan(pair,1,4,111,250,20,1).plan.multiplier==2); // gradual promotion
        check(plan(pair,3,3,111,250,20,1).plan.multiplier==3);
        check(plan(pair,3,4,111,216,20,1).plan.multiplier==3); // oldest deadline limits 4x
        check(plan(pair,3,4,111,200,20,1).plan.multiplier==2);
        EngineNativeCapturePlanner.Decision none=plan(pair,3,4,111,190,20,1);
        check(none.status==EngineNativeCapturePlanner.Status.OLDEST_DEADLINE&&none.request==null&&none.plan.multiplier==1);
        check(plan(pair,3,4,111,100,20,1).status==EngineNativeCapturePlanner.Status.STALE);
        check(plan(pair,3,4,100,250,20,1).status==EngineNativeCapturePlanner.Status.INVALID);
        check(plan(pair,3,4,111,250,51,1).status==EngineNativeCapturePlanner.Status.POLICY_FALLBACK);
        check(plan(pair,3,4,111,250,20,.05).status==EngineNativeCapturePlanner.Status.POLICY_FALLBACK);
        check(plan(pair,3,4,155,250,20,1).status==EngineNativeCapturePlanner.Status.READY);
        check(plan(pair,3,4,190,250,20,1).status==EngineNativeCapturePlanner.Status.POLICY_FALLBACK);
        EngineNativeCapturePair.Offer gap=pairs.accept(new EngineNativeCapturePair.Frame(3,3,201,1,1,b));
        check(plan(gap,3,4,211,250,20,1).request==null);
        System.out.println("NATIVE_CAPTURE_PLANNER: "+checks+" checks passed");
    }
}
