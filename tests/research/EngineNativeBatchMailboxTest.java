package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

final class EngineNativeBatchMailboxTest {
    private static final EngineNativeMotionConfidence.Limits MOTION=new EngineNativeMotionConfidence.Limits(.000001,1.,.000001);
    private static final EngineNativeSceneGuard.Limits SCENE=new EngineNativeSceneGuard.Limits(.5,.9,.9,.5,.9);
    private static final EngineRgbReconstructionReference.Transfer SDR=EngineRgbReconstructionReference.Transfer.SRGB_REC709;
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static EngineNativeFrameBatch.Identity id(long sequence) {return new EngineNativeFrameBatch.Identity(1,sequence);}
    private static EngineNativeFrameBatch.Request request(EngineNativeFrameBatch.Identity id,boolean duplicate) {
        return new EngineNativeFrameBatch.Request(id,1,1,SDR,new short[]{10,20,30},
                duplicate?new short[]{10,20,30}:new short[]{11,21,31},0,100,
                new long[]{25,50,75},new long[]{150,160,170},false,200,2,10,8,5);
    }
    private static byte[] field() {
        ByteBuffer b=ByteBuffer.allocate(48);
        for(int i=0;i<2;i++)b.putInt(0).putInt(0).putDouble(1.).putDouble(1.);
        return b.array();
    }
    private static void await(CountDownLatch latch) {
        try {if(!latch.await(5,TimeUnit.SECONDS))throw new AssertionError("Timed out");}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
    }
    public static void main(String[] args) throws Exception {
        AtomicInteger calls=new AtomicInteger();
        EngineNativeBatchMailbox worker=new EngineNativeBatchMailbox((a,b,w,h,m)->{calls.incrementAndGet();return field();},MOTION,SCENE);
        worker.advance(id(0));
        check(worker.submit(request(id(0),false),110));
        check(!worker.submit(request(id(0),false),110));
        check(worker.runNext(()->110)==EngineNativeBatchMailbox.Run.COMPLETE&&calls.get()==1);
        EngineNativeBatchMailbox.Phase phase=worker.takeNext(120);
        check(phase!=null&&phase.target==25&&worker.pixelsIfCurrent(phase,120)!=null);
        check(worker.pixelsIfCurrent(phase,146)==null);
        EngineNativeBatchMailbox.Phase second=worker.takeNext(156);
        check(second!=null&&second.target==75&&worker.takeNext(156)==null);
        worker.advance(id(1));
        check(worker.pixelsIfCurrent(second,156)==null);
        check(!worker.submit(request(id(0),false),110));
        check(!worker.submit(request(id(1),false),201));
        check(worker.submit(request(id(1),true),110));
        check(worker.runNext(()->110)==EngineNativeBatchMailbox.Run.REAL_ONLY&&calls.get()==1);
        check(worker.takeNext(120)==null);
        worker.advance(id(2));check(worker.submit(request(id(2),false),110));
        worker.advance(id(3));check(worker.runNext(()->110)==EngineNativeBatchMailbox.Run.IDLE);
        worker.close();check(!worker.submit(request(id(3),false),110));
        check(worker.runNext(()->110)==EngineNativeBatchMailbox.Run.IDLE);
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        EngineNativeBatchMailbox race=new EngineNativeBatchMailbox((a,b,w,h,m)->{entered.countDown();await(release);return field();},MOTION,SCENE);
        race.advance(id(0));check(race.submit(request(id(0),false),110));
        AtomicReference<EngineNativeBatchMailbox.Run> state=new AtomicReference<>();
        Thread thread=new Thread(()->state.set(race.runNext(()->110)));
        thread.start();
        try {
            await(entered);
            race.advance(id(1));check(race.submit(request(id(1),false),110));
            check(race.runNext(()->110)==EngineNativeBatchMailbox.Run.BUSY);
            check(race.takeNext(120)==null);
        } finally {release.countDown();thread.join(6000);}
        check(!thread.isAlive()&&state.get()==EngineNativeBatchMailbox.Run.DROPPED);
        check(race.runNext(()->110)==EngineNativeBatchMailbox.Run.COMPLETE);
        check(race.takeNext(120)!=null);race.close();
        check(race.takeNext(120)==null);
        if(args.length!=0) {
            EngineNativeFrameBatch.Solver nativeSolver=EngineNativeFrameBatch.openNative();check(nativeSolver!=null);
            AtomicInteger nativeCalls=new AtomicInteger();
            for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
                int w=16,h=16;short[] a=new short[w*h*3],b;
                for(int i=0;i<a.length;i++)a[i]=(short)((i*73L+i/3*17L)%(tr.maximum+1));
                b=a.clone();b[0]=(short)((b[0]+1)%(tr.maximum+1));
                EngineNativeFrameBatch.Identity key=id(0);
                EngineNativeFrameBatch.Request q=new EngineNativeFrameBatch.Request(key,w,h,tr,a,b,0,100,
                        new long[]{25,50,75},new long[]{150,160,170},false,200,2,10,8,5);
                EngineNativeFrameBatch.Result direct=EngineNativeFrameBatch.runSceneGuarded(q,nativeSolver,()->110,()->key,MOTION,SCENE);
                EngineNativeBatchMailbox actual=new EngineNativeBatchMailbox((x,y,ww,hh,m)->{
                    nativeCalls.incrementAndGet();return nativeSolver.estimate(x,y,ww,hh,m);},MOTION,SCENE);
                actual.advance(key);check(actual.submit(q,110));
                EngineNativeBatchMailbox.Run result=actual.runNext(()->110);
                check(direct.status==EngineNativeFrameBatch.Status.COMPLETE&&result==EngineNativeBatchMailbox.Run.COMPLETE);
                for(int i=0;i<3;i++) {
                    EngineNativeBatchMailbox.Phase p=actual.takeNext(120);
                    check(p!=null&&java.util.Arrays.equals(actual.pixelsIfCurrent(p,120),direct.frameIfCurrent(i,key,120)));
                }
                check(actual.takeNext(120)==null);actual.close();
            }
            check(nativeCalls.get()==2);
            // Simulated completed RGBA8 PBO readbacks; real GL capture remains separate.
            EngineNativeCapturePair pairs=new EngineNativeCapturePair();pairs.reset(4);
            byte[] raw=new byte[16*16*4];
            for(int i=0;i<raw.length;i+=4) {
                raw[i]=(byte)(i*13);raw[i+1]=(byte)(i*17+3);raw[i+2]=(byte)(i*29+7);raw[i+3]=(byte)255;
            }
            EngineNativeCapturePair.Frame first=new EngineNativeCapturePair.Frame(4,0,1,16,16,raw);
            check(pairs.accept(first).status==EngineNativeCapturePair.Status.PRIMED);
            raw[0]++;
            EngineNativeCapturePair.Offer pair=pairs.accept(new EngineNativeCapturePair.Frame(4,1,101,16,16,raw));
            check(pair.status==EngineNativeCapturePair.Status.PAIRED);
            EngineNativeFrameBatch.Identity captureId=new EngineNativeFrameBatch.Identity(pair.newer.generation,pair.newer.index);
            EngineNativeFrameBatch.Request captureRequest=new EngineNativeFrameBatch.Request(captureId,
                    pair.newer.width,pair.newer.height,SDR,pair.older.pixels(),pair.newer.pixels(),
                    pair.older.time,pair.newer.time,new long[]{26,51,76},new long[]{151,161,171},
                    false,200,2,10,8,5);
            EngineNativeBatchMailbox captureMailbox=new EngineNativeBatchMailbox(nativeSolver,MOTION,SCENE);
            captureMailbox.advance(captureId);check(captureMailbox.submit(captureRequest,111));
            EngineNativeFrameBatch.Result expected=EngineNativeFrameBatch.runSceneGuarded(captureRequest,nativeSolver,
                    ()->111,()->captureId,MOTION,SCENE);
            check(expected.status==EngineNativeFrameBatch.Status.COMPLETE);
            check(captureMailbox.runNext(()->111)==EngineNativeBatchMailbox.Run.COMPLETE);
            EngineNativeBatchMailbox.Phase capturePhase=captureMailbox.takeNext(121);
            check(capturePhase!=null&&java.util.Arrays.equals(captureMailbox.pixelsIfCurrent(capturePhase,121),
                    expected.frameIfCurrent(0,captureId,121)));
            EngineNativeCapturePair.Offer gap=pairs.accept(new EngineNativeCapturePair.Frame(4,3,201,16,16,raw));
            check(gap.status==EngineNativeCapturePair.Status.GAP);
            captureMailbox.advance(new EngineNativeFrameBatch.Identity(gap.newer.generation,gap.newer.index));
            check(captureMailbox.pixelsIfCurrent(capturePhase,121)==null&&captureMailbox.takeNext(121)==null);
            captureMailbox.close();
            System.out.println("NATIVE_CAPTURE_BRIDGE: simulated RGBA8 to actual JNI, then gap invalidation");
            System.out.println("NATIVE_MAILBOX: 6 actual JNI phases matched guarded synchronous result");
        }
        System.out.println("NATIVE_MAILBOX: "+checks+" checks passed");
    }
}
