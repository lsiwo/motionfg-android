package dev.lsiwo.motionfg;

/** Offscreen result handoff only. The caller owns an isolated RGBA8 texture,
 * its GL context and serialized consumption. Never pass a source texture or
 * a texture in use by presentation. Direct upload may synchronize the driver.
 * The research worker preserves GL bottom-left row order; the native upload
 * packet expects top-left RGB and flips it once. Convert explicitly here.
 * No generated result is ever admitted as a genuine capture observation. */
final class Mfg1RgbOutputUpload {
    private final Thread owner=Thread.currentThread();
    private final GlContext context;
    private final EngineGlesNativeUploadAdapter upload;
    private final int width,height;
    private Mfg1RgbWorkerSession session;
    private Mfg1FrameMailbox.Frame frame;
    private int texture;
    private boolean failed;

    Mfg1RgbOutputUpload(GlContext context,int width,int height){
        if(context==null||context.mode!=GlContext.SDR||width<=0||height<=0||(long)width*height>4096)
            throw new IllegalArgumentException("Invalid MFG1 output geometry");
        GlContext.ensureCurrent(context,"MFG1 output initialization");
        this.context=context;this.width=width;this.height=height;
        upload=new EngineGlesNativeUploadAdapter(context,width,height);
    }
    private void checkOwner(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("Wrong MFG1 output thread");
    }
    void invalidate(){
        checkOwner();session=null;frame=null;texture=0;
    }
    /** Returns true only for a currently valid uploaded result. On false or
     * exception the target must not be presented as a generated frame. */
    boolean upload(int target,Mfg1RgbWorkerSession source,Mfg1FrameMailbox.Frame result){
        checkOwner();invalidate();
        if(failed)throw new IllegalStateException("MFG1 output disabled");
        if(target<=0||source==null||result==null||result.width!=width||result.height!=height||
                result.transfer!=EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709)
            throw new IllegalArgumentException("Invalid MFG1 SDR output");
        GlContext.ensureCurrent(context,"MFG1 output upload");
        short[] bottomLeft=source.rgbIfCurrent(result);
        if(bottomLeft==null)return false;
        if(bottomLeft.length!=width*height*3)throw new IllegalStateException("Invalid MFG1 RGB length");
        short[] topLeft=new short[bottomLeft.length];
        int stride=3*width;
        for(int y=0;y<height;y++)
            System.arraycopy(bottomLeft,y*stride,topLeft,(height-1-y)*stride,stride);
        EngineNativeSdrUploadPacket packet=new EngineNativeSdrUploadPacket(width,height,
                result.generation,result.sequence,result.target,topLeft);
        // Recheck after CPU conversion, before the GL write.
        if(source.rgbIfCurrent(result)==null)return false;
        try{
            upload.upload(target,packet);
        }catch(RuntimeException|Error failure){
            failed=true;throw failure;
        }
        // GL upload alone is not proof of freshness or display completion.
        if(source.rgbIfCurrent(result)==null)return false;
        session=source;frame=result;texture=target;
        return true;
    }
    /** Revalidate at point of use; the caller must serialize the eventual draw
     * with generation changes and own texture lifetime. Zero means fallback. */
    int textureIfCurrent(Mfg1RgbWorkerSession source,Mfg1FrameMailbox.Frame result){
        checkOwner();
        if(failed||texture==0||session!=source||frame!=result)return 0;
        GlContext.ensureCurrent(context,"MFG1 output consumption");
        if(session.rgbIfCurrent(frame)==null){invalidate();return 0;}
        return texture;
    }
}
