package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import static android.opengl.EGL14.*;
import android.opengl.EGLContext;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

/** Research-only Android transport. Owns an unshared EGL context on an external
 * worker thread; exactly one in-flight request. Never called by the live renderer.
 * On cancellation after submission, timeout or uncertain GPU state, destroy
 * the context rather than reusing any potentially in-flight resources. */
final class Mfg1AndroidGlesTransport implements Mfg1GlesBatchBridge.Transport, AutoCloseable {
    static final class Unsupported extends IllegalStateException {
        Unsupported(String message) { super(message); }
    }
    private static final String VERTEX =
            "#version 300 es\n" +
            "void main(){ vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));" +
            "gl_Position=vec4(p*2.0-1.0,0.0,1.0); }\n";
    // Exact research shader snapshot: Git blob 672ac46c262b9599a06ef29d05deaa56cf89c8a8.
    private static final String FRAGMENT =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "precision highp int;\n" +
            "\n" +
            "// Research-only MFG1 residual, one row per output pixel. Input: 3 RGBA32F\n" +
            "// texels per row, 12 normalized features. 225 coefficients in MFG1 order,\n" +
            "// padded to 57 vec4s. The prior logit, offset and sigmoid stay on the CPU.\n" +
            "uniform highp sampler2D features;\n" +
            "uniform vec4 weights[57];\n" +
            "out vec4 result;\n" +
            "\n" +
            "float weight(int index) {\n" +
            "    return weights[index / 4][index % 4];\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    int row = int(gl_FragCoord.y);\n" +
            "    vec4 a = texelFetch(features, ivec2(0, row), 0);\n" +
            "    vec4 b = texelFetch(features, ivec2(1, row), 0);\n" +
            "    vec4 c = texelFetch(features, ivec2(2, row), 0);\n" +
            "    float residual = 0.0;\n" +
            "    for (int j = 0; j < 16; ++j) {\n" +
            "        int base = 12 * j;\n" +
            "        float dotValue = 0.0;\n" +
            "        for (int k = 0; k < 4; ++k) dotValue += weight(base + k) * a[k];\n" +
            "        for (int k = 0; k < 4; ++k) dotValue += weight(base + 4 + k) * b[k];\n" +
            "        for (int k = 0; k < 4; ++k) dotValue += weight(base + 8 + k) * c[k];\n" +
            "        residual += weight(208 + j) * tanh(dotValue + weight(192 + j));\n" +
            "    }\n" +
            "    result = vec4(residual, 0.0, 0.0, 1.0);\n" +
            "}\n";
    private final Thread owner = Thread.currentThread();
    private final int maxRows;
    private final long timeoutNs;
    private final FloatBuffer upload;
    private GlContext context;
    private EGLContext eglOwner;
    private int program, feature, output, fbo, pbo, vao, weights;
    private boolean closed, busy;

    Mfg1AndroidGlesTransport(int maxRows, long timeoutNs) {
        if (maxRows < 1 || maxRows > EngineInferenceWorker.MAX_ROWS ||
                timeoutNs < 1 || timeoutNs > 2_000_000_000L)
            throw new IllegalArgumentException("Invalid research transport bounds");
        if (!EGL_NO_CONTEXT.equals(eglGetCurrentContext()))
            throw new IllegalStateException("Dedicated thread without a current EGL context required");
        this.maxRows = maxRows; this.timeoutNs = timeoutNs;
        upload = ByteBuffer.allocateDirect(maxRows * 48).order(ByteOrder.nativeOrder()).asFloatBuffer();
        try {
            context = new GlContext(GlContext.SDR, false);
            eglOwner = eglGetCurrentContext();
            int[] n = new int[1];
            glGetIntegerv(GL_MAX_TEXTURE_SIZE,n,0); check("texture limit");
            if (n[0] < Math.max(3,maxRows)) throw new Unsupported("Texture height limit");
            glGetIntegerv(GL_MAX_FRAGMENT_UNIFORM_VECTORS,n,0); check("uniform limit");
            if (n[0] < 58) throw new Unsupported("Fragment uniform limit");
            String extensions = glGetString(GL_EXTENSIONS);
            check("extensions");
            if (extensions == null || !java.util.Arrays.asList(extensions.split(" ")).contains("GL_EXT_color_buffer_float"))
                throw new Unsupported("RGBA32F color attachment extension absent");
            program = link();
            int features = glGetUniformLocation(program,"features");
            weights = glGetUniformLocation(program,"weights[0]");
            if (features < 0 || weights < 0) throw new IllegalStateException("Missing MFG1 uniforms");
            glUseProgram(program); glUniform1i(features,0);
            feature = texture(3,maxRows); output = texture(1,maxRows);
            glGenFramebuffers(1,n,0); fbo=n[0];
            glBindFramebuffer(GL_FRAMEBUFFER,fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,output,0);
            check("framebuffer attachment");
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                throw new Unsupported("RGBA32F framebuffer incomplete");
            glReadBuffer(GL_COLOR_ATTACHMENT0);
            glGenBuffers(1,n,0); pbo=n[0]; glBindBuffer(GL_PIXEL_PACK_BUFFER,pbo);
            glBufferData(GL_PIXEL_PACK_BUFFER,maxRows*16,null,GL_STREAM_READ);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            glGenVertexArrays(1,n,0); vao=n[0]; glBindVertexArray(vao);
            glPixelStorei(GL_PACK_ALIGNMENT,4);
            glPixelStorei(GL_UNPACK_ALIGNMENT,4);
            glDisable(GL_DITHER); glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST);
            check("MFG1 allocation");
            if (feature==0 || output==0 || fbo==0 || pbo==0 || vao==0)
                throw new IllegalStateException("Zero GL resource name");
        } catch (RuntimeException | Error failure) {
            retire(); throw failure;
        }
    }

    private static void check(String stage) { GlContext.checkGlError(glGetError(),stage); }
    private static int compile(int type,String source) {
        int shader=glCreateShader(type);
        glShaderSource(shader,source); glCompileShader(shader);
        int[] status=new int[1]; glGetShaderiv(shader,GL_COMPILE_STATUS,status,0);
        if (status[0]!=GL_TRUE) throw new IllegalStateException("MFG1 shader: "+glGetShaderInfoLog(shader));
        check("shader compilation"); return shader;
    }
    private static int link() {
        int v=compile(GL_VERTEX_SHADER,VERTEX), f=compile(GL_FRAGMENT_SHADER,FRAGMENT);
        int program=glCreateProgram(); glAttachShader(program,v); glAttachShader(program,f);
        glLinkProgram(program); int[] status=new int[1]; glGetProgramiv(program,GL_LINK_STATUS,status,0);
        if(status[0]!=GL_TRUE) throw new IllegalStateException("MFG1 link: "+glGetProgramInfoLog(program));
        glDeleteShader(v); glDeleteShader(f); check("program link"); return program;
    }
    private static int texture(int w,int h) {
        int[] n=new int[1]; glGenTextures(1,n,0); glBindTexture(GL_TEXTURE_2D,n[0]);
        glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA32F,w,h);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        check("float texture allocation"); return n[0];
    }
    private void requireOwner() {
        if(Thread.currentThread()!=owner) throw new IllegalStateException("Wrong MFG1 owner thread");
    }
    private void requireOpen() {
        requireOwner();
        if(closed || busy || context==null || !eglOwner.equals(eglGetCurrentContext()))
            throw new IllegalStateException("MFG1 context unavailable or busy");
        GlContext.ensureCurrent(context,"MFG1 transport");
    }
    @Override public float[] execute(int rows,float[] features,float[] coefficients,BooleanSupplier current) {
        requireOpen();
        if(rows<1 || rows>maxRows || features==null || features.length!=rows*12 ||
                coefficients==null || coefficients.length!=228 || current==null)
            throw new IllegalArgumentException("Invalid MFG1 upload");
        for(float x:features) if(!Float.isFinite(x)||x<0||x>1) throw new IllegalArgumentException("Invalid feature");
        for(float w:coefficients) if(!Float.isFinite(w)||Math.abs(w)>100) throw new IllegalArgumentException("Invalid coefficient");
        if(coefficients[225]!=0||coefficients[226]!=0||coefficients[227]!=0)
            throw new IllegalArgumentException("Invalid coefficient padding");
        if(!current.getAsBoolean()) return null;
        busy=true;
        final long started=System.nanoTime();
        try {
            upload.clear(); upload.put(features); upload.flip();
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D,feature);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,3,rows,GL_RGBA,GL_FLOAT,upload);
            glUseProgram(program); glUniform4fv(weights,57,coefficients,0);
            glBindFramebuffer(GL_FRAMEBUFFER,fbo); glViewport(0,0,1,rows);
            glBindVertexArray(vao); glDrawArrays(GL_TRIANGLES,0,3);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,pbo);
            glReadPixels(0,0,1,rows,GL_RGBA,GL_FLOAT,0);
            long fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            glFlush(); check("MFG1 submission");
            if(fence==0) throw new IllegalStateException("Zero readback fence");
            for(;;) {
                if(!current.getAsBoolean()||Thread.currentThread().isInterrupted()) {
                    retire(); return null;
                }
                if(System.nanoTime()-started>=timeoutNs)
                    throw new IllegalStateException("MFG1 fence timeout");
                int state=glClientWaitSync(fence,0,0);
                check("MFG1 fence poll");
                if(state==GL_ALREADY_SIGNALED||state==GL_CONDITION_SATISFIED) break;
                if(state!=GL_TIMEOUT_EXPIRED) throw new IllegalStateException("MFG1 fence wait failed");
                LockSupport.parkNanos(100_000L);
            }
            Buffer mapped=glMapBufferRange(GL_PIXEL_PACK_BUFFER,0,rows*16,GL_MAP_READ_BIT);
            check("MFG1 readback map");
            if(!(mapped instanceof ByteBuffer)) throw new IllegalStateException("Invalid mapped buffer");
            float[] values=new float[rows*4];
            boolean valid;
            try {
                ByteBuffer bytes=(ByteBuffer)mapped;
                bytes.order(ByteOrder.nativeOrder()).asFloatBuffer().get(values);
            } finally { valid=glUnmapBuffer(GL_PIXEL_PACK_BUFFER); }
            check("MFG1 readback unmap");
            if(!valid) throw new IllegalStateException("Corrupted readback");
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0); glDeleteSync(fence); check("MFG1 retirement");
            return current.getAsBoolean() ? values : null;
        } catch (RuntimeException | Error failure) {
            retire(); throw failure;
        } finally { busy=false; }
    }
    private void retire() {
        // Unshared context owns all GL names; no manual deletion of uncertain in-flight objects.
        closed=true;
        if(context!=null) { GlContext c=context; context=null; c.close(); }
    }
    boolean isRetired() { requireOwner(); return closed; }
    @Override public void close() {
        requireOwner();
        if(closed) return;
        if(busy || !eglOwner.equals(eglGetCurrentContext()))
            throw new IllegalStateException("Cannot close busy or non-current MFG1 context");
        retire();
    }
}
