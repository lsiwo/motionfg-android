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
    private static void require(boolean ok,String message) {
        if(!ok) throw new AssertionError(message);
    }
    private static void check(String op) { GlContext.checkGlError(glGetError(),op); }
    static String run(AssetManager assets) throws Exception {
        int cases=0, channels=0, maxError=0;
        try(GlContext context=new GlContext(GlContext.SDR,false)) {
            int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"SR vertex");
            int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,FRAGMENT,"SR bounded projection");
            int program=glCreateProgram();glAttachShader(program,vertex);glAttachShader(program,fragment);glLinkProgram(program);
            int[] linked=new int[1];glGetProgramiv(program,GL_LINK_STATUS,linked,0);
            require(linked[0]!=0,"SR link: "+glGetProgramInfoLog(program));
            glUseProgram(program);glUniform1i(glGetUniformLocation(program,"image"),0);
            int scaleLocation=glGetUniformLocation(program,"scale");
            glDisable(GL_DITHER);glDisable(GL_BLEND);glDisable(GL_SCISSOR_TEST);
            int[] fbo=new int[1], tex=new int[2];glGenFramebuffers(1,fbo,0);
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
                glGenTextures(2,tex,0);
                for(int j=0;j<2;j++) {
                    glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,tex[j]);
                    glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,j==0?w:ow,j==0?h:oh);
                    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
                }
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[1],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"SR target incomplete");
                glBindTexture(GL_TEXTURE_2D,tex[0]);glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,source);
                glUniform1i(scaleLocation,scale);glViewport(0,0,ow,oh);glDrawArrays(GL_TRIANGLES,0,3);
                glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,out);check("SR parity readback");
                for(int i=0;i<ow*oh;i++) {
                    require((out.get(i*4+3)&255)==255,"SR alpha");
                    for(int c=0;c<3;c++) {
                        int delta=Math.abs((out.get(i*4+c)&255)-Math.round(expected[i*3+c]*255f));
                        maxError=Math.max(maxError,delta);channels++;
                        require(delta<=1,"SR CPU/GPU parity exceeds one code value");
                    }
                }
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
                glDeleteTextures(2,tex,0);cases++;
            }
            check("SR parity complete");
        }
        return "MOTIONFG_SPATIAL_GPU: cases="+cases+" rgb_channels="+channels+" max_code_error="+maxError+" scope=offscreen-only";
    }
}
