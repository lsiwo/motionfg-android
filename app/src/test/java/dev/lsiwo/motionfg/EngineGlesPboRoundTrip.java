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
        direct2DControls(context,a,b);
        try(EngineGlesPboUploadAdapter upload=new EngineGlesPboUploadAdapter(context,2,2,2)) {
            EngineGlesPboUploadAdapter.Lease l=upload.submit(a),r=upload.submit(b);
            if(l==null||r==null||l.layer==r.layer||upload.submit(a)!=null)
                throw new AssertionError("Ring capacity");
            int first=verify(upload,l,a),second=verify(upload,r,b);
            if(first==second)throw new AssertionError("Retained PBO textures alias");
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
    static int verify(EngineGlesPboUploadAdapter upload,EngineGlesPboUploadAdapter.Lease lease,
            EngineNativeSdrUploadPacket expected) throws InterruptedException {
        long start=System.nanoTime();int texture;
        while((texture=upload.textureIfReady(lease))==0) {
            if(System.nanoTime()-start>2_000_000_000L)throw new AssertionError("Upload timeout");
            Thread.sleep(1);
        }
        byte[] actual=readTexture(texture,-1,expected.width,expected.height);
        byte[] want=packetBytes(expected);
        if(!Arrays.equals(actual,want)) {
            String staged;
            try {staged=mismatch(upload.inspectReadyBuffer(lease),want);}
            catch(RuntimeException failure) {staged="inspection failed: "+failure;}
            throw new AssertionError("PBO RGBA byte mismatch slot="+lease.layer+
                    " texture="+mismatch(actual,want)+" unpack_buffer="+staged);
        }
        return texture;
    }

    /** Validate both independent 2D texture outputs after both writes. */
    private static void direct2DControls(GlContext context,EngineNativeSdrUploadPacket a,
            EngineNativeSdrUploadPacket b) {
        int[] names=new int[2];glGenTextures(2,names,0);
        try {
            if(names[0]==0||names[1]==0||names[0]==names[1])
                throw new AssertionError("Direct 2D slot allocation");
            EngineNativeSdrUploadPacket[] packets={a,b};
            EngineGlesNativeUploadAdapter upload=new EngineGlesNativeUploadAdapter(context,a.width,a.height);
            for(int i=0;i<names.length;i++) {
                glBindTexture(GL_TEXTURE_2D,names[i]);
                glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,a.width,a.height);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
                GlContext.checkGlError(glGetError(),"direct 2D slot allocation");
                upload.upload(names[i],packets[i]);
            }
            for(int i=0;i<names.length;i++)
                requireBytes("Direct 2D slot="+i,readTexture(names[i],-1,a.width,a.height),packetBytes(packets[i]));
        } finally {
            if(!context.isContextLost()) {
                glBindTexture(GL_TEXTURE_2D,0);glDeleteTextures(2,names,0);
                GlContext.checkGlError(glGetError(),"direct 2D slot cleanup");
            }
        }
    }

    /** Independent optional diagnostic; the new 2D transport does not depend on arrays.
     * Keep the original strict failure rather than label the old path repaired. */
    static void runArrayControl(GlContext context) {
        short[] rgb={255,128,9,10,11,12,1,2,3,4,5,6};
        short[] other={1,2,3,4,5,6,255,128,9,10,11,12};
        directControls(context,new EngineNativeSdrUploadPacket(2,2,1,0,1,rgb),
                new EngineNativeSdrUploadPacket(2,2,1,0,2,other));
    }

    /** Test controls in a dedicated fresh context, never a fallback or a pass waiver.
     * Direct 2D then direct array upload isolate the array readback path. */
    private static void directControls(GlContext context,EngineNativeSdrUploadPacket a,
            EngineNativeSdrUploadPacket b) {
        int[] names=new int[2];glGenTextures(2,names,0);
        try {
            glBindTexture(GL_TEXTURE_2D,names[0]);
            glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,a.width,a.height);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
            GlContext.checkGlError(glGetError(),"direct 2D control allocation");
            new EngineGlesNativeUploadAdapter(context,a.width,a.height).upload(names[0],a);
            requireBytes("Direct 2D RGBA",readTexture(names[0],-1,a.width,a.height),packetBytes(a));
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
            glBindTexture(GL_TEXTURE_2D_ARRAY,names[1]);
            glTexStorage3D(GL_TEXTURE_2D_ARRAY,1,GL_RGBA8,a.width,a.height,2);
            glTexParameteri(GL_TEXTURE_2D_ARRAY,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D_ARRAY,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
            glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            glPixelStorei(GL_UNPACK_ROW_LENGTH,0);glPixelStorei(GL_UNPACK_SKIP_ROWS,0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS,0);glPixelStorei(GL_UNPACK_IMAGE_HEIGHT,0);
            glPixelStorei(GL_UNPACK_SKIP_IMAGES,0);
            EngineNativeSdrUploadPacket[] packets={a,b};
            ByteBuffer staging=ByteBuffer.allocateDirect(a.width*a.height*4);
            for(int layer=0;layer<packets.length;layer++) {
                packets[layer].copyInto(staging);
                glTexSubImage3D(GL_TEXTURE_2D_ARRAY,0,0,0,layer,a.width,a.height,1,GL_RGBA,GL_UNSIGNED_BYTE,staging);
                GlContext.checkGlError(glGetError(),"direct array control upload");
            }
            for(int layer=0;layer<packets.length;layer++)
                requireBytes("Direct array RGBA layer="+layer,readTexture(names[1],layer,a.width,a.height),packetBytes(packets[layer]));
        } finally {
            if(!context.isContextLost()) {
                glBindTexture(GL_TEXTURE_2D,0);glBindTexture(GL_TEXTURE_2D_ARRAY,0);
                glPixelStorei(GL_UNPACK_ALIGNMENT,4);
                glDeleteTextures(2,names,0);
                GlContext.checkGlError(glGetError(),"direct controls cleanup");
            }
        }
    }
    private static byte[] packetBytes(EngineNativeSdrUploadPacket packet) {
        byte[] bytes=new byte[packet.width*packet.height*4];
        ByteBuffer buffer=ByteBuffer.allocateDirect(bytes.length);
        packet.copyInto(buffer);buffer.get(bytes);return bytes;
    }
    private static String mismatch(byte[] actual,byte[] expected) {
        if(actual.length!=expected.length)return "length="+actual.length+" expected="+expected.length;
        int count=0,first=-1;
        for(int i=0;i<actual.length;i++)if(actual[i]!=expected[i]) {if(first<0)first=i;count++;}
        return first<0?"exact":"different="+count+" first="+first+" actual="+(actual[first]&255)+" expected="+(expected[first]&255);
    }
    private static void requireBytes(String label,byte[] actual,byte[] expected) {
        if(!Arrays.equals(actual,expected))throw new AssertionError(label+" mismatch "+mismatch(actual,expected));
    }
    private static byte[] readTexture(int texture,int layer,int width,int height) {
        int[] fbo=new int[1];glGenFramebuffers(1,fbo,0);
        try {
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
            if(layer<0)glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,texture,0);
            else glFramebufferTextureLayer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,texture,0,layer);
            if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                throw new AssertionError("Incomplete layer framebuffer");
            glReadBuffer(GL_COLOR_ATTACHMENT0);glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            glPixelStorei(GL_PACK_ALIGNMENT,1);glPixelStorei(GL_PACK_ROW_LENGTH,0);
            glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);
            int size=width*height*4;
            ByteBuffer actual=ByteBuffer.allocateDirect(size);
            glReadPixels(0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,actual);
            GlContext.checkGlError(glGetError(),"diagnostic texture readback");
            actual.position(0);byte[] bytes=new byte[size];actual.get(bytes);return bytes;
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER,0);glDeleteFramebuffers(1,fbo,0);
        }
    }
}
