package dev.lsiwo.motionfg;

import java.util.Arrays;

final class EngineNativeCapturePairTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void invalid(Runnable r) {
        try {r.run();}catch(IllegalArgumentException expected){checks++;return;}
        throw new AssertionError("Invalid input accepted");
    }
    private static byte[] rgba() {return new byte[]{1,2,3,-1,4,5,6,-1,-1,-128,9,-1,10,11,12,-1};}
    private static EngineNativeCapturePair.Frame frame(long gen,long index,long time) {
        return new EngineNativeCapturePair.Frame(gen,index,time,2,2,rgba());
    }
    public static void main(String[] args) {
        byte[] raw=rgba();EngineNativeCapturePair.Frame f=new EngineNativeCapturePair.Frame(1,0,10,2,2,raw);
        raw[8]=0;
        check(Arrays.equals(f.pixels(),new short[]{255,128,9,10,11,12,1,2,3,4,5,6}));
        short[] copy=f.pixels();copy[0]=0;check(f.pixels()[0]==255);
        invalid(()->new EngineNativeCapturePair.Frame(1,0,0,2,2,rgba()));
        invalid(()->new EngineNativeCapturePair.Frame(1,0,10,65,64,rgba()));
        invalid(()->new EngineNativeCapturePair.Frame(1,0,10,2,2,new byte[15]));
        byte[] alpha=rgba();alpha[3]=0;invalid(()->new EngineNativeCapturePair.Frame(1,0,10,2,2,alpha));
        EngineNativeCapturePair pairs=new EngineNativeCapturePair();
        check(pairs.accept(f).status==EngineNativeCapturePair.Status.STALE);
        pairs.reset(1);check(pairs.accept(f).status==EngineNativeCapturePair.Status.PRIMED);
        check(pairs.accept(f).status==EngineNativeCapturePair.Status.STALE);
        check(pairs.accept(frame(1,1,9)).status==EngineNativeCapturePair.Status.STALE);
        EngineNativeCapturePair.Frame b=frame(1,1,20);
        EngineNativeCapturePair.Offer p=pairs.accept(b);
        check(p.status==EngineNativeCapturePair.Status.PAIRED&&p.older==f&&p.newer==b);
        check(pairs.accept(frame(1,3,30)).status==EngineNativeCapturePair.Status.GAP);
        check(pairs.accept(frame(1,4,40)).status==EngineNativeCapturePair.Status.PAIRED);
        check(pairs.accept(frame(1,5,100_000_041L)).status==EngineNativeCapturePair.Status.GAP);
        check(pairs.accept(frame(1,6,100_000_051L)).status==EngineNativeCapturePair.Status.PAIRED);
        invalid(()->pairs.accept(new EngineNativeCapturePair.Frame(1,7,100_000_061L,1,4,rgba())));
        check(pairs.accept(frame(1,7,100_000_061L)).status==EngineNativeCapturePair.Status.PAIRED);
        check(pairs.accept(frame(2,0,1)).status==EngineNativeCapturePair.Status.STALE);
        pairs.reset(2);check(pairs.accept(frame(1,8,100_000_071L)).status==EngineNativeCapturePair.Status.STALE);
        check(pairs.accept(frame(2,0,1)).status==EngineNativeCapturePair.Status.PRIMED);
        check(pairs.accept(frame(2,1,100_000_001L)).status==EngineNativeCapturePair.Status.PAIRED);
        invalid(()->pairs.reset(2));invalid(()->pairs.reset(1));invalid(()->pairs.accept(null));
        System.out.println("NATIVE_CAPTURE_PAIR: "+checks+" checks passed");
    }
}
