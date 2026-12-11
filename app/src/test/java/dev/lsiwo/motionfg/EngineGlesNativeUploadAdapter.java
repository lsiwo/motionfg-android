package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import java.nio.ByteBuffer;

/** Test-only explicit SDR texture upload. No allocation of textures or presentation.
 * Direct client upload may incur driver synchronization; do not use on a live render path.
 * Caller owns context, RGBA8 texture storage, identity and deadline checks. */
final class EngineGlesNativeUploadAdapter {
    private final GlContext context;
    private final ByteBuffer staging;
    private final int width,height;
    EngineGlesNativeUploadAdapter(GlContext context,int width,int height) {
        if(context==null||width<=0||height<=0||(long)width*height>4096)
            throw new IllegalArgumentException("Invalid upload geometry");
        this.context=context;this.width=width;this.height=height;
        staging=ByteBuffer.allocateDirect(width*height*4);
    }
    void upload(int texture,EngineNativeSdrUploadPacket packet) {
        if(texture<=0||packet==null||packet.width!=width||packet.height!=height)
            throw new IllegalArgumentException("Invalid upload target");
        GlContext.ensureCurrent(context,"native SDR upload");
        packet.copyInto(staging);
        int[] oldTexture=new int[1],oldPbo=new int[1],alignment=new int[1],
                rowLength=new int[1],skipRows=new int[1],skipPixels=new int[1];
        glGetIntegerv(GL_TEXTURE_BINDING_2D,oldTexture,0);
        glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING,oldPbo,0);
        glGetIntegerv(GL_UNPACK_ALIGNMENT,alignment,0);
        glGetIntegerv(GL_UNPACK_ROW_LENGTH,rowLength,0);
        glGetIntegerv(GL_UNPACK_SKIP_ROWS,skipRows,0);
        glGetIntegerv(GL_UNPACK_SKIP_PIXELS,skipPixels,0);
        GlContext.checkGlError(glGetError(),"native SDR upload state query");
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
            glBindTexture(GL_TEXTURE_2D,texture);
            glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
            glPixelStorei(GL_UNPACK_SKIP_ROWS,0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS,0);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,staging);
            GlContext.checkGlError(glGetError(),"native SDR texture upload");
        } finally {
            if(!context.isContextLost()) {
                glPixelStorei(GL_UNPACK_ALIGNMENT,alignment[0]);
                glPixelStorei(GL_UNPACK_ROW_LENGTH,rowLength[0]);
                glPixelStorei(GL_UNPACK_SKIP_ROWS,skipRows[0]);
                glPixelStorei(GL_UNPACK_SKIP_PIXELS,skipPixels[0]);
                glBindTexture(GL_TEXTURE_2D,oldTexture[0]);
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,oldPbo[0]);
                GlContext.checkGlError(glGetError(),"native SDR upload state restore");
            }
        }
    }
}
