package dev.lsiwo.motionfg;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import static android.opengl.GLES30.*;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Explicit device-only diagnostic. No production capture, window, overlay or swap. */
public final class EngineGpuProbeInstrumentation extends Instrumentation {
    private static final int W=16,H=12;
    private static final String SEQUENCE="MOTIONFG_GPU_SEQUENCE: captures=7 batches=3 phases=9 duplicates=1 gaps=1 resets=1";
    private static final EngineRgbReconstructionReference.Transfer SDR=EngineRgbReconstructionReference.Transfer.SRGB_REC709;
    private static final EngineNativeMotionConfidence.Limits MOTION=new EngineNativeMotionConfidence.Limits(.000001,1.,.000001);
    private static final EngineNativeSceneGuard.Limits SCENE=new EngineNativeSceneGuard.Limits(.5,.9,.9,.5,.9);

    private boolean costOnly,fullGpu,nativeQuality,preparedSequence,preparedGpu,arrayControl,learnedGpu,mfg1Gpu,srGpu;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        costOnly=arguments!=null&&"true".equals(arguments.getString("nativeCost"));
        fullGpu=arguments!=null&&"true".equals(arguments.getString("fullGpu"));
        nativeQuality=arguments!=null&&"true".equals(arguments.getString("nativeQuality"));
        preparedSequence=arguments!=null&&"true".equals(arguments.getString("preparedSequence"));
        preparedGpu=arguments!=null&&"true".equals(arguments.getString("preparedGpu"));
        arrayControl=arguments!=null&&"true".equals(arguments.getString("arrayControl"));
        learnedGpu=arguments!=null&&"true".equals(arguments.getString("learnedGpu"));
        mfg1Gpu=arguments!=null&&"true".equals(arguments.getString("mfg1Gpu"));
        srGpu=arguments!=null&&"true".equals(arguments.getString("srGpu"));start();
    }
    // Raw am instrument -r status output is separate from final report rows.
    // Diagnostic-only checkpoints, never used as evidence of test success.
    private void gpuProgress(String stage) {
        Bundle checkpoint=new Bundle();
        checkpoint.putString("motionfg_gpu_stage",stage);
        sendStatus(2,checkpoint);
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        if(srGpu) {
            try {
                require(!preparedGpu&&!preparedSequence&&!fullGpu&&!costOnly&&!arrayControl
                        &&!learnedGpu&&!mfg1Gpu&&!nativeQuality,"Choose one diagnostic mode");
                require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),"Wrong target");
                String report=EngineSpatialSrProductionGpuProbe.run(getTargetContext().getAssets());
                result.putString("stream","\n"+report
                        +"\nMOTIONFG_SR_PRODUCTION_GPU: PASS (offscreen production spatial and temporal shader execution; adjacent-pair, invalid-history and scene-cut fixtures)\n");
                finish(Activity.RESULT_OK,result);
            } catch(Exception|AssertionError|LinkageError failure) {
                result.putString("stream","\nMOTIONFG_SR_PRODUCTION_GPU: FAIL: "+failure+"\n");
                finish(Activity.RESULT_CANCELED,result);
            }
            return;
        }
        if(mfg1Gpu) {
            try {
                require(!preparedGpu&&!preparedSequence&&!fullGpu&&!costOnly&&!arrayControl&&!learnedGpu&&!nativeQuality&&!srGpu,
                        "Choose one diagnostic mode");
                require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),"Wrong target");
                String report=Mfg1AndroidGlesProbe.run();
                result.putString("stream","\n"+report);
                finish(Activity.RESULT_OK,result);
            } catch(Exception|AssertionError|LinkageError failure) {
                result.putString("stream","\nMOTIONFG_MFG1_ANDROID: FAIL: "+failure+"\n");
                finish(Activity.RESULT_CANCELED,result);
            }
            return;
        }
        if(learnedGpu) {
            try {
                require(!preparedGpu&&!preparedSequence&&!fullGpu&&!costOnly&&!arrayControl&&!srGpu,
                        "Choose one diagnostic mode");
                require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),"Wrong target");
                String report=EngineFullGpuProbe.runLearned(getTargetContext().getAssets(),
                        getContext().getAssets(),this::gpuProgress);
                result.putString("stream","\n"+report);
                finish(Activity.RESULT_OK,result);
            } catch(Exception|AssertionError|LinkageError failure) {
                result.putString("stream","\nMOTIONFG_LEARNED_GPU: FAIL: "+failure+"\n");
                finish(Activity.RESULT_CANCELED,result);
            }
            return;
        }
        if(arrayControl) {
            try(GlContext context=new GlContext(GlContext.SDR,false)) {
                require(!preparedGpu&&!preparedSequence&&!fullGpu&&!costOnly&&!srGpu,"Choose one diagnostic mode");
                require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),"Wrong target");
                EngineGlesPboRoundTrip.runArrayControl(context);
                result.putString("stream","\nMOTIONFG_ARRAY_CONTROL: PASS\n");
            } catch(Exception|AssertionError|LinkageError failure) {
                result.putString("stream","\nMOTIONFG_ARRAY_CONTROL: FAIL: "+failure+"\n");
                finish(Activity.RESULT_CANCELED,result);return;
            }
            finish(Activity.RESULT_OK,result);return;
        }
        if(preparedGpu) {
            try {
                require(!preparedSequence&&!fullGpu&&!costOnly,"Choose one diagnostic mode");
                require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),"Wrong target");
                String report=EnginePreparedGpuProbe.run(getTargetContext().getAssets(),nativeQuality,this::gpuProgress);
                result.putString("stream","\n"+report);
                finish(Activity.RESULT_OK,result);
            } catch(Exception|AssertionError|LinkageError failure) {
                result.putString("stream","\nMOTIONFG_PREPARED_GPU: FAIL: "+failure+"\n");
                finish(Activity.RESULT_CANCELED,result);
            }
            return;
        }
        if(preparedSequence&&(fullGpu||costOnly||srGpu)) {
            result.putString("stream","\nMOTIONFG_GPU_PROBE: FAIL: choose one diagnostic mode\n");
            finish(Activity.RESULT_CANCELED,result);return;
        }
        if(fullGpu) {
            try {
                require(!costOnly&&!srGpu,"Choose one diagnostic mode");
                require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),"Wrong target");
                String report=EngineFullGpuProbe.run(getTargetContext().getAssets(),nativeQuality,this::gpuProgress);
                result.putString("stream","\n"+report);
                finish(report.contains("groups=3 verified_outputs=3 scope=offscreen-only")?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
            } catch(Exception|AssertionError|LinkageError failure) {
                result.putString("stream","\nMOTIONFG_FULL_GPU: FAIL: "+failure+"\n");
                finish(Activity.RESULT_CANCELED,result);
            }
            return;
        }
        if(costOnly) {
            try {
                require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),"Wrong target");
                result.putString("stream","\n"+EngineNativeCostProbe.run("android")+"MOTIONFG_NATIVE_COST: PASS (offscreen CPU reference only)\n");
            } catch(Exception|AssertionError|LinkageError failure) {
                result.putString("stream","\nMOTIONFG_NATIVE_COST: FAIL: "+failure+"\n");
                finish(Activity.RESULT_CANCELED,result);return;
            }
            finish(Activity.RESULT_OK,result);return;
        }
        long start=System.nanoTime();
        try(GlContext context=new GlContext(GlContext.SDR,false)) {
            require("dev.lsiwo.motionfg.gpuprobe".equals(getTargetContext().getPackageName()),
                    "GPU probe must not target the stable application");
            String renderer=glGetString(GL_RENDERER);
            require(renderer!=null&&!renderer.isEmpty(),"Missing GL renderer");
            EngineGlesPboRoundTrip.run(context);
            String timing=pipeline(context,preparedSequence);
            result.putString("sequence_timing",timing);
            result.putString("renderer",renderer);
            result.putLong("diagnostic_elapsed_ns",System.nanoTime()-start);
            result.putString("stream","\n"+SEQUENCE+"\nMOTIONFG_GPU_TRANSPORT: PBO_TEXTURE_2D\n"+timing+"\nMOTIONFG_GPU_PROBE: PASS (offscreen sequence, nine native SDR phases)\n");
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
    private static String pipeline(GlContext context,boolean comparePrepared) throws Exception {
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
            // Same GPU allocations and one worker across all cases. Synthetic source
            // timestamps exercise logic; monotonic durations are separate diagnostics.
            EngineNativeCapturePair pairs=new EngineNativeCapturePair();pairs.reset(4);
            EngineNativeFrameBatch.Solver nativeSolver=EngineNativeFrameBatch.openNative();
            require(nativeSolver!=null,"Native preview library missing");
            AtomicInteger calls=new AtomicInteger();
            EngineNativeFrameBatch.Solver counted=(x,y,w,h,maximum)->{
                calls.incrementAndGet();return nativeSolver.estimate(x,y,w,h,maximum);
            };
            EngineNativeBatchMailbox mailbox=new EngineNativeBatchMailbox(counted,MOTION,SCENE);
            ExecutorService worker=Executors.newSingleThreadExecutor(task->{
                Thread t=new Thread(task,"MotionFG-probe-worker");t.setDaemon(true);return t;
            });
            long[] generations={4,4,4,4,4,5,5};
            long[] indices={0,1,2,4,5,0,1};
            int[] sources={0,1,1,0,1,0,1};
            long[] captureNs=new long[7],batchNs=new long[3],uploadNs=new long[9];
            int batches=0,phases=0,duplicates=0,gaps=0,resets=0,preparedPhases=0;
            AtomicInteger preparedCalls=new AtomicInteger();
            EngineNativeBatchMailbox.Phase last=null;
            try(EngineGlesOutputCaptureAdapter capture=new EngineGlesOutputCaptureAdapter(context,W,H,2,
                    EngineGlesOutputCaptureAdapter.PixelFormat.RGBA8);
                    EngineGlesPboUploadAdapter upload=new EngineGlesPboUploadAdapter(context,W,H,2)) {
                for(int i=0;i<indices.length;i++) {
                    long generation=generations[i],index=indices[i],timestamp=1+100L*i,now=timestamp+10;
                    if(i>0&&generation!=generations[i-1]) {pairs.reset(generation);resets++;}
                    long began=System.nanoTime();
                    EngineGlesOutputCaptureAdapter.CapturedFrame c=read(capture,textures[sources[i]],index,timestamp);
                    EngineNativeCapturePair.Frame frame=new EngineNativeCapturePair.Frame(generation,index,timestamp,W,H,c.pixels);
                    require(Arrays.equals(sources[i]==0?a:b,frame.pixels()),"GPU source mismatch "+i);
                    captureNs[i]=System.nanoTime()-began;
                    EngineNativeCapturePair.Offer pair=pairs.accept(frame);
                    EngineNativeFrameBatch.Identity identity=new EngineNativeFrameBatch.Identity(generation,index);
                    mailbox.advance(identity);
                    require(last==null||mailbox.pixelsIfCurrent(last,now)==null,"Stale phase survived advance");
                    require(mailbox.takeNext(now)==null,"Prior batch survived advance");
                    if(i==0||i==5||i==3) {
                        EngineNativeCapturePair.Status expected=i==3?EngineNativeCapturePair.Status.GAP:
                                EngineNativeCapturePair.Status.PRIMED;
                        require(pair.status==expected,"Pair discontinuity "+i);
                        if(i==3)gaps++;
                        require(mailbox.runNext(()->now)==EngineNativeBatchMailbox.Run.IDLE,"Unexpected pending work");
                        continue;
                    }
                    EngineNativeCapturePlanner.Decision planned=EngineNativeCapturePlanner.choose(pair,4,3,4,
                            now,timestamp+50,20,250,2,10,8,5,1.,new double[]{.1,.2,.3});
                    require(planned.status==EngineNativeCapturePlanner.Status.READY&&planned.plan.multiplier==4,"MFG plan "+i);
                    EngineNativeFrameBatch.Request request=planned.request;
                    EnginePreparedSceneBatch.Result candidate=comparePrepared?worker.submit(()->EnginePreparedSceneBatch.run(
                            pair.older.pixels(),pair.newer.pixels(),W,H,SDR,planned.plan,request.id,(x,y,w,h,maximum)->{
                                preparedCalls.incrementAndGet();return nativeSolver.estimate(x,y,w,h,maximum);
                            },()->now,()->identity,MOTION,SCENE)).get(5,TimeUnit.SECONDS):null;
                    int priorCalls=calls.get();
                    require(mailbox.submit(request,now),"Mailbox submit "+i);
                    began=System.nanoTime();
                    EngineNativeBatchMailbox.Run state=worker.submit(()->mailbox.runNext(()->now)).get(5,TimeUnit.SECONDS);
                    long elapsed=System.nanoTime()-began;
                    if(i==2) {
                        require(state==EngineNativeBatchMailbox.Run.REAL_ONLY&&calls.get()==priorCalls,
                                "Duplicate must bypass native solver");
                        require(mailbox.takeNext(now)==null,"Duplicate generated a phase");
                        require(candidate==null||candidate.status==EnginePreparedSceneBatch.Status.REAL_ONLY,"Prepared duplicate");
                        duplicates++;continue;
                    }
                    require(state==EngineNativeBatchMailbox.Run.COMPLETE&&calls.get()==priorCalls+1,"JNI batch "+i);
                    batchNs[batches++]=elapsed;
                    EngineNativeFrameBatch.Result direct=worker.submit(()->EngineNativeFrameBatch.runSceneGuarded(
                            request,nativeSolver,()->now,()->request.id,MOTION,SCENE)).get(5,TimeUnit.SECONDS);
                    require(direct.status==EngineNativeFrameBatch.Status.COMPLETE,"Reference batch "+i);
                    require(candidate==null||candidate.status==EnginePreparedSceneBatch.Status.COMPLETE,"Prepared scene batch");
                    for(int phaseIndex=0;phaseIndex<3;phaseIndex++) {
                        long logicalNow=now+10;
                        EngineNativeBatchMailbox.Phase phase=mailbox.takeNext(logicalNow);
                        require(phase!=null,"Missing phase "+phaseIndex);
                        short[] expected=direct.frameIfCurrent(phaseIndex,request.id,logicalNow);
                        require(expected!=null&&Arrays.equals(expected,mailbox.pixelsIfCurrent(phase,logicalNow)),"JNI phase mismatch");
                        EngineNativeSdrUploadPacket packet=mailbox.claimSdrUpload(phase,logicalNow);
                        require(packet!=null&&mailbox.claimSdrUpload(phase,logicalNow)==null,"Upload claim");
                        if(candidate!=null) {
                            short[] prepared=candidate.frameIfCurrent(phaseIndex,identity,logicalNow);
                            require(Arrays.equals(expected,prepared),"Prepared phase mismatch");
                            packet=new EngineNativeSdrUploadPacket(W,H,generation,index,phase.target,prepared);
                            preparedPhases++;
                        }
                        began=System.nanoTime();
                        EngineGlesPboUploadAdapter.Lease lease;
                        while((lease=upload.submit(packet))==null) {
                            require(System.nanoTime()-began<2_000_000_000L,"Upload backpressure timeout");Thread.sleep(1);
                        }
                        EngineGlesPboRoundTrip.verify(upload,lease,new EngineNativeSdrUploadPacket(W,H,generation,index,phase.target,expected));
                        upload.release(lease);
                        uploadNs[phases++]=System.nanoTime()-began;
                        last=phase;
                    }
                    require(mailbox.takeNext(now+10)==null,"Unexpected phase");
                }
            } finally {mailbox.close();worker.shutdownNow();}
            require(batches==3&&phases==9&&duplicates==1&&gaps==1&&resets==1&&calls.get()==3,"Incomplete sequence");
            if(comparePrepared)require(preparedPhases==9&&preparedCalls.get()==3,"Incomplete prepared GPU sequence");
            return (comparePrepared?"MOTIONFG_PREPARED_COMPARE: phases=9 solves=3 scope=offscreen-only\n":"")
                    +"MOTIONFG_GPU_TIMING_NS: capture="+Arrays.toString(captureNs)
                    +" batch="+Arrays.toString(batchNs)+" upload_readback="+Arrays.toString(uploadNs);
        } finally {
            if(!context.isContextLost()) {
                glBindTexture(GL_TEXTURE_2D,0);glDeleteTextures(2,textures,0);
                GlContext.checkGlError(glGetError(),"probe source cleanup");
            }
        }
    }
}
