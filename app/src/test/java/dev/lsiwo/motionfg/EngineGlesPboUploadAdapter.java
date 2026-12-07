package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import java.nio.ByteBuffer;

/** Test-only upload to independent owned RGBA8 2D textures. One PBO per slot.
 * No positive-timeout GL wait. Driver-side allocation/submission can still stall.
 * All calls, including consumption and release, belong to the same current context. */
final class EngineGlesPboUploadAdapter implements AutoCloseable {
    static final class Lease {
        final long generation,sequence,target;
        final int layer; // Logical ring index, not a texture-array layer.
        private final EngineNativeUploadSlots.Ticket ticket;
        private Lease(EngineNativeUploadSlots.Ticket ticket,EngineNativeSdrUploadPacket p) {
            this.ticket=ticket;layer=ticket.layer;generation=p.generation;sequence=p.sequence;target=p.target;
        }
    }
    private final GlContext context;
    private final int w,h,count;
    private final int[] pbo,texture;
    private final long[] fences;
    private final Lease[] leases;
    private final EngineNativeUploadSlots slots;
    private final ByteBuffer staging;
    private boolean closed,broken;
    EngineGlesPboUploadAdapter(GlContext context,int w,int h,int count) {
        if(context==null||w<=0||h<=0||(long)w*h>4096||count<2||count>4)
            throw new IllegalArgumentException("Invalid upload ring");
        this.context=context;this.w=w;this.h=h;this.count=count;
        pbo=new int[count];texture=new int[count];fences=new long[count];leases=new Lease[count];
        slots=new EngineNativeUploadSlots(count);staging=ByteBuffer.allocateDirect(w*h*4);
        GlContext.ensureCurrent(context,"PBO upload initialization");
        int[] oldPbo=new int[1],oldTex=new int[1];
        glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING,oldPbo,0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D,oldTex,0);
        check("PBO upload initialization state");
        try {
            glGenTextures(count,texture,0);
            for(int i=0;i<count;i++) {
                if(texture[i]==0)throw new IllegalStateException("No 2D slot texture");
                for(int j=0;j<i;j++)if(texture[i]==texture[j])
                    throw new IllegalStateException("Aliased slot textures");
                glBindTexture(GL_TEXTURE_2D,texture[i]);
                glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
            }
            glGenBuffers(count,pbo,0);
            for(int buffer:pbo) {
                if(buffer==0)throw new IllegalStateException("No unpack PBO");
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,buffer);
                glBufferData(GL_PIXEL_UNPACK_BUFFER,w*h*4,null,GL_STREAM_DRAW);
            }
            check("PBO upload allocation");
        } catch(RuntimeException failure) {
            try {close();}catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
            throw failure;
        } finally {
            if(!context.isContextLost()) {
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,oldPbo[0]);
                glBindTexture(GL_TEXTURE_2D,oldTex[0]);
            }
        }
    }
    private static void check(String op) {GlContext.checkGlError(glGetError(),op);}
    private void ensureOpen() {
        if(closed||broken)throw new IllegalStateException("Upload ring unavailable");
        GlContext.ensureCurrent(context,"PBO upload ring");
    }
    private boolean signaled(int k) {
        long fence=fences[k];
        if(fence==0)throw new IllegalStateException("Missing fence");
        int result=glClientWaitSync(fence,0,0L);
        if(result==GL_TIMEOUT_EXPIRED)return false;
        if(result!=GL_ALREADY_SIGNALED&&result!=GL_CONDITION_SATISFIED) {
            check("PBO fence poll");
            throw new IllegalStateException("PBO fence wait failed: "+result);
        }
        glDeleteSync(fence);fences[k]=0;check("PBO fence release");
        return true;
    }
    private void fence(int k) {
        if(fences[k]!=0)throw new IllegalStateException("Fence already active");
        fences[k]=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        if(fences[k]==0)throw new IllegalStateException("Could not create PBO fence");
        glFlush();check("PBO fence submission");
    }
    private void reclaim() {
        for(int k=0;k<count;k++) {
            Lease l=leases[k];
            if(l!=null&&slots.state(l.ticket)==EngineNativeUploadSlots.State.RETIRING&&signaled(k)) {
                slots.recycle(l.ticket);leases[k]=null;
            }
        }
    }
    /** Returns null under backpressure. Caller must check identity/age before submit. */
    Lease submit(EngineNativeSdrUploadPacket packet) {
        ensureOpen();
        if(packet==null||packet.width!=w||packet.height!=h)throw new IllegalArgumentException("Invalid packet");
        try {
            reclaim();
            EngineNativeUploadSlots.Ticket ticket=slots.reserve();
            if(ticket==null)return null;
            int k=ticket.layer;Lease lease=new Lease(ticket,packet);leases[k]=lease;
            packet.copyInto(staging);
            int[] prior=new int[6];
            int[] names={GL_PIXEL_UNPACK_BUFFER_BINDING,GL_TEXTURE_BINDING_2D,
                    GL_UNPACK_ALIGNMENT,GL_UNPACK_ROW_LENGTH,GL_UNPACK_SKIP_ROWS,GL_UNPACK_SKIP_PIXELS};
            for(int i=0;i<names.length;i++) {
                int[] value=new int[1];glGetIntegerv(names[i],value,0);prior[i]=value[0];
            }
            int[] imageHeight=new int[1],skipImages=new int[1];
            glGetIntegerv(GL_UNPACK_IMAGE_HEIGHT,imageHeight,0);
            glGetIntegerv(GL_UNPACK_SKIP_IMAGES,skipImages,0);check("PBO upload state");
            try {
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,pbo[k]);
                glBufferSubData(GL_PIXEL_UNPACK_BUFFER,0,w*h*4,staging);
                glBindTexture(GL_TEXTURE_2D,texture[k]);
                glPixelStorei(GL_UNPACK_ALIGNMENT,1);
                glPixelStorei(GL_UNPACK_ROW_LENGTH,0);glPixelStorei(GL_UNPACK_SKIP_ROWS,0);
                glPixelStorei(GL_UNPACK_SKIP_PIXELS,0);glPixelStorei(GL_UNPACK_IMAGE_HEIGHT,0);
                glPixelStorei(GL_UNPACK_SKIP_IMAGES,0);
                // Android's Java GLES20/30 API exposes a Buffer overload, not
                // an int offset overload for glTexSubImage2D. AOSP forwards a
                // null Buffer as a null native pointer (PBO byte offset zero).
                // Check the actual binding before using that interpretation.
                int[] boundUnpack=new int[1];
                glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING,boundUnpack,0);
                check("PBO 2D slot state");
                if(pbo[k]==0||boundUnpack[0]!=pbo[k])
                    throw new IllegalStateException("Missing expected unpack PBO");
                glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,(java.nio.Buffer)null);
                check("PBO 2D slot upload");fence(k);
            } finally {
                if(!context.isContextLost()) {
                    for(int i=2;i<names.length;i++)glPixelStorei(names[i],prior[i]);
                    glPixelStorei(GL_UNPACK_IMAGE_HEIGHT,imageHeight[0]);
                    glPixelStorei(GL_UNPACK_SKIP_IMAGES,skipImages[0]);
                    glBindTexture(GL_TEXTURE_2D,prior[1]);
                    glBindBuffer(GL_PIXEL_UNPACK_BUFFER,prior[0]);
                    check("PBO upload state restore");
                }
            }
            return lease;
        } catch(RuntimeException failure) {broken=true;throw failure;}
    }
    /** Returns the slot-specific 2D texture only after the upload fence. Never grants a presentation deadline. */
    int textureIfReady(Lease lease) {
        ensureOpen();
        if(lease==null)return 0;
        try {
            EngineNativeUploadSlots.State s=slots.state(lease.ticket);
            if(s==EngineNativeUploadSlots.State.UPLOADING&&signaled(lease.layer))slots.ready(lease.ticket);
            return slots.state(lease.ticket)==EngineNativeUploadSlots.State.READY?texture[lease.layer]:0;
        } catch(RuntimeException failure){broken=true;throw failure;}
    }
    /** Failure-only diagnostic; reads already signalled synthetic staging bytes.
     * Never called on the normal upload or timing path. */
    byte[] inspectReadyBuffer(Lease lease) {
        ensureOpen();
        if(lease==null||slots.state(lease.ticket)!=EngineNativeUploadSlots.State.READY)
            throw new IllegalArgumentException("Expected ready upload lease");
        int[] old=new int[1];glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING,old,0);
        check("PBO inspection state");
        boolean mapped=false;
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,pbo[lease.layer]);
            java.nio.Buffer data=glMapBufferRange(GL_PIXEL_UNPACK_BUFFER,0,w*h*4,GL_MAP_READ_BIT);
            mapped=data!=null;
            check("PBO inspection map");
            if(!(data instanceof ByteBuffer))throw new IllegalStateException("Missing mapped byte buffer");
            byte[] result=new byte[w*h*4];((ByteBuffer)data).get(result);
            return result;
        } finally {
            if(!context.isContextLost()) {
                try {
                    if(mapped&&!glUnmapBuffer(GL_PIXEL_UNPACK_BUFFER))
                        throw new IllegalStateException("PBO inspection unmap failed");
                    check("PBO inspection unmap");
                } finally {
                    glBindBuffer(GL_PIXEL_UNPACK_BUFFER,old[0]);check("PBO inspection restore");
                }
            }
        }
    }
    /** Discard pending upload or retire a ready layer AFTER its last consumer command.
     * Retired slots cannot be reused until their respective fence signals. */
    void release(Lease lease) {
        ensureOpen();
        if(lease==null)throw new IllegalArgumentException("Null lease");
        EngineNativeUploadSlots.State state=slots.state(lease.ticket);
        if(state!=EngineNativeUploadSlots.State.UPLOADING&&state!=EngineNativeUploadSlots.State.READY)
            throw new IllegalArgumentException("Inactive lease");
        try {
            if(state==EngineNativeUploadSlots.State.READY)fence(lease.layer);
            slots.retire(lease.ticket);
        } catch(RuntimeException failure){broken=true;throw failure;}
    }
    @Override public void close() {
        if(closed)return;
        if(!context.isContextLost())GlContext.ensureCurrent(context,"PBO upload close");
        closed=true;slots.close();
        if(context.isContextLost())return;
        for(long f:fences)if(f!=0)glDeleteSync(f);
        glDeleteBuffers(count,pbo,0);glDeleteTextures(count,texture,0);
        check("PBO upload cleanup");
    }
}
