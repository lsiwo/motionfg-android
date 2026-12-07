package dev.lsiwo.motionfg;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import static android.opengl.GLES30.*;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/** Explicit device-only diagnostic. No production capture, window, overlay or swap. */
public final class EngineGpuProbeInstrumentation extends Instrumentation {
    private static final int W=16,H=12;
    private static final EngineRgbReconstructionReference.Transfer SDR=EngineRgbReconstructionReference.Transfer.SRGB_REC709;
    private static final EngineNativeMotionConfidence.Limits MOTION=new EngineNativeMotionConfidence.Limits(.000001,1.,.000001);
    private static final EngineNativeSceneGuard.Limits SCENE=new EngineNativeSceneGuard.Limits(.5,.9,.9,.5,.9);

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);start();
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        long start=System.nanoTime();
        try(GlContext context=new GlContext(GlContext.SDR,false)) {
            require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),
                    "GPU probe must not target the stable application");
            String renderer=glGetString(GL_RENDERER);
            require(renderer!=null&&!renderer.isEmpty(),"Missing GL renderer");
            EngineGlesPboRoundTrip.run(context);
            pipeline(context);
            result.putString("renderer",renderer);
            result.putLong("diagnostic_elapsed_ns",System.nanoTime()-start);
            result.putString("stream","\nMOTIONFG_GPU_PROBE: PASS (offscreen fixture, three native SDR phases)\n");
        } catch(Exception|AssertionError|LinkageError failure) {
            result.putString("stream","\nMOTIONFG_GPU_PROBE: FAIL: "+failure+"\n");
            finish(Activity.RESULT_CANCELED,result);return;
        }
        finish(Activity.RESULT_OK,result);
    }
    private static void require(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
    private static EngineGlesOutputCaptureAdapter.CapturedFrame read(EngineGlesOutputCaptureAdapter capture,
            int texture,long index,long timestamp) throws InterruptedException {
        require(capture.submitTexture(texture,W,H,index,timestamp),"Capture ring full");
        long start=System.nanoTime();
        while(System.nanoTime()-start<2_000_000_000L) {
            for(EngineGlesOutputCaptureAdapter.CapturedFrame frame:capture.pollCompleted()) {
                require(frame.frameIndex==index&&frame.sourceTimestampNs==timestamp&&frame.width==W&&frame.height==H
                        &&frame.format==EngineGlesOutputCaptureAdapter.PixelFormat.RGBA8&&frame.rowOriginBottomLeft,
                        "Capture metadata mismatch");
                return frame;
            }
            Thread.sleep(1);
        }
        throw new AssertionError("Capture fence timeout");
    }
    private static void pipeline(GlContext context) throws InterruptedException {
        // Use the previously verified nonlinear translated texture. Synthetic timestamps
        // exercise admission logic, not the physical timing or latency of the device.
        short[] a=new short[W*H*3],b=new short[a.length];
        for(int i=0;i<W*H;i++) {
            int v=(int)((i*73L+i*i*19L)%251);
            a[3*i]=(short)v;a[3*i+1]=(short)(250-v);a[3*i+2]=(short)v;
        }
        for(int i=0;i<W*H;i++)System.arraycopy(a,3*(i/W*W+Math.max(0,i%W-2)),b,3*i,3);
        int[] textures=new int[2];glGenTextures(2,textures,0);
        try {
            for(int texture:textures) {
                require(texture!=0,"Source texture allocation");
                glBindTexture(GL_TEXTURE_2D,texture);
                glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,W,H);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
            }
            GlContext.checkGlError(glGetError(),"probe source allocation");
            EngineGlesNativeUploadAdapter source=new EngineGlesNativeUploadAdapter(context,W,H);
            source.upload(textures[0],new EngineNativeSdrUploadPacket(W,H,4,0,1,a));
            source.upload(textures[1],new EngineNativeSdrUploadPacket(W,H,4,1,101,b));
            EngineNativeCapturePair pairs=new EngineNativeCapturePair();pairs.reset(4);
            EngineNativeCapturePair.Offer pair;
            try(EngineGlesOutputCaptureAdapter capture=new EngineGlesOutputCaptureAdapter(context,W,H,2,
                    EngineGlesOutputCaptureAdapter.PixelFormat.RGBA8)) {
                EngineGlesOutputCaptureAdapter.CapturedFrame ca=read(capture,textures[0],0,1);
                EngineNativeCapturePair.Frame fa=new EngineNativeCapturePair.Frame(4,ca.frameIndex,ca.sourceTimestampNs,W,H,ca.pixels);
                require(Arrays.equals(a,fa.pixels()),"First GPU input mismatch");
                require(pairs.accept(fa).status==EngineNativeCapturePair.Status.PRIMED,"Capture prime");
                EngineGlesOutputCaptureAdapter.CapturedFrame cb=read(capture,textures[1],1,101);
                EngineNativeCapturePair.Frame fb=new EngineNativeCapturePair.Frame(4,cb.frameIndex,cb.sourceTimestampNs,W,H,cb.pixels);
                require(Arrays.equals(b,fb.pixels()),"Second GPU input mismatch");
                pair=pairs.accept(fb);
            }
            EngineNativeCapturePlanner.Decision planned=EngineNativeCapturePlanner.choose(pair,4,3,4,
                    111,151,20,250,2,10,8,5,1.,new double[]{.1,.2,.3});
            require(planned.status==EngineNativeCapturePlanner.Status.READY&&planned.plan.multiplier==4,"MFG plan");
            EngineNativeFrameBatch.Request request=planned.request;
            EngineNativeFrameBatch.Solver solver=EngineNativeFrameBatch.openNative();
            require(solver!=null,"Native preview library missing");
            EngineNativeBatchMailbox mailbox=new EngineNativeBatchMailbox(solver,MOTION,SCENE);
            try {
                mailbox.advance(request.id);require(mailbox.submit(request,111),"Mailbox submit");
                AtomicReference<EngineNativeFrameBatch.Result> direct=new AtomicReference<>();
                AtomicReference<EngineNativeBatchMailbox.Run> state=new AtomicReference<>();
                Thread worker=new Thread(()->{
                    direct.set(EngineNativeFrameBatch.runSceneGuarded(request,solver,()->111,()->request.id,MOTION,SCENE));
                    state.set(mailbox.runNext(()->111));
                },"MotionFG-probe-worker");
                worker.setDaemon(true);worker.start();worker.join(5000);
                require(!worker.isAlive()&&state.get()==EngineNativeBatchMailbox.Run.COMPLETE
                        &&direct.get()!=null&&direct.get().status==EngineNativeFrameBatch.Status.COMPLETE,"JNI batch failed");
                try(EngineGlesPboUploadAdapter upload=new EngineGlesPboUploadAdapter(context,W,H,2)) {
                    for(int i=0;i<3;i++) {
                        EngineNativeBatchMailbox.Phase phase=mailbox.takeNext(121);
                        require(phase!=null,"Missing phase");
                        short[] expected=direct.get().frameIfCurrent(i,request.id,121);
                        require(expected!=null&&Arrays.equals(expected,mailbox.pixelsIfCurrent(phase,121)),"JNI phase mismatch");
                        EngineNativeSdrUploadPacket packet=mailbox.claimSdrUpload(phase,121);
                        require(packet!=null&&mailbox.claimSdrUpload(phase,121)==null,"Upload claim");
                        long start=System.nanoTime();
                        EngineGlesPboUploadAdapter.Lease lease;
                        while((lease=upload.submit(packet))==null) {
                            require(System.nanoTime()-start<2_000_000_000L,"Upload backpressure timeout");Thread.sleep(1);
                        }
                        // Compare against a separately constructed packet from the synchronous result.
                        EngineGlesPboRoundTrip.verify(upload,lease,new EngineNativeSdrUploadPacket(W,H,4,1,phase.target,expected));
                        upload.release(lease);
                    }
                    require(mailbox.takeNext(121)==null,"Unexpected phase");
                }
            } finally {mailbox.close();}
        } finally {
            if(!context.isContextLost()) {
                glBindTexture(GL_TEXTURE_2D,0);glDeleteTextures(2,textures,0);
                GlContext.checkGlError(glGetError(),"probe source cleanup");
            }
        }
    }
}
