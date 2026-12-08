package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import android.content.res.AssetManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;

/** Isolated temporal pixel-algorithm parity; host supplies metadata decision and motion. */
final class EngineTemporalSrGpuProbe {
    private static final String FRAGMENT =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "precision highp int;\n" +
            "uniform highp usampler2D lowImage,currentImage,historyImage,motionImage;\n" +
            "uniform int scale;\n" +
            "uniform float weight;\n" +
            "out vec4 color;\n" +
            "vec3 rgb(highp usampler2D image,ivec2 p){return uintBitsToFloat(texelFetch(image,p,0).rgb);}\n" +
            "vec3 prior(vec2 p){\n" +
            "    ivec2 a=ivec2(floor(p)),b=min(a+1,textureSize(historyImage,0)-1);\n" +
            "    vec2 f=p-vec2(a);\n" +
            "    return mix(mix(rgb(historyImage,a),rgb(historyImage,ivec2(b.x,a.y)),f.x),\n" +
            "               mix(rgb(historyImage,ivec2(a.x,b.y)),rgb(historyImage,b),f.x),f.y);\n" +
            "}\n" +
            "void main(){\n" +
            "    ivec2 p=ivec2(gl_FragCoord.xy),parent=p/scale;\n" +
            "    vec3 now=rgb(currentImage,p);\n" +
            "    color=vec4(now,1.0);\n" +
            "    if(weight<=0.0)return;\n" +
            "    vec3 candidate[16],mn=vec3(1e6),mx=vec3(-1e6);\n" +
            "    ivec2 limit=textureSize(currentImage,0)-1;\n" +
            "    for(int i=0;i<16;i++){\n" +
            "        if(i>=scale*scale)break;\n" +
            "        ivec2 q=parent*scale+ivec2(i%scale,i/scale);\n" +
            "        vec3 motion=rgb(motionImage,q);\n" +
            "        vec2 prev=vec2(q)+motion.xy;\n" +
            "        if(motion.z<0.75||length(motion.xy)>32.0||any(lessThan(prev,vec2(0)))||any(greaterThan(prev,vec2(limit))))return;\n" +
            "        vec3 v=rgb(currentImage,q),hist=prior(prev);\n" +
            "        if(any(greaterThan(abs(hist-v),vec3(0.08))))return;\n" +
            "        vec3 next=v+(hist-v)*weight*motion.z;\n" +
            "        candidate[i]=next;mn=min(mn,next);mx=max(mx,next);\n" +
            "    }\n" +
            "    vec3 target=rgb(lowImage,parent),lo=target,hi=target;\n" +
            "    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){\n" +
            "        vec3 v=rgb(lowImage,clamp(parent+ivec2(x,y),ivec2(0),textureSize(lowImage,0)-1));\n" +
            "        lo=min(lo,v);hi=max(hi,v);\n" +
            "    }\n" +
            "    vec3 left=lo-mx,right=hi-mn;\n" +
            "    for(int k=0;k<30;k++){\n" +
            "        vec3 mid=(left+right)*0.5,sum=vec3(0);\n" +
            "        for(int i=0;i<16;i++){\n" +
            "            if(i>=scale*scale)break;\n" +
            "            sum+=clamp(candidate[i]+mid,lo,hi);\n" +
            "        }\n" +
            "        bvec3 below=lessThan(sum,target*float(scale*scale));\n" +
            "        left=mix(left,mid,below);right=mix(mid,right,below);\n" +
            "    }\n" +
            "    ivec2 offset=p-parent*scale;\n" +
            "    vec3 projected=clamp(candidate[offset.y*scale+offset.x]+(left+right)*0.5,lo,hi);\n" +
            "    bvec3 extreme=bvec3(target.x==lo.x||target.x==hi.x,target.y==lo.y||target.y==hi.y,target.z==lo.z||target.z==hi.z);\n" +
            "    color=vec4(mix(projected,target,extreme),1.0);\n" +
            "}\n";
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void check(String op){GlContext.checkGlError(glGetError(),op);}
    private static void upload(int texture,int unit,int w,int h,float[] values){
        IntBuffer packed=ByteBuffer.allocateDirect(w*h*16).order(ByteOrder.nativeOrder()).asIntBuffer();
        for(int i=0;i<w*h;i++){
            for(int c=0;c<3;c++)packed.put(Float.floatToRawIntBits(values[i*3+c]));
            packed.put(0);
        }
        packed.flip();
        glActiveTexture(GL_TEXTURE0+unit);glBindTexture(GL_TEXTURE_2D,texture);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA_INTEGER,GL_UNSIGNED_INT,packed);
    }
    static String run(AssetManager assets) throws Exception {
        int cases=0,channels=0,maxError=0,rejected=0,mixed=0;
        int estimatedCases=0,estimatedChannels=0,estimatedError=0,estimatedTrusted=0,estimatedMoving=0,estimatedAccepted=0;
        int estimatedFlatFallbacks=0;
        try(GlContext context=new GlContext(GlContext.SDR,false)){
            int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"Temporal SR vertex");
            int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,FRAGMENT,"Temporal SR reference");
            int program=glCreateProgram();glAttachShader(program,vertex);glAttachShader(program,fragment);glLinkProgram(program);
            int[] linked=new int[1];glGetProgramiv(program,GL_LINK_STATUS,linked,0);
            require(linked[0]!=0,"Temporal SR link: "+glGetProgramInfoLog(program));
            glUseProgram(program);
            String[] names={"lowImage","currentImage","historyImage","motionImage"};
            for(int i=0;i<4;i++)glUniform1i(glGetUniformLocation(program,names[i]),i);
            int scaleLoc=glGetUniformLocation(program,"scale"),weightLoc=glGetUniformLocation(program,"weight");
            glDisable(GL_DITHER);glDisable(GL_BLEND);glDisable(GL_SCISSOR_TEST);
            int[] fbo=new int[1],tex=new int[5];glGenFramebuffers(1,fbo,0);glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
            glPixelStorei(GL_PACK_ALIGNMENT,1);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            for(int geometry=0;geometry<2;geometry++)for(int scale=2;scale<=4;scale++){
                int w=geometry==0?7:16,h=geometry==0?5:12;
                int ow=w*scale,oh=h*scale,n=ow*oh;
                EngineSpatialSrReference spatial=new EngineSpatialSrReference(w,h,scale);
                float[] oldLow=new float[w*h*3],low=new float[oldLow.length];
                float[] previous=new float[n*3],current=new float[n*3],expected=new float[n*3];
                float[] dx=new float[n],dy=new float[n],confidence=new float[n],motion=new float[n*3];
                ByteBuffer output=ByteBuffer.allocateDirect(n*4);
                for(int i=0;i<oldLow.length;i++)oldLow[i]=geometry==0?0.2f+(i%17)*0.02f:
                        0.2f+0.6f*((i/3*73L+(long)(i/3)*(i/3)*19L)%251)/250f;
                spatial.reconstruct(oldLow,previous);
                glGenTextures(5,tex,0);
                for(int i=0;i<5;i++){
                    glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,tex[i]);
                    glTexStorage2D(GL_TEXTURE_2D,1,i==4?GL_RGBA8:GL_RGBA32UI,i==0?w:ow,i==0?h:oh);
                    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
                }
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[4],0);
                require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Temporal SR target");
                glViewport(0,0,ow,oh);glUniform1i(scaleLoc,scale);
                upload(tex[2],2,ow,oh,previous);
                for(int mode=geometry==0?0:5;mode<(geometry==0?5:8);mode++){
                    if(mode==7){
                        Arrays.fill(oldLow,0.5f);spatial.reconstruct(oldLow,previous);
                        upload(tex[2],2,ow,oh,previous);
                    }
                    System.arraycopy(oldLow,0,low,0,low.length);
                    Arrays.fill(dx,mode==1?0.125f:0f);Arrays.fill(dy,0f);
                    Arrays.fill(confidence,mode==2||mode>=5?0f:1f);
                    if(mode==3)Arrays.fill(low,0.95f);
                    float estimatedPeak=0;
                    if(mode>=5){
                        if(mode==6)for(int i=0;i<w*h;i++)
                            System.arraycopy(oldLow,3*(i/w*w+Math.max(0,i%w-1)),low,3*i,3);
                        byte[] a=new byte[w*h],b=new byte[w*h];
                        for(int i=0;i<w*h;i++){
                            // These fixtures are achromatic; use the bridge's luma coefficients.
                            a[i]=(byte)Math.round(255f*(0.2126f*oldLow[3*i]+0.7152f*oldLow[3*i+1]+0.0722f*oldLow[3*i+2]));
                            b[i]=(byte)Math.round(255f*(0.2126f*low[3*i]+0.7152f*low[3*i+1]+0.0722f*low[3*i+2]));
                        }
                        ReferenceMotionSolver.FlowField back=ReferenceMotionSolver.solve(b,a,w,h,w,4,2,4);
                        ReferenceMotionSolver.FlowField forward=ReferenceMotionSolver.solve(a,b,w,h,w,4,2,4);
                        estimatedPeak=EngineTemporalSrMotionBridge.expand(back,forward,w,h,scale,dx,dy,confidence);
                        int trusted=0,moving=0;
                        for(int i=0;i<n;i++)if(confidence[i]>=0.75f){
                            trusted++;if(Math.hypot(dx[i],dy[i])>=0.5f*scale)moving++;
                        }
                        if(mode==5)require(trusted>0,"Estimated static correspondence absent");
                        if(mode==6)require(moving>0,"Estimated moving correspondence absent");
                        if(mode==7)require(trusted==0,"Ambiguous flat motion trusted");
                        estimatedTrusted+=trusted;estimatedMoving+=moving;
                    }
                    spatial.reconstruct(low,current);
                    EngineTemporalSrReference reference=new EngineTemporalSrReference(w,h,scale);
                    float[] zero=new float[n];
                    reference.reconstruct(oldLow,zero,zero,confidence,expected,1,0,0,1_000_000_000L,0,0);
                    long session=mode==4?2:1;
                    float peak=mode>=5?estimatedPeak:mode==1?0.125f:0f;
                    reference.reconstruct(low,dx,dy,confidence,expected,session,0,0,1_016_000_000L,peak,0);
                    EngineTemporalHistoryPolicy gate=new EngineTemporalHistoryPolicy();
                    gate.evaluate(1,ow,oh,0,0,1_000_000_000L,0,0);
                    float weight=gate.evaluate(session,ow,oh,0,0,1_016_000_000L,peak,0).maxHistoryWeight();
                    if(mode>=5){
                        estimatedAccepted+=reference.acceptedBlocks();
                        if(mode==7){require(reference.acceptedBlocks()==0&&Arrays.equals(expected,current),"Estimated flat fallback");estimatedFlatFallbacks++;}
                        if(mode==5)require(reference.acceptedBlocks()>0,"Estimated static history not used");
                    }else if(mode>=2){
                        require(reference.acceptedBlocks()==0&&Arrays.equals(expected,current),"Temporal fallback fixture");
                        rejected++;
                    }else if(mode==1){
                        require(reference.acceptedBlocks()>0&&reference.acceptedBlocks()<w*h,"Temporal mixed fixture");
                        mixed++;
                    }else require(reference.acceptedBlocks()==w*h,"Temporal stable fixture");
                    for(int i=0;i<n;i++){motion[3*i]=dx[i];motion[3*i+1]=dy[i];motion[3*i+2]=confidence[i];}
                    upload(tex[0],0,w,h,low);upload(tex[1],1,ow,oh,current);upload(tex[3],3,ow,oh,motion);
                    glUniform1f(weightLoc,weight);glDrawArrays(GL_TRIANGLES,0,3);
                    output.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,output);check("Temporal SR parity");
                    for(int i=0;i<n;i++){
                        require((output.get(i*4+3)&255)==255,"Temporal alpha");
                        for(int c=0;c<3;c++){
                            int error=Math.abs((output.get(i*4+c)&255)-Math.round(expected[i*3+c]*255f));
                            require(error<=1,"Temporal CPU/GPU parity");
                            if(mode>=5){estimatedError=Math.max(estimatedError,error);estimatedChannels++;}
                            else{maxError=Math.max(maxError,error);channels++;}
                        }
                    }
                    if(mode>=5)estimatedCases++;else cases++;
                }
                for(int i=0;i<4;i++){glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,0);}
                glActiveTexture(GL_TEXTURE0);
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
                glDeleteTextures(5,tex,0);
            }
            check("Temporal SR complete");
        }
        return "MOTIONFG_TEMPORAL_GPU: cases="+cases+" rgb_channels="+channels+" max_code_error="+maxError
                +" cpu_rejected_cases="+rejected+" cpu_mixed_cases="+mixed+" scope=offscreen-only\n"
                +"MOTIONFG_ESTIMATED_TEMPORAL_GPU: cases="+estimatedCases+" rgb_channels="+estimatedChannels
                +" max_code_error="+estimatedError+" cpu_trusted_samples="+estimatedTrusted+" cpu_moving_samples="+estimatedMoving
                +" cpu_accepted_blocks="+estimatedAccepted+" cpu_flat_fallbacks="+estimatedFlatFallbacks+" scope=offscreen-only";
    }
}
