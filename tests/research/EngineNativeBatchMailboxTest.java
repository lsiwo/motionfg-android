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
        EngineNativeSdrUploadPacket packet=worker.claimSdrUpload(phase,120);
        check(packet!=null&&packet.target==25&&packet.width==1&&packet.height==1);
        check(worker.claimSdrUpload(phase,120)==null);
        check(worker.pixelsIfCurrent(phase,146)==null);
        EngineNativeBatchMailbox.Phase second=worker.takeNext(156);
        check(second!=null&&second.target==75&&worker.takeNext(156)==null);
        check(worker.pixelsIfCurrent(phase,120)==null&&worker.claimSdrUpload(phase,120)==null);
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
                int w=16,h=12;short[] a=new short[w*h*3],b=new short[a.length];
                int scale=tr.maximum==255?1:4;
                // Nonlinear texture and two-pixel shift from the native RGB contract fixture.
                for(int i=0;i<w*h;i++) {
                    int v=(int)((i*73L+i*i*19L)%251);
                    a[3*i]=(short)(scale*v);a[3*i+1]=(short)(scale*(250-v));a[3*i+2]=(short)(scale*v);
                }
                for(int i=0;i<w*h;i++)
                    System.arraycopy(a,3*(i/w*w+Math.max(0,i%w-2)),b,3*i,3);
                EngineNativeFrameBatch.Identity key=id(0);
                EngineNativeFrameBatch.Request q=new EngineNativeFrameBatch.Request(key,w,h,tr,a,b,0,100,
                        new long[]{25,50,75},new long[]{150,160,170},false,200,2,10,8,5);
                EngineNativeFrameBatch.Result direct=EngineNativeFrameBatch.runSceneGuarded(q,nativeSolver,()->110,()->key,MOTION,SCENE);
                EngineNativeBatchMailbox actual=new EngineNativeBatchMailbox((x,y,ww,hh,m)->{
                    nativeCalls.incrementAndGet();return nativeSolver.estimate(x,y,ww,hh,m);},MOTION,SCENE);
                actual.advance(key);check(actual.submit(q,110));
                EngineNativeBatchMailbox.Run result=actual.runNext(()->110);
                if(direct.status!=EngineNativeFrameBatch.Status.COMPLETE||result!=EngineNativeBatchMailbox.Run.COMPLETE)
                    throw new AssertionError("Positive native fixture "+tr+": direct="+direct.status+
                            " reason="+direct.reason+" mailbox="+result);
                check(direct.size()==3);
                for(int i=0;i<3;i++) {
                    EngineNativeBatchMailbox.Phase p=actual.takeNext(120);
                    check(p!=null&&java.util.Arrays.equals(actual.pixelsIfCurrent(p,120),direct.frameIfCurrent(i,key,120)));
                    EngineNativeSdrUploadPacket output=actual.claimSdrUpload(p,120);
                    check((output!=null)==(tr==SDR));
                    if(output!=null) {
                        ByteBuffer bytes=ByteBuffer.allocateDirect(w*h*4);output.copyInto(bytes);
                        byte[] rgba=new byte[bytes.remaining()];bytes.get(rgba);
                        check(java.util.Arrays.equals(new EngineNativeCapturePair.Frame(1,i,120,w,h,rgba).pixels(),
                                direct.frameIfCurrent(i,key,120)));
                        check(actual.claimSdrUpload(p,120)==null);
                    }
                }
                check(actual.takeNext(120)==null);actual.close();
            }
            check(nativeCalls.get()==2);
            // Flat nonduplicate captures cannot provide texture evidence.
            short[] flatA=new short[16*12*3],flatB=new short[flatA.length];
            java.util.Arrays.fill(flatA,(short)10);java.util.Arrays.fill(flatB,(short)11);
            EngineNativeFrameBatch.Identity flatId=id(0);
            EngineNativeFrameBatch.Request flat=new EngineNativeFrameBatch.Request(flatId,16,12,SDR,flatA,flatB,
                    0,100,new long[]{50},new long[]{150},false,200,2,10,8,5);
            EngineNativeFrameBatch.Result flatDirect=EngineNativeFrameBatch.runSceneGuarded(flat,nativeSolver,
                    ()->110,()->flatId,MOTION,SCENE);
            check(flatDirect.status==EngineNativeFrameBatch.Status.REJECTED
                    &&flatDirect.reason==EngineInferenceGate.Reason.LOW_CONFIDENCE);
            EngineNativeBatchMailbox flatMailbox=new EngineNativeBatchMailbox(nativeSolver,MOTION,SCENE);
            flatMailbox.advance(flatId);check(flatMailbox.submit(flat,110));
            check(flatMailbox.runNext(()->110)==EngineNativeBatchMailbox.Run.REJECTED&&flatMailbox.takeNext(120)==null);
            flatMailbox.close();
            // Simulated completed RGBA8 PBO readbacks; real GL capture remains separate.
            EngineNativeCapturePair pairs=new EngineNativeCapturePair();pairs.reset(4);
            int cw=16,ch=12;byte[] raw=new byte[cw*ch*4],shifted=new byte[raw.length];
            for(int i=0;i<cw*ch;i++) {
                int v=(int)((i*73L+i*i*19L)%251);
                raw[4*i]=(byte)v;raw[4*i+1]=(byte)(250-v);raw[4*i+2]=(byte)v;raw[4*i+3]=(byte)255;
            }
            for(int i=0;i<cw*ch;i++)
                System.arraycopy(raw,4*(i/cw*cw+Math.max(0,i%cw-2)),shifted,4*i,4);
            EngineNativeCapturePair.Frame first=new EngineNativeCapturePair.Frame(4,0,1,cw,ch,raw);
            check(pairs.accept(first).status==EngineNativeCapturePair.Status.PRIMED);
            EngineNativeCapturePair.Offer pair=pairs.accept(new EngineNativeCapturePair.Frame(4,1,101,cw,ch,shifted));
            check(pair.status==EngineNativeCapturePair.Status.PAIRED);
            EngineNativeFrameBatch.Identity captureId=new EngineNativeFrameBatch.Identity(pair.newer.generation,pair.newer.index);
            EngineNativeCapturePlanner.Decision planned=EngineNativeCapturePlanner.choose(pair,4,3,4,
                    111,151,20,250,2,10,8,5,1.,new double[]{.1,.2,.3});
            check(planned.status==EngineNativeCapturePlanner.Status.READY&&planned.plan.multiplier==4);
            EngineNativeFrameBatch.Request captureRequest=planned.request;
            EngineNativeBatchMailbox captureMailbox=new EngineNativeBatchMailbox(nativeSolver,MOTION,SCENE);
            captureMailbox.advance(captureId);check(captureMailbox.submit(captureRequest,111));
            EngineNativeFrameBatch.Result expected=EngineNativeFrameBatch.runSceneGuarded(captureRequest,nativeSolver,
                    ()->111,()->captureId,MOTION,SCENE);
            check(expected.status==EngineNativeFrameBatch.Status.COMPLETE);
            check(captureMailbox.runNext(()->111)==EngineNativeBatchMailbox.Run.COMPLETE);
            EngineNativeBatchMailbox.Phase capturePhase=captureMailbox.takeNext(121);
            check(capturePhase!=null&&java.util.Arrays.equals(captureMailbox.pixelsIfCurrent(capturePhase,121),
                    expected.frameIfCurrent(0,captureId,121)));
            EngineNativeCapturePair.Offer gap=pairs.accept(new EngineNativeCapturePair.Frame(4,3,201,cw,ch,shifted));
            check(gap.status==EngineNativeCapturePair.Status.GAP);
            captureMailbox.advance(new EngineNativeFrameBatch.Identity(gap.newer.generation,gap.newer.index));
            check(captureMailbox.pixelsIfCurrent(capturePhase,121)==null&&captureMailbox.takeNext(121)==null);
            check(captureMailbox.claimSdrUpload(capturePhase,121)==null);
            captureMailbox.close();
            System.out.println("NATIVE_CAPTURE_BRIDGE: simulated RGBA8 to actual JNI, then gap invalidation");
            System.out.println("NATIVE_MAILBOX: 6 actual JNI phases matched guarded synchronous result");
        }
        System.out.println("NATIVE_MAILBOX: "+checks+" checks passed");
    }
}
