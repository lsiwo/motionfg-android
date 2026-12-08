package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import android.content.res.AssetManager;
import java.nio.ByteBuffer;

/** Small, exclusive-context GLES spatial reference parity diagnostic. Not a live renderer. */
final class EngineSpatialSrGpuProbe {
    private static final String FRAGMENT =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "precision highp int;\n" +
            "uniform highp sampler2D image;\n" +
            "uniform int scale;\n" +
            "out vec4 color;\n" +
            "float sinc(float x) { return abs(x)<1e-6 ? 1.0 : sin(3.141592653589793*x)/(3.141592653589793*x); }\n" +
            "float kernel(float x) { return abs(x)<3.0 ? sinc(x)*sinc(x/3.0) : 0.0; }\n" +
            "vec3 sampleAt(ivec2 p) { return texelFetch(image,clamp(p,ivec2(0),textureSize(image,0)-1),0).rgb; }\n" +
            "vec3 initialAt(ivec2 p) {\n" +
            "    vec2 u=(vec2(p)+0.5)/float(scale)-0.5;\n" +
            "    ivec2 base=ivec2(floor(u));\n" +
            "    vec3 sum=vec3(0.0); float total=0.0;\n" +
            "    for(int y=-2;y<=3;y++) for(int x=-2;x<=3;x++) {\n" +
            "        ivec2 q=base+ivec2(x,y);\n" +
            "        float w=kernel(u.x-float(q.x))*kernel(u.y-float(q.y));\n" +
            "        sum+=sampleAt(q)*w; total+=w;\n" +
            "    }\n" +
            "    return sum/total;\n" +
            "}\n" +
            "void main() {\n" +
            "    ivec2 p=ivec2(gl_FragCoord.xy), parent=p/scale;\n" +
            "    vec3 target=sampleAt(parent), lo=target, hi=target;\n" +
            "    for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++) {\n" +
            "        vec3 v=sampleAt(parent+ivec2(x,y)); lo=min(lo,v); hi=max(hi,v);\n" +
            "    }\n" +
            "    vec3 block[16]; vec3 mn=vec3(1e6), mx=vec3(-1e6);\n" +
            "    for(int i=0;i<16;i++) {\n" +
            "        if(i>=scale*scale) break;\n" +
            "        vec3 v=initialAt(parent*scale+ivec2(i%scale,i/scale));\n" +
            "        block[i]=v; mn=min(mn,v); mx=max(mx,v);\n" +
            "    }\n" +
            "    vec3 left=lo-mx, right=hi-mn;\n" +
            "    for(int iter=0;iter<30;iter++) {\n" +
            "        vec3 mid=(left+right)*0.5, sum=vec3(0.0);\n" +
            "        for(int i=0;i<16;i++) {\n" +
            "            if(i>=scale*scale) break;\n" +
            "            sum+=clamp(block[i]+mid,lo,hi);\n" +
            "        }\n" +
            "        bvec3 below=lessThan(sum,target*float(scale*scale));\n" +
            "        left=mix(left,mid,below); right=mix(mid,right,below);\n" +
            "    }\n" +
            "    ivec2 offset=p-parent*scale;\n" +
            "    vec3 projected=clamp(block[offset.y*scale+offset.x]+(left+right)*0.5,lo,hi);\n" +
            "    bvec3 extreme=equal(target,lo);\n" +
            "    extreme=bvec3(extreme.x||target.x==hi.x,extreme.y||target.y==hi.y,extreme.z||target.z==hi.z);\n" +
            "    color=vec4(mix(projected,target,extreme),1.0);\n" +
            "}\n";
    // The integer intermediate preserves signed/out-of-range Lanczos values
    // without requiring a floating-point color-buffer extension.
    static String initialFragment() {
        return FRAGMENT.substring(0,FRAGMENT.indexOf("void main()"))
                .replace("out vec4 color;","out highp uvec4 color;")
                + "void main(){color=uvec4(floatBitsToUint(initialAt(ivec2(gl_FragCoord.xy))),0u);}";
    }
    private static String projectionFragment() {
        int begin=FRAGMENT.indexOf("vec3 initialAt("), end=FRAGMENT.indexOf("void main()");
        return FRAGMENT.substring(0,begin)
                + "uniform highp usampler2D initialImage;\n"
                + "vec3 initialAt(ivec2 p){return uintBitsToFloat(texelFetch(initialImage,p,0).rgb);}\n"
                + FRAGMENT.substring(end);
    }
    static String blockFragment() {
        String source=projectionFragment();
        int tail=source.indexOf("    ivec2 offset=p-parent*scale;");
        return source.substring(0,tail)
                .replace("out vec4 color;","out highp uvec4 color;")
                .replace("ivec2 p=ivec2(gl_FragCoord.xy), parent=p/scale;",
                         "ivec2 parent=ivec2(gl_FragCoord.xy);")
                + "color=uvec4(floatBitsToUint((left+right)*0.5),0u);}";
    }
    static String resolveFragment() {
        String source=projectionFragment();
        int begin=source.indexOf("    vec3 block[16]"), end=source.indexOf("    bvec3 extreme=");
        return source.substring(0,begin)
                .replace("uniform highp usampler2D initialImage;",
                         "uniform highp usampler2D initialImage;\nuniform highp usampler2D blockShift;")
                + "vec3 shift=uintBitsToFloat(texelFetch(blockShift,parent,0).rgb);\n"
                + "vec3 projected=clamp(initialAt(p)+shift,lo,hi);\n"
                + source.substring(end);
    }
    // Preserve the normalized spatial result for an integer-texture temporal consumer.
    static String exactResolveFragment() {
        return resolveFragment().replace("out vec4 color;","out highp uvec4 color;")
                .replace("color=vec4(mix(projected,target,extreme),1.0);",
                         "color=uvec4(floatBitsToUint(mix(projected,target,extreme)),0u);");
    }
    // Memory-bounded alternative: recompute initial values in the block and
    // resolve passes, retaining only the source-resolution shift texture.
    private static String withoutInitialCache(String source) {
        int begin=source.indexOf("uniform highp usampler2D initialImage;\n");
        int end=source.indexOf("vec3 initialAt(ivec2 p){return uintBitsToFloat(texelFetch(initialImage,p,0).rgb);}\n",begin);
        if(begin<0||end<0)throw new IllegalStateException("SR shader composition");
        String direct=FRAGMENT.substring(FRAGMENT.indexOf("vec3 initialAt("),FRAGMENT.indexOf("void main()"));
        int after=end+"vec3 initialAt(ivec2 p){return uintBitsToFloat(texelFetch(initialImage,p,0).rgb);}\n".length();
        String declarations=source.substring(begin,end).replace("uniform highp usampler2D initialImage;\n","");
        return source.substring(0,begin)+declarations+direct+source.substring(after);
    }
    private static int link(int vertex,String fragmentSource,String label) {
        int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,fragmentSource,label);
        int program=glCreateProgram();glAttachShader(program,vertex);glAttachShader(program,fragment);glLinkProgram(program);
        int[] linked=new int[1];glGetProgramiv(program,GL_LINK_STATUS,linked,0);
        require(linked[0]!=0,label+": "+glGetProgramInfoLog(program));
        glDetachShader(program,fragment);glDeleteShader(fragment);
        return program;
    }
    private static void require(boolean ok,String message) {
        if(!ok) throw new AssertionError(message);
    }
    private static void check(String op) { GlContext.checkGlError(glGetError(),op); }
    private static void timedPass(int program,int scaleLocation,int scale,int target,
            int w,int h,int source,int initial,int shift) {
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,target,0);
        require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR timing target");
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,source);
        glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,initial);
        glActiveTexture(GL_TEXTURE2);glBindTexture(GL_TEXTURE_2D,shift);
        glUseProgram(program);glUniform1i(scaleLocation,scale);glViewport(0,0,w,h);
        glDrawArrays(GL_TRIANGLES,0,3);check("SR timing pass");
    }

    private static void timedCandidate(int mode,int[] programs,int[] locations,int[] tex,int w,int h,int scale) {
        int ow=w*scale,oh=h*scale;
        if(mode==0) {
            timedPass(programs[0],locations[0],scale,tex[1],ow,oh,tex[0],0,0);
        } else if(mode==1 || mode==2) {
            timedPass(programs[1],locations[1],scale,tex[2],ow,oh,tex[0],0,0);
            if(mode==1) {
                timedPass(programs[2],locations[2],scale,tex[1],ow,oh,tex[0],tex[2],0);
            } else {
                timedPass(programs[3],locations[3],scale,tex[3],w,h,tex[0],tex[2],0);
                timedPass(programs[4],locations[4],scale,tex[1],ow,oh,tex[0],tex[2],tex[3]);
            }
        } else {
            timedPass(programs[5],locations[5],scale,tex[3],w,h,tex[0],0,0);
            timedPass(programs[6],locations[6],scale,tex[1],ow,oh,tex[0],0,tex[3]);
        }
    }

    // Matched small offscreen comparison, not a live-device throughput estimate.
    private static String timing(GlContext context,int[] programs,int[] locations) throws Exception {
        final int w=32,h=24,repeats=3;
        String[] names={"direct","split","block","compact"};
        StringBuilder report=new StringBuilder();
        for(int scale=2;scale<=4;scale++) {
            int ow=w*scale,oh=h*scale;
            int[] tex=new int[4];glGenTextures(4,tex,0);
            for(int i=0;i<4;i++) {
                glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,tex[i]);
                glTexStorage2D(GL_TEXTURE_2D,1,i>=2?GL_RGBA32UI:GL_RGBA8,
                        i==0||i==3?w:ow,i==0||i==3?h:oh);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
            }
            ByteBuffer source=ByteBuffer.allocateDirect(w*h*4);
            float[] rgb=new float[w*h*3];
            EngineSpatialSrReference cpu=new EngineSpatialSrReference(w,h,scale);
            float[] expected=new float[cpu.outputLength()];
            for(int i=0;i<w*h;i++) {
                for(int c=0;c<3;c++) {
                    int v=(i*73+i*i*19+c*67+scale*11)%256;
                    source.put((byte)v);rgb[i*3+c]=v/255f;
                }
                source.put((byte)255);
            }
            source.flip();cpu.reconstruct(rgb,expected);
            glBindTexture(GL_TEXTURE_2D,tex[0]);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,source);
            check("SR timing setup");
            long[][] submit=new long[4][repeats],observed=new long[4][repeats];
            int[] error=new int[4];
            ByteBuffer pixels=ByteBuffer.allocateDirect(ow*oh*4);
            // Warm and validate each exact timed code path before measuring.
            for(int mode=0;mode<4;mode++) {
                timedCandidate(mode,programs,locations,tex,w,h,scale);
                EngineFullGpuProbe.completed(context);
                pixels.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
                check("SR timing parity");
                for(int i=0;i<ow*oh;i++) {
                    require((pixels.get(i*4+3)&255)==255,"SR timing alpha");
                    for(int c=0;c<3;c++) {
                        int delta=Math.abs((pixels.get(i*4+c)&255)-Math.round(expected[i*3+c]*255f));
                        error[mode]=Math.max(error[mode],delta);
                        require(delta<=1,"SR timing geometry parity");
                    }
                }
            }
            // Rotate the order; each sample starts after all earlier GL work.
            for(int trial=0;trial<repeats;trial++) for(int step=0;step<4;step++) {
                int mode=(step+trial+scale)%4;
                EngineFullGpuProbe.completed(context);
                long start=System.nanoTime();
                timedCandidate(mode,programs,locations,tex,w,h,scale);
                long submitted=System.nanoTime();
                long done=EngineFullGpuProbe.completed(context);
                submit[mode][trial]=submitted-start;observed[mode][trial]=done-start;
                require(submit[mode][trial]>0&&observed[mode][trial]>=submit[mode][trial],"SR timing interval");
            }
            for(int mode=0;mode<4;mode++) {
                report.append("MOTIONFG_SPATIAL_COST: scale=").append(scale).append(" mode=").append(names[mode])
                      .append(" source=32x24 samples=3 max_code_error=").append(error[mode]).append(" submit_ns=");
                for(int k=0;k<repeats;k++) { if(k>0)report.append(':');report.append(submit[mode][k]); }
                report.append(" observed_ns=");
                for(int k=0;k<repeats;k++) { if(k>0)report.append(':');report.append(observed[mode][k]); }
                report.append(" scope=offscreen-only\n");
            }
            for(int unit=0;unit<3;unit++){glActiveTexture(GL_TEXTURE0+unit);glBindTexture(GL_TEXTURE_2D,0);}
            glActiveTexture(GL_TEXTURE0);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
            glDeleteTextures(4,tex,0);
        }
        return report.toString();
    }

    static String run(AssetManager assets) throws Exception {
        int cases=0, channels=0, maxError=0, splitMaxError=0, splitDelta=0;
        int blockMaxError=0, blockDelta=0, blockVsSplit=0;
        int compactMaxError=0, compactVsBlock=0;
        String cost;
        try(GlContext context=new GlContext(GlContext.SDR,false)) {
            int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"SR vertex");
            int program=link(vertex,FRAGMENT,"SR bounded projection");
            int initialProgram=link(vertex,initialFragment(),"SR initial integer target");
            int projectionProgram=link(vertex,projectionFragment(),"SR cached projection");
            int blockProgram=link(vertex,blockFragment(),"SR low-resolution block projection");
            int resolveProgram=link(vertex,resolveFragment(),"SR final resolve");
            int compactBlock=link(vertex,withoutInitialCache(blockFragment()),"SR compact block");
            int compactResolve=link(vertex,withoutInitialCache(resolveFragment()),"SR compact resolve");
            glUseProgram(program);glUniform1i(glGetUniformLocation(program,"image"),0);
            int scaleLocation=glGetUniformLocation(program,"scale");
            glUseProgram(initialProgram);glUniform1i(glGetUniformLocation(initialProgram,"image"),0);
            int initialScale=glGetUniformLocation(initialProgram,"scale");
            glUseProgram(projectionProgram);glUniform1i(glGetUniformLocation(projectionProgram,"image"),0);
            glUniform1i(glGetUniformLocation(projectionProgram,"initialImage"),1);
            int projectionScale=glGetUniformLocation(projectionProgram,"scale");
            glUseProgram(blockProgram);glUniform1i(glGetUniformLocation(blockProgram,"image"),0);
            glUniform1i(glGetUniformLocation(blockProgram,"initialImage"),1);
            int blockScale=glGetUniformLocation(blockProgram,"scale");
            glUseProgram(resolveProgram);glUniform1i(glGetUniformLocation(resolveProgram,"image"),0);
            glUniform1i(glGetUniformLocation(resolveProgram,"initialImage"),1);
            glUniform1i(glGetUniformLocation(resolveProgram,"blockShift"),2);
            int resolveScale=glGetUniformLocation(resolveProgram,"scale");
            glUseProgram(compactBlock);glUniform1i(glGetUniformLocation(compactBlock,"image"),0);
            int compactBlockScale=glGetUniformLocation(compactBlock,"scale");
            glUseProgram(compactResolve);glUniform1i(glGetUniformLocation(compactResolve,"image"),0);
            glUniform1i(glGetUniformLocation(compactResolve,"blockShift"),2);
            int compactResolveScale=glGetUniformLocation(compactResolve,"scale");
            glDisable(GL_DITHER);glDisable(GL_BLEND);glDisable(GL_SCISSOR_TEST);
            int[] fbo=new int[1], tex=new int[4];glGenFramebuffers(1,fbo,0);
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
            glPixelStorei(GL_PACK_ALIGNMENT,1);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            for(int[] shape:new int[][]{{1,1},{5,3},{7,5}}) for(int scale=2;scale<=4;scale++) {
                int w=shape[0],h=shape[1],ow=w*scale,oh=h*scale;
                EngineSpatialSrReference cpu=new EngineSpatialSrReference(w,h,scale);
                float[] input=new float[w*h*3],expected=new float[cpu.outputLength()];
                ByteBuffer source=ByteBuffer.allocateDirect(w*h*4),out=ByteBuffer.allocateDirect(ow*oh*4);
                for(int i=0;i<w*h;i++) {
                    for(int c=0;c<3;c++) {
                        int v=(i*73+i*i*19+c*67+scale*11)%256;
                        source.put((byte)v);input[i*3+c]=v/255f;
                    }
                    source.put((byte)255);
                }
                source.flip();cpu.reconstruct(input,expected);
                glGenTextures(4,tex,0);
                for(int j=0;j<4;j++) {
                    glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,tex[j]);
                    glTexStorage2D(GL_TEXTURE_2D,1,j>=2?GL_RGBA32UI:GL_RGBA8,
                            j==0||j==3?w:ow,j==0||j==3?h:oh);
                    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
                }
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[1],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR target incomplete");
                glBindTexture(GL_TEXTURE_2D,tex[0]);glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,source);
                glUseProgram(program);glUniform1i(scaleLocation,scale);glViewport(0,0,ow,oh);glDrawArrays(GL_TRIANGLES,0,3);
                glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,out);check("SR parity readback");
                for(int i=0;i<ow*oh;i++) {
                    require((out.get(i*4+3)&255)==255,"SR alpha");
                    for(int c=0;c<3;c++) {
                        int delta=Math.abs((out.get(i*4+c)&255)-Math.round(expected[i*3+c]*255f));
                        maxError=Math.max(maxError,delta);channels++;
                        require(delta<=1,"SR CPU/GPU parity exceeds one code value");
                    }
                }
                byte[] baseline=new byte[ow*oh*4];
                for(int i=0;i<baseline.length;i++)baseline[i]=out.get(i);
                // Pass 1 calculates each expensive Lanczos output exactly once.
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[2],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR integer target incomplete");
                glUseProgram(initialProgram);glUniform1i(initialScale,scale);glDrawArrays(GL_TRIANGLES,0,3);
                check("SR initial integer pass");
                // Pass 2 reads cached initial values. Never sample the attached target.
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[1],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR split target incomplete");
                glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,tex[2]);
                glUseProgram(projectionProgram);glUniform1i(projectionScale,scale);glDrawArrays(GL_TRIANGLES,0,3);
                out.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,out);check("SR split parity readback");
                for(int i=0;i<ow*oh;i++) {
                    require((out.get(i*4+3)&255)==255,"SR split alpha");
                    for(int c=0;c<3;c++) {
                        int actual=out.get(i*4+c)&255;
                        int delta=Math.abs(actual-Math.round(expected[i*3+c]*255f));
                        int originalDelta=Math.abs(actual-(baseline[i*4+c]&255));
                        splitMaxError=Math.max(splitMaxError,delta);splitDelta=Math.max(splitDelta,originalDelta);
                        require(delta<=1&&originalDelta<=1,"SR split parity exceeds one code value");
                    }
                }
                byte[] split=new byte[ow*oh*4];
                for(int i=0;i<split.length;i++)split[i]=out.get(i);
                // One projection solve for each source pixel, not each output pixel.
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[3],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR block target incomplete");
                glUseProgram(blockProgram);glUniform1i(blockScale,scale);glViewport(0,0,w,h);
                glDrawArrays(GL_TRIANGLES,0,3);check("SR block projection pass");
                // Restore full-resolution viewport; resolve uses both cached textures.
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[1],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR resolve target incomplete");
                glActiveTexture(GL_TEXTURE2);glBindTexture(GL_TEXTURE_2D,tex[3]);
                glUseProgram(resolveProgram);glUniform1i(resolveScale,scale);glViewport(0,0,ow,oh);
                glDrawArrays(GL_TRIANGLES,0,3);
                out.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,out);check("SR block parity readback");
                for(int i=0;i<ow*oh;i++) {
                    require((out.get(i*4+3)&255)==255,"SR block alpha");
                    for(int c=0;c<3;c++) {
                        int actual=out.get(i*4+c)&255;
                        int delta=Math.abs(actual-Math.round(expected[i*3+c]*255f));
                        int originalDelta=Math.abs(actual-(baseline[i*4+c]&255));
                        int splitDifference=Math.abs(actual-(split[i*4+c]&255));
                        blockMaxError=Math.max(blockMaxError,delta);blockDelta=Math.max(blockDelta,originalDelta);
                        blockVsSplit=Math.max(blockVsSplit,splitDifference);
                        require(delta<=1&&originalDelta<=1&&splitDifference<=1,"SR block parity exceeds one code value");
                    }
                }
                byte[] cachedBlock=new byte[ow*oh*4];
                for(int i=0;i<cachedBlock.length;i++)cachedBlock[i]=out.get(i);
                // Discard the full-resolution 16-byte/pixel intermediate before
                // exercising the compact path. Only source, output and shift remain.
                glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,0);
                glDeleteTextures(1,tex,2);tex[2]=0;
                glActiveTexture(GL_TEXTURE2);glBindTexture(GL_TEXTURE_2D,0);
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[3],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR compact block target incomplete");
                glUseProgram(compactBlock);glUniform1i(compactBlockScale,scale);glViewport(0,0,w,h);
                glDrawArrays(GL_TRIANGLES,0,3);check("SR compact block");
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[1],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR compact resolve target incomplete");
                glBindTexture(GL_TEXTURE_2D,tex[3]);
                glUseProgram(compactResolve);glUniform1i(compactResolveScale,scale);glViewport(0,0,ow,oh);
                glDrawArrays(GL_TRIANGLES,0,3);
                out.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,out);check("SR compact parity readback");
                for(int i=0;i<ow*oh;i++) {
                    require((out.get(i*4+3)&255)==255,"SR compact alpha");
                    for(int c=0;c<3;c++) {
                        int actual=out.get(i*4+c)&255;
                        int delta=Math.abs(actual-Math.round(expected[i*3+c]*255f));
                        int cachedDelta=Math.abs(actual-(cachedBlock[i*4+c]&255));
                        compactMaxError=Math.max(compactMaxError,delta);compactVsBlock=Math.max(compactVsBlock,cachedDelta);
                        require(delta<=1&&cachedDelta<=1,"SR compact parity exceeds one code value");
                    }
                }
                glActiveTexture(GL_TEXTURE2);glBindTexture(GL_TEXTURE_2D,0);
                glActiveTexture(GL_TEXTURE0);
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
                glDeleteTextures(4,tex,0);cases++;
            }
            check("SR parity complete");
            cost=timing(context,new int[]{program,initialProgram,projectionProgram,blockProgram,resolveProgram,compactBlock,compactResolve},
                    new int[]{scaleLocation,initialScale,projectionScale,blockScale,resolveScale,compactBlockScale,compactResolveScale});
        }
        return "MOTIONFG_SPATIAL_GPU: cases="+cases+" rgb_channels="+channels+" max_code_error="+maxError+" split_max_code_error="+splitMaxError
                +" split_vs_original="+splitDelta+" block_max_code_error="+blockMaxError
                +" block_vs_original="+blockDelta+" block_vs_split="+blockVsSplit
                +" compact_max_code_error="+compactMaxError+" compact_vs_block="+compactVsBlock+" scope=offscreen-only\n"+cost.trim();
    }
}
