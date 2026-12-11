package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

final class EngineNativeFrameBatchTest {
    private static final EngineNativeFrameBatch.Identity ID=new EngineNativeFrameBatch.Identity(1,2);
    private static final EngineRgbReconstructionReference.Transfer SDR=EngineRgbReconstructionReference.Transfer.SRGB_REC709;
    private static int checks;
    private static void check(boolean ok) { if(!ok) throw new AssertionError("check "+checks); checks++; }
    private static EngineNativeFrameBatch.Request request(short[] a,short[] b,boolean reset,long older,long newer,long[] targets,long[] deadlines) {
        return new EngineNativeFrameBatch.Request(ID,1,1,SDR,a,b,older,newer,targets,deadlines,reset,100,2,10,8,5);
    }
    private static void rejected(EngineNativeFrameBatch.Result r,EngineInferenceGate.Reason reason) {
        check(r.status==EngineNativeFrameBatch.Status.REJECTED && r.reason==reason && r.size()==0 && r.frameIfCurrent(0,ID,120)==null);
    }
    private static void invalid(Runnable r) {
        try { r.run(); } catch(IllegalArgumentException expected) { checks++;return; }
        throw new AssertionError("Invalid batch accepted");
    }
    public static void main(String[] args) {
        short[] a={0,0,0},b={255,255,255};long[] targets={25,50,75},deadlines={150,160,170};
        EngineNativeFrameBatch.Request q=request(a,b,false,0,100,targets,deadlines);
        a[0]=255; b[0]=0; targets[0]=99;deadlines[0]=0;
        AtomicInteger solves=new AtomicInteger();AtomicLong now=new AtomicLong(110);
        AtomicReference<EngineNativeFrameBatch.Identity> current=new AtomicReference<>(ID);
        EngineNativeFrameBatch.Solver solver=(x,y,w,h,m)->{solves.incrementAndGet();check(x[0]==0&&y[0]==255);x[0]=1;return new byte[48];};
        EngineNativeFrameBatch.Result r=EngineNativeFrameBatch.run(q,solver,now::get,current::get);
        check(r.status==EngineNativeFrameBatch.Status.COMPLETE && r.size()==3 && solves.get()==1);
        for(int i=0;i<3;i++) {
            check(r.target(i)==25L*(i+1));
            short[] expected=EngineRgbReconstructionReference.render(new short[3],new short[]{255,255,255},1,1,SDR,.25*(i+1),100,false,new byte[48]);
            check(Arrays.equals(r.frameIfCurrent(i,ID,120),expected));
        }
        short[] copy=r.frameIfCurrent(1,ID,120);copy[0]=0;
        check(r.frameIfCurrent(1,ID,120)[0]==188);
        check(r.frameIfCurrent(0,ID,146)==null && r.frameIfCurrent(1,ID,146)!=null);
        check(r.frameIfCurrent(0,new EngineNativeFrameBatch.Identity(1,3),120)==null);
        check(r.frameIfCurrent(0,ID,109)==null);
        for(int count=1;count<=2;count++) {
            long[] times=count==1?new long[]{40}:new long[]{20,65};
            long[] limits=count==1?new long[]{150}:new long[]{150,160};
            EngineNativeFrameBatch.Result smaller=EngineNativeFrameBatch.run(
                    request(new short[3],new short[]{255,255,255},false,0,100,times,limits),solver,now::get,current::get);
            check(smaller.size()==count);
            for(int i=0;i<count;i++)check(Arrays.equals(smaller.frameIfCurrent(i,ID,120),
                    EngineRgbReconstructionReference.render(new short[3],new short[]{255,255,255},1,1,SDR,times[i]/100.,100,false,new byte[48])));
        }
        rejected(EngineNativeFrameBatch.run(q,null,now::get,current::get),EngineInferenceGate.Reason.UNAVAILABLE);
        now.set(130);rejected(EngineNativeFrameBatch.run(q,solver,now::get,current::get),EngineInferenceGate.Reason.BUDGET);
        now.set(110);current.set(new EngineNativeFrameBatch.Identity(2,0));
        rejected(EngineNativeFrameBatch.run(q,solver,now::get,current::get),EngineInferenceGate.Reason.STALE);current.set(ID);
        rejected(EngineNativeFrameBatch.run(q,(x,y,w,h,m)->{now.set(146);return new byte[48];},now::get,current::get),EngineInferenceGate.Reason.DEADLINE);
        now.set(110);
        rejected(EngineNativeFrameBatch.run(q,(x,y,w,h,m)->{current.set(new EngineNativeFrameBatch.Identity(1,3));return new byte[48];},now::get,current::get),EngineInferenceGate.Reason.STALE);current.set(ID);
        rejected(EngineNativeFrameBatch.run(q,(x,y,w,h,m)->new byte[47],now::get,current::get),EngineInferenceGate.Reason.BAD_OUTPUT);
        byte[] bad=new byte[48];ByteBuffer.wrap(bad).putDouble(16,.5);
        rejected(EngineNativeFrameBatch.run(q,(x,y,w,h,m)->bad,now::get,current::get),EngineInferenceGate.Reason.BAD_OUTPUT);
        AtomicInteger ticks=new AtomicInteger();
        rejected(EngineNativeFrameBatch.run(q,solver,()->ticks.incrementAndGet()>=5?146:110,current::get),EngineInferenceGate.Reason.DEADLINE);
        ticks.set(0);
        rejected(EngineNativeFrameBatch.run(q,solver,()->ticks.incrementAndGet()==2?120:110,current::get),EngineInferenceGate.Reason.INVALID);
        check(EngineNativeFrameBatch.run(request(new short[3],new short[3],false,0,100,new long[]{50},new long[]{150}),solver,now::get,current::get).status==EngineNativeFrameBatch.Status.REAL_ONLY);
        check(EngineNativeFrameBatch.run(request(a,b,true,0,100,new long[]{50},new long[]{150}),solver,now::get,current::get).status==EngineNativeFrameBatch.Status.REAL_ONLY);
        check(EngineNativeFrameBatch.run(request(a,b,false,0,100_000_001L,new long[]{50},new long[]{100_000_150L}),solver,now::get,current::get).status==EngineNativeFrameBatch.Status.REAL_ONLY);
        invalid(()->request(a,b,false,0,100,new long[]{50,50},new long[]{150,160}));
        invalid(()->request(a,b,false,0,100,new long[]{10,20,30,40},new long[]{150,160,170,180}));
        invalid(()->request(a,b,false,0,100,new long[]{50,75},new long[]{160,150}));
        System.out.println("NATIVE_BATCH: "+checks+" fixture checks passed");
        if(args.length!=0) {
            EngineNativeFrameBatch.Solver nativeSolver=EngineNativeFrameBatch.openNative();check(nativeSolver!=null);
            int frames=0;
            for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
                int w=17,h=19,n=w*h;short[] x=new short[3*n],y=new short[3*n];
                for(int i=0;i<x.length;i++)x[i]=(short)((i*73L+i*19L)% (tr.maximum+1));
                for(int i=0;i<n;i++)System.arraycopy(x,3*(i/w*w+Math.max(0,i%w-8)),y,3*i,3);
                EngineNativeFrameBatch.Request nq=new EngineNativeFrameBatch.Request(ID,w,h,tr,x,y,0,100,new long[]{25,50,75},new long[]{150,160,170},false,100,2,10,8,5);
                byte[] field=nativeSolver.estimate(x,y,w,h,tr.maximum);check(field!=null);
                EngineNativeFrameBatch.Result nr=EngineNativeFrameBatch.run(nq,nativeSolver,()->110,()->ID);
                check(nr.size()==3);
                for(int i=0;i<3;i++) {
                    check(Arrays.equals(nr.frameIfCurrent(i,ID,120),EngineRgbReconstructionReference.render(x,y,w,h,tr,.25*(i+1),100,false,field)));frames++;
                }
            }
            System.out.println("NATIVE_BATCH: "+frames+" actual JNI multi-phase frames matched standalone reconstruction");
        }
    }
}
