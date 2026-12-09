package dev.lsiwo.motionfg;

import java.util.ArrayList;
import java.util.List;

/** Diagnostic acquisition from caller-owned genuine SDR textures. The caller
 * must establish color semantics and source provenance; RGBA8 alone is not
 * proof of either. One capture owner/context and immutable generation per
 * instance. No screen capture permission, live renderer or presentation hook. */
final class Mfg1RgbCaptureSource implements AutoCloseable {
    static final class Observation {
        final long generation,sequence,sourceNs;
        final int width,height;
        final EngineNeuralFgFrameReference.RgbTransfer transfer;
        private final Object session;
        private final short[] rgb;
        private Observation(Object session,long generation,EngineGlesOutputCaptureAdapter.CapturedFrame frame,short[] rgb){
            this.session=session;this.generation=generation;sequence=frame.frameIndex;
            sourceNs=frame.sourceTimestampNs;width=frame.width;height=frame.height;
            transfer=EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709;
            this.rgb=rgb;
        }
        // OpenGL bottom-left row origin is preserved throughout reconstruction.
        short[] copyRgb(){return rgb.clone();}
    }
    private final Object session=new Object();
    private final Thread owner=Thread.currentThread();
    private final long generation;
    private final int width,height;
    private final EngineGlesOutputCaptureAdapter capture;
    private long lastSequence=-1,lastTime=0;
    private boolean closed,failed;
    Mfg1RgbCaptureSource(GlContext context,long generation,int width,int height,
            EngineNeuralFgFrameReference.RgbTransfer transfer){
        if(context==null||context.mode!=GlContext.SDR||generation<0||width<=0||height<=0||
                (long)width*height>4096||transfer!=EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709)
            throw new IllegalArgumentException("Explicit bounded RGB SDR capture required");
        this.generation=generation;this.width=width;this.height=height;
        capture=new EngineGlesOutputCaptureAdapter(context,width,height,2,
                EngineGlesOutputCaptureAdapter.PixelFormat.RGBA8);
    }
    private void owner(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("Wrong capture thread");
    }
    private void open(){
        owner();
        if(closed||failed)throw new IllegalStateException("Capture source unavailable");
    }
    /** No waiting. Dropped submissions still advance attempted identity so a
     * later pair cannot silently bridge a missing frame. */
    boolean submit(int genuineTexture,long sequence,long sourceNs){
        open();
        if(genuineTexture<=0||sequence<0||sequence<=lastSequence||sourceNs<=lastTime)
            throw new IllegalArgumentException("Non-monotonic capture metadata");
        lastSequence=sequence;lastTime=sourceNs;
        try{return capture.submitTexture(genuineTexture,width,height,sequence,sourceNs);}
        catch(RuntimeException failure){failed=true;throw failure;}
    }
    List<Observation> poll(){
        open();
        try{
            List<Observation> out=new ArrayList<>(2);
            for(EngineGlesOutputCaptureAdapter.CapturedFrame frame:capture.pollCompleted()){
                if(frame.width!=width||frame.height!=height||frame.sourceTimestampNs<=0||
                        frame.frameIndex<0||frame.format!=EngineGlesOutputCaptureAdapter.PixelFormat.RGBA8||
                        !frame.rowOriginBottomLeft||frame.pixels==null||frame.pixels.length!=width*height*4)
                    throw new IllegalStateException("Invalid capture completion");
                short[] rgb=new short[width*height*3];
                boolean opaque=true;
                for(int i=0;i<width*height;i++){
                    if((frame.pixels[4*i+3]&255)!=255){opaque=false;break;}
                    for(int c=0;c<3;c++)rgb[3*i+c]=(short)(frame.pixels[4*i+c]&255);
                }
                // Do not reinterpret premultiplied or transparent samples.
                if(opaque)out.add(new Observation(session,generation,frame,rgb));
            }
            return out;
        }catch(RuntimeException failure){failed=true;throw failure;}
    }
    /** Exact consecutive captures only. No cross-context/session pairing,
     * resampling, color conversion, or assumption of real-time capability. */
    static Mfg1FrameMailbox.Job job(Observation older,Observation newer,long target,long deadline,
            long maxAge,long pre,long infer,long post,long reserve,boolean reset){
        if(older==null||newer==null||older.session!=newer.session||older.generation!=newer.generation||
                older.sequence==Long.MAX_VALUE||newer.sequence!=older.sequence+1||
                older.width!=newer.width||older.height!=newer.height||newer.sourceNs<=older.sourceNs)
            throw new IllegalArgumentException("Nonconsecutive or mismatched capture pair");
        return new Mfg1FrameMailbox.Job(newer.generation,newer.sequence,older.rgb,newer.rgb,
                newer.width,newer.height,newer.transfer,older.sourceNs,newer.sourceNs,target,deadline,
                maxAge,pre,infer,post,reserve,reset);
    }
    @Override public void close(){
        owner();
        if(closed)return;
        capture.close();closed=true;
    }
}
