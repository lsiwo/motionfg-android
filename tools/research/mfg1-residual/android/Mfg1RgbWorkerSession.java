package dev.lsiwo.motionfg;

import java.util.function.LongSupplier;

/** Offscreen research session linking captured SDR pairs, the bounded mailbox
 * and a dedicated recoverable Android GLES owner. No renderer or permission
 * hook. All timestamps must use the caller's single monotonic clock domain.
 * No executor backlog: a single wake bit and the mailbox's latest ticket. */
final class Mfg1RgbWorkerSession implements AutoCloseable {
    private final Object wake=new Object();
    private final Mfg1FrameMailbox mailbox;
    private final LongSupplier clock;
    private final Thread worker;
    private final int maxContexts;
    private final long timeoutNs,recoveryDelayNs;
    // Accessed only from worker thread, never the capture/presentation owner.
    private Mfg1GlesBatchBridge bridge;
    private boolean signalled,stopping,terminated;
    private Throwable terminalFailure;
    private Mfg1FrameMailbox.Run lastRun=Mfg1FrameMailbox.Run.IDLE;

    Mfg1RgbWorkerSession(EngineModelCatalog.Approval approval,LongSupplier clock,
            long timeoutNs,int maxContexts,long recoveryDelayNs){
        if(clock==null||timeoutNs<1||timeoutNs>2_000_000_000L||
                maxContexts<1||maxContexts>8||recoveryDelayNs<0||recoveryDelayNs>2_000_000_000L)
            throw new IllegalArgumentException("Invalid MFG1 session configuration");
        this.clock=clock;this.timeoutNs=timeoutNs;
        this.maxContexts=maxContexts;this.recoveryDelayNs=recoveryDelayNs;
        mailbox=new Mfg1FrameMailbox(approval,(m,x,p,current)->{
            if(bridge==null)throw new IllegalStateException("GPU worker unavailable");
            return bridge.predict(m,x,p,current);
        });
        worker=new Thread(this::loop,"MotionFG-MFG1-research");
        worker.start();
    }
    /** Capture owner explicitly invalidates previous results on identity changes,
     * including dropped captures. No GL calls or worker waits here. */
    void advance(long generation,long sequence){
        synchronized(wake){
            if(stopping)throw new IllegalStateException("MFG1 session closed");
            mailbox.advance(generation,sequence);
        }
    }
    EngineInferenceGate.Reason submit(Mfg1RgbCaptureSource.Observation older,
            Mfg1RgbCaptureSource.Observation newer,long target,long deadline,long maxAge,
            long pre,long infer,long post,long reserve,boolean reset){
        Mfg1FrameMailbox.Job job=Mfg1RgbCaptureSource.job(older,newer,target,deadline,
                maxAge,pre,infer,post,reserve,reset);
        long now=clock.getAsLong();
        synchronized(wake){
            if(stopping)return EngineInferenceGate.Reason.UNAVAILABLE;
            EngineInferenceGate.Reason reason=mailbox.submit(job,now);
            if(reason==EngineInferenceGate.Reason.READY){
                signalled=true;wake.notifyAll();
            }
            return reason;
        }
    }
    Mfg1FrameMailbox.Frame take(){
        long now=clock.getAsLong();
        synchronized(wake){return stopping?null:mailbox.take(now);}
    }
    /** Caller must serialize actual use against identity changes. The copy
     * cannot be revoked after return; never treat it as a presentation permit. */
    short[] rgbIfCurrent(Mfg1FrameMailbox.Frame frame){
        long now=clock.getAsLong();
        synchronized(wake){return stopping?null:mailbox.rgbIfCurrent(frame,now);}
    }
    Mfg1FrameMailbox.Run lastRun(){synchronized(wake){return lastRun;}}
    boolean terminated(){synchronized(wake){return terminated;}}
    Throwable terminalFailure(){synchronized(wake){return terminalFailure;}}
    private void loop(){
        Throwable failure=null;
        try(Mfg1AndroidGlesOwner gpu=new Mfg1AndroidGlesOwner(4096,timeoutNs,maxContexts,recoveryDelayNs)){
            bridge=new Mfg1GlesBatchBridge(gpu,4096);
            for(;;){
                synchronized(wake){
                    while(!signalled&&!stopping)wake.wait();
                    if(stopping)break;
                    signalled=false;
                }
                // Never hold the session lock during preparation, inference or EGL.
                Mfg1FrameMailbox.Run result=mailbox.runNext(clock);
                synchronized(wake){lastRun=result;}
                if(gpu.unavailable())throw new IllegalStateException("GPU owner disabled");
            }
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();failure=interrupted;
        }catch(RuntimeException|Error error){
            failure=error;
        }finally{
            bridge=null;
            synchronized(wake){
                stopping=true;signalled=false;mailbox.close();
                terminalFailure=failure;terminated=true;wake.notifyAll();
            }
        }
    }
    /** Nonblocking cancellation. EGL cleanup is confined to the GPU worker.
     * A caller may poll terminated() off the render path; no forced thread kill. */
    @Override public void close(){
        synchronized(wake){
            if(stopping)return;
            stopping=true;signalled=false;mailbox.close();wake.notifyAll();
        }
    }
}
