package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Explicit device-side offscreen fixture, not a JUnit mock.
 * Invoke on a dedicated fresh SDR GlContext; no live renderer use or swap. */
final class EngineGlesPboRoundTrip {
    private EngineGlesPboRoundTrip() {}
    static void run(GlContext context) throws InterruptedException {
        GlContext.ensureCurrent(context,"PBO round trip");
        short[] rgb={255,128,9,10,11,12,1,2,3,4,5,6};
        short[] other={1,2,3,4,5,6,255,128,9,10,11,12};
        EngineNativeSdrUploadPacket a=new EngineNativeSdrUploadPacket(2,2,1,0,1,rgb);
        EngineNativeSdrUploadPacket b=new EngineNativeSdrUploadPacket(2,2,1,0,2,other);
        try(EngineGlesPboUploadAdapter upload=new EngineGlesPboUploadAdapter(context,2,2,2)) {
            EngineGlesPboUploadAdapter.Lease l=upload.submit(a),r=upload.submit(b);
            if(l==null||r==null||l.layer==r.layer||upload.submit(a)!=null)
                throw new AssertionError("Ring capacity");
            verify(upload,l,a);verify(upload,r,b);
            upload.release(l);upload.release(r);
            if(upload.textureIfReady(l)!=0||upload.textureIfReady(r)!=0)throw new AssertionError("Retired lease");
            long start=System.nanoTime();
            EngineGlesPboUploadAdapter.Lease fresh;
            while((fresh=upload.submit(a))==null) {
                if(System.nanoTime()-start>2_000_000_000L)throw new AssertionError("Retirement timeout");
                Thread.sleep(1);
            }
            if(upload.textureIfReady(l)!=0)throw new AssertionError("Old lease revived");
            verify(upload,fresh,a);upload.release(fresh);
        }
    }
    static void verify(EngineGlesPboUploadAdapter upload,EngineGlesPboUploadAdapter.Lease lease,
            EngineNativeSdrUploadPacket expected) throws InterruptedException {
        long start=System.nanoTime();int texture;
        while((texture=upload.textureIfReady(lease))==0) {
            if(System.nanoTime()-start>2_000_000_000L)throw new AssertionError("Upload timeout");
            Thread.sleep(1);
        }
        int[] fbo=new int[1];glGenFramebuffers(1,fbo,0);
        try {
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
            glFramebufferTextureLayer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,texture,0,lease.layer);
            if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                throw new AssertionError("Incomplete layer framebuffer");
            glReadBuffer(GL_COLOR_ATTACHMENT0);glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            glPixelStorei(GL_PACK_ALIGNMENT,1);glPixelStorei(GL_PACK_ROW_LENGTH,0);
            glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);
            int size=expected.width*expected.height*4;
            ByteBuffer actual=ByteBuffer.allocateDirect(size),want=ByteBuffer.allocateDirect(size);
            glReadPixels(0,0,expected.width,expected.height,GL_RGBA,GL_UNSIGNED_BYTE,actual);
            GlContext.checkGlError(glGetError(),"PBO layer readback");
            expected.copyInto(want);actual.position(0);
            byte[] x=new byte[size],y=new byte[size];actual.get(x);want.get(y);
            if(!Arrays.equals(x,y))throw new AssertionError("PBO RGBA byte mismatch");
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER,0);glDeleteFramebuffers(1,fbo,0);
        }
    }
}
