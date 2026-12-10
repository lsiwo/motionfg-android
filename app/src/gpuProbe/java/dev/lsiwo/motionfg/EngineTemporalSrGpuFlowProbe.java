package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;
import android.content.res.AssetManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;

/** Existing GLES flow/consistency -> GPU motion adapter -> temporal reference.
 * Only final diagnostic readbacks occur, after both GPU consumers are submitted.
 * Compares CPU spatial initialization with a fully GPU-generated spatial path.
 */
final class EngineTemporalSrGpuFlowProbe {
    private static final String MOTION_FIELDS =
            "uniform highp sampler2D reverseFlow,reverseMask;\n" +
            "uniform int tileSize,encoding;\n" +
            "uniform float flowRange;\n" +
            "uniform ivec2 sourceSize;\n" +
            "vec3 motionAt(ivec2 p){\n" +
            "    ivec2 tile=p/scale/tileSize;\n" +
            "    ivec2 grid=(sourceSize+tileSize-1)/tileSize;\n" +
            "    if(any(notEqual(grid,textureSize(reverseFlow,0)))||any(notEqual(grid,textureSize(reverseMask,0))))return vec3(0.0);\n" +
            "    if(any(greaterThanEqual(tile,grid)))return vec3(0.0);\n" +
            "    vec4 f=texelFetch(reverseFlow,tile,0),m=texelFetch(reverseMask,tile,0);\n" +
            "    vec2 v=encoding==0?f.rg:((f.rg*255.0-128.0)/127.0)*max(flowRange,1.0);\n" +
            "    float confidence=min(f.b,m.r);\n" +
            "    if(any(isnan(v))||any(isinf(v))||!(confidence>=0.75&&confidence<=1.0)\n" +
            "       ||!(f.a>=0.0&&f.a<=0.08)||!(m.g<0.5))return vec3(0.0);\n" +
            "    vec2 hr=v*float(scale),endpoint=vec2(p)+hr;\n" +
            "    if(length(hr)>32.0||any(lessThan(endpoint,vec2(0)))||any(greaterThan(endpoint,vec2(sourceSize*scale-1))))return vec3(0.0);\n" +
            "    return vec3(hr,confidence);\n" +
            "}\n";
    private static final String ADAPTER =
            "#version 300 es\nprecision highp float;\nprecision highp int;\nuniform int scale;\n"
            + "out highp uvec4 motion;\n" + MOTION_FIELDS
            + "void main(){motion=uvec4(floatBitsToUint(motionAt(ivec2(gl_FragCoord.xy))),0u);}\n";

    // Both paths share the identical decode/reliability/bounds function.
    // The fused consumer never declares or samples an HR motion texture.
    private static String fusedFragment() {
        String source=EngineTemporalSrGpuProbe.FRAGMENT;
        if(!source.contains("historyImage,motionImage;")||!source.contains("rgb(motionImage,q)")||!source.contains("void main(){"))
            throw new IllegalStateException("Temporal shader composition changed");
        return source.replace("historyImage,motionImage;","historyImage;")
                .replace("void main(){",MOTION_FIELDS+"void main(){")
                .replace("rgb(motionImage,q)","motionAt(q)");
    }
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void check(String op){GlContext.checkGlError(glGetError(),op);}
    private static int link(int vertex,String source,String label){
        int frag=GlProgram.compile(GL_FRAGMENT_SHADER,source,label),program=glCreateProgram();
        glAttachShader(program,vertex);glAttachShader(program,frag);glLinkProgram(program);
        int[] status=new int[1];glGetProgramiv(program,GL_LINK_STATUS,status,0);
        require(status[0]!=0,label+": "+glGetProgramInfoLog(program));
        glDetachShader(program,frag);glDeleteShader(frag);return program;
    }
    private static void bind(int unit,int texture){
        glActiveTexture(GL_TEXTURE0+unit);glBindTexture(GL_TEXTURE_2D,texture);
    }
    private static void alloc(int texture,int format,int w,int h){
        bind(0,texture);glTexStorage2D(GL_TEXTURE_2D,1,format,w,h);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    }
    private static void uploadColor(int texture,int w,int h,float[] values){
        ByteBuffer data=ByteBuffer.allocateDirect(w*h*4);
        for(int i=0;i<w*h;i++){
            for(int c=0;c<3;c++)data.put((byte)Math.round(values[3*i+c]*255f));
            data.put((byte)255);
        }
        data.flip();bind(0,texture);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,data);
    }
    private static void target(int fbo,int tex,int w,int h){
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
        require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Temporal GPU flow target");
        glViewport(0,0,w,h);
    }
    private static void spatialPass(int fbo,int target,int w,int h,int program,
            int source,int initial,int shift,int scale) {
        target(fbo,target,w,h);glUseProgram(program);
        bind(0,source);bind(1,initial);bind(2,shift);
        glUniform1i(glGetUniformLocation(program,"image"),0);
        glUniform1i(glGetUniformLocation(program,"initialImage"),1);
        glUniform1i(glGetUniformLocation(program,"blockShift"),2);
        glUniform1i(glGetUniformLocation(program,"scale"),scale);
        glDrawArrays(GL_TRIANGLES,0,3);check("Integrated spatial pass");
    }
    private static void spatial(int fbo,int source,int output,int initial,int shift,
            int w,int h,int scale,int initialProgram,int blockProgram,int resolveProgram) {
        int ow=w*scale,oh=h*scale;
        spatialPass(fbo,initial,ow,oh,initialProgram,source,0,0,scale);
        spatialPass(fbo,shift,w,h,blockProgram,source,initial,0,scale);
        spatialPass(fbo,output,ow,oh,resolveProgram,source,initial,shift,scale);
    }
    private static void compactSpatial(int fbo,int source,int output,int shift,
            int w,int h,int scale,int blockProgram,int resolveProgram) {
        spatialPass(fbo,shift,w,h,blockProgram,source,0,0,scale);
        spatialPass(fbo,output,w*scale,h*scale,resolveProgram,source,0,shift,scale);
    }

    /** Matched exact-output spatial stage, not whole-pipeline timing.
     * Alternate dispatch order, fence outside each sample, no allocation/readback timed.
     * All comparator storage still exists in this isolated diagnostic.
     */
    private static String spatialCosts(GlContext context,int fbo,int[] tex,int w,int h,int scale,
            int initialProgram,int blockProgram,int resolveProgram,int compactBlock,int compactResolve)
            throws Exception {
        long[][] submit=new long[2][3],observed=new long[2][3];
        int ow=w*scale,oh=h*scale,n=ow*oh;
        spatial(fbo,tex[0],tex[10],tex[7],tex[8],w,h,scale,initialProgram,blockProgram,resolveProgram);
        compactSpatial(fbo,tex[0],tex[11],tex[8],w,h,scale,compactBlock,compactResolve);
        EngineFullGpuProbe.completed(context);
        for(int trial=0;trial<3;trial++)for(int step=0;step<2;step++){
            int mode=(step+trial+scale)%2;
            EngineFullGpuProbe.completed(context);
            long start=System.nanoTime();
            if(mode==0)spatial(fbo,tex[0],tex[10],tex[7],tex[8],w,h,scale,initialProgram,blockProgram,resolveProgram);
            else compactSpatial(fbo,tex[0],tex[11],tex[8],w,h,scale,compactBlock,compactResolve);
            long sent=System.nanoTime(),done=EngineFullGpuProbe.completed(context);
            submit[mode][trial]=sent-start;observed[mode][trial]=done-start;
            require(submit[mode][trial]>0&&observed[mode][trial]>=submit[mode][trial],"Invalid exact spatial timing");
        }
        IntBuffer cached=ByteBuffer.allocateDirect(n*16).order(ByteOrder.nativeOrder()).asIntBuffer();
        IntBuffer compact=ByteBuffer.allocateDirect(n*16).order(ByteOrder.nativeOrder()).asIntBuffer();
        target(fbo,tex[10],ow,oh);glReadPixels(0,0,ow,oh,GL_RGBA_INTEGER,GL_UNSIGNED_INT,cached);
        target(fbo,tex[11],ow,oh);glReadPixels(0,0,ow,oh,GL_RGBA_INTEGER,GL_UNSIGNED_INT,compact);check("Exact spatial cost parity");
        int error=0;
        for(int i=0;i<n;i++)for(int c=0;c<3;c++){
            float a=Float.intBitsToFloat(cached.get(4*i+c)),b=Float.intBitsToFloat(compact.get(4*i+c));
            require(Float.isFinite(a)&&Float.isFinite(b)&&a>=0&&a<=1&&b>=0&&b<=1
                    &&Math.abs(a-b)<=0.000002f,"Compact spatial FP32 parity");
            error=Math.max(error,Math.abs(Math.round(a*255)-Math.round(b*255)));
        }
        require(error<=1,"Compact spatial RGB8 parity");
        StringBuilder rows=new StringBuilder();
        for(int mode=0;mode<2;mode++){
            rows.append("MOTIONFG_EXACT_SPATIAL_COST: scale=").append(scale)
                    .append(" mode=").append(mode==0?"cached":"compact")
                    .append(" samples=3 max_code_error=").append(error)
                    .append(" submit_ns=").append(submit[mode][0]).append(':').append(submit[mode][1]).append(':').append(submit[mode][2])
                    .append(" observed_ns=").append(observed[mode][0]).append(':').append(observed[mode][1]).append(':').append(observed[mode][2])
                    .append(" scope=offscreen-only\n");
        }
        return rows.toString();
    }

    private static void temporalPass(int fbo,int target,int w,int h,int program,
            int low,int current,int previous,int motion,int scale,float weight) {
        target(fbo,target,w,h);glUseProgram(program);
        bind(0,low);bind(1,current);bind(2,previous);bind(3,motion);
        glUniform1i(glGetUniformLocation(program,"lowImage"),0);
        glUniform1i(glGetUniformLocation(program,"currentImage"),1);
        glUniform1i(glGetUniformLocation(program,"historyImage"),2);
        glUniform1i(glGetUniformLocation(program,"motionImage"),3);
        glUniform1i(glGetUniformLocation(program,"scale"),scale);
        glUniform1f(glGetUniformLocation(program,"weight"),weight);
        glDrawArrays(GL_TRIANGLES,0,3);check("Rolling temporal pass");
    }

    /** Four genuine frames, three adjacent pairs. Retained and rebuilt spatial
     * images occupy distinct targets. Neither consumes its own temporal output.
     * Raw GL state is invalidated before every existing flow-owner dispatch.
     */
    private static int[] rollingSequence(int fbo,int[] tex,int w,int h,int scale,int range,
            int initialProgram,int blockProgram,int resolveProgram,int compactBlock,int compactResolve,int packLow,int adapter,int temporal,int fused,
            EngineGpuFrameMemoryPlan plan,EngineGpuBidirectionalFlow pair,EngineGpuConsistency consistency,
            GlTextureState ts,GlFramebufferState fs,GlProgramState ps) {
        int ow=w*scale,oh=h*scale,n=ow*oh;
        int retainedBuilds=0,rebuilds=0,comparisons=0,pairs=0,maxError=0;
        ByteBuffer retained=ByteBuffer.allocateDirect(n*4),rebuilt=ByteBuffer.allocateDirect(n*4);
        float[] low=new float[w*h*3];
        EngineSpatialHistorySlots slots=new EngineSpatialHistorySlots();
        float peak=(float)Math.hypot(range*scale,range*scale);
        for(int frame=0;frame<4;frame++){
            EngineSpatialHistorySlots.Ticket ticket=slots.begin(1,1,frame+1,true,ow,oh,0,0,
                    1_000_000_000L+16_000_000L*frame,peak,0);
            int current=ticket.writeSlot,previous=ticket.historySlot;
            require(current==frame%2&&previous==(frame==0?-1:1-current),"Rolling ownership");
            for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                int k=y*w+Math.max(0,x-frame);
                for(int c=0;c<3;c++)
                    low[(y*w+x)*3+c]=(32+(int)((k*73L+k*(long)k*19L+c*31L)%192))/255f;
            }
            uploadColor(tex[current],w,h,low);
            compactSpatial(fbo,tex[current],tex[3+current],tex[8],w,h,scale,compactBlock,compactResolve);
            retainedBuilds++;
            float weight=ticket.maxHistoryWeight;
            if(frame==0){require(weight==0,"First rolling frame must reset");slots.commit(ticket);continue;}
            require(weight>0,"Adjacent rolling frame must be eligible");
            ts.invalidateAll();fs.invalidateAll();ps.invalidateAll();
            pair.buildFromColor(tex[previous],tex[current],4,4,2,range);
            consistency.build(pair.forwardFlowTextures(),pair.backwardFlowTextures(),
                    pair.forwardFlowEncoding(),pair.backwardFlowEncoding(),range,1.5f,0.04f,0.22f);
            target(fbo,tex[2],w,h);glUseProgram(packLow);bind(0,tex[current]);
            glUniform1i(glGetUniformLocation(packLow,"image"),0);glDrawArrays(GL_TRIANGLES,0,3);
            check("Rolling low observation");
            // Retained candidate: consume coarse GPU flow/mask directly, before
            // the diagnostic comparator even materializes HR motion.
            target(fbo,tex[9],ow,oh);glUseProgram(fused);
            bind(0,tex[2]);bind(1,tex[3+current]);bind(2,tex[3+previous]);
            bind(3,pair.backwardFlowTextures()[0]);bind(4,consistency.reverseTextureAt(0));
            glUniform1i(glGetUniformLocation(fused,"lowImage"),0);
            glUniform1i(glGetUniformLocation(fused,"currentImage"),1);
            glUniform1i(glGetUniformLocation(fused,"historyImage"),2);
            glUniform1i(glGetUniformLocation(fused,"reverseFlow"),3);
            glUniform1i(glGetUniformLocation(fused,"reverseMask"),4);
            glUniform1i(glGetUniformLocation(fused,"scale"),scale);
            glUniform1i(glGetUniformLocation(fused,"tileSize"),plan.tileSize);
            glUniform1i(glGetUniformLocation(fused,"encoding"),pair.backwardFlowEncoding());
            glUniform1f(glGetUniformLocation(fused,"flowRange"),range);
            glUniform2i(glGetUniformLocation(fused,"sourceSize"),w,h);
            glUniform1f(glGetUniformLocation(fused,"weight"),weight);
            glDrawArrays(GL_TRIANGLES,0,3);check("Fused rolling temporal pass");
            // HR motion belongs only to the independently rebuilt comparator.
            target(fbo,tex[5],ow,oh);glUseProgram(adapter);
            bind(0,pair.backwardFlowTextures()[0]);bind(1,consistency.reverseTextureAt(0));
            glUniform1i(glGetUniformLocation(adapter,"reverseFlow"),0);
            glUniform1i(glGetUniformLocation(adapter,"reverseMask"),1);
            glUniform1i(glGetUniformLocation(adapter,"scale"),scale);
            glUniform1i(glGetUniformLocation(adapter,"tileSize"),plan.tileSize);
            glUniform1i(glGetUniformLocation(adapter,"encoding"),pair.backwardFlowEncoding());
            glUniform1f(glGetUniformLocation(adapter,"flowRange"),range);
            glUniform2i(glGetUniformLocation(adapter,"sourceSize"),w,h);glDrawArrays(GL_TRIANGLES,0,3);
            check("Rolling motion adapter");
            // Independent, fresh spatial reconstruction of both genuine inputs.
            spatial(fbo,tex[previous],tex[10],tex[7],tex[8],w,h,scale,initialProgram,blockProgram,resolveProgram);
            rebuilds++;
            spatial(fbo,tex[current],tex[11],tex[7],tex[8],w,h,scale,initialProgram,blockProgram,resolveProgram);
            rebuilds++;
            temporalPass(fbo,tex[6],ow,oh,temporal,tex[2],tex[11],tex[10],tex[5],scale,weight);
            // Neither comparator rewrites the two retained spatial textures.
            rebuilt.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,rebuilt);
            target(fbo,tex[9],ow,oh);retained.clear();
            glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,retained);check("Rolling pair parity readback");
            for(int i=0;i<n;i++){
                require((retained.get(4*i+3)&255)==255&&(rebuilt.get(4*i+3)&255)==255,"Rolling alpha");
                for(int c=0;c<3;c++){
                    int error=Math.abs((retained.get(4*i+c)&255)-(rebuilt.get(4*i+c)&255));
                    require(error<=1,"Compact rolling GPU history mismatch");
                    maxError=Math.max(maxError,error);
                    comparisons++;
                }
            }
            slots.commit(ticket);pairs++;
        }
        slots.reset();
        require(retainedBuilds==4&&rebuilds==6&&pairs==3,"Rolling count");
        return new int[]{pairs,comparisons,retainedBuilds,rebuilds,maxError};
    }
    static String run(AssetManager assets) throws Exception {
        final int w=32,h=24,range=4;
        int cases=0,channels=0,maxError=0,staticTrusted=0,movingTrusted=0,flatFallbacks=0;
        int encodedCases=0,floatCases=0;
        int integratedChannels=0,integratedError=0,integratedVsHybrid=0;
        int rollingPairs=0,rollingChannels=0,rollingBuilds=0,fullBuilds=0,rollingError=0;
        StringBuilder costRows=new StringBuilder();
        try(GlContext context=new GlContext(GlContext.SDR,false)){
            int[] cap=new int[1];glGetIntegerv(GL_MAX_TEXTURE_SIZE,cap,0);int maxTexture=cap[0];
            glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS,cap,0);
            GlTextureState ts=new GlTextureState(cap[0]);GlFramebufferState fs=new GlFramebufferState();
            GlProgramState ps=new GlProgramState();GlUniformState.Counters counters=new GlUniformState.Counters();
            int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"Temporal flow vertex");
            String color=GlProgram.load(assets,"color.glsl");
            GlProgram luma=new GlProgram(assets,vertex,color,"luma.frag",ts,ps,counters);
            GlProgram pyramid=new GlProgram(assets,vertex,color,"engine_pyramid.frag",ts,ps,counters);
            GlProgram flow=new GlProgram(assets,vertex,color,"engine_flow.frag",ts,ps,counters);
            GlProgram masks=new GlProgram(assets,vertex,color,"engine_consistency.frag",ts,ps,counters);
            int adapter=link(vertex,ADAPTER,"Temporal GPU reverse flow adapter");
            int temporal=link(vertex,EngineTemporalSrGpuProbe.FRAGMENT,"Temporal GPU flow consumer");
            int fused=link(vertex,fusedFragment(),"Fused temporal flow consumer");
            int initialProgram=link(vertex,EngineSpatialSrGpuProbe.initialFragment(),"Integrated spatial initial");
            int blockProgram=link(vertex,EngineSpatialSrGpuProbe.blockFragment(),"Integrated spatial block");
            int resolveProgram=link(vertex,EngineSpatialSrGpuProbe.exactResolveFragment(),"Integrated exact spatial resolve");
            int compactBlock=link(vertex,EngineSpatialSrGpuProbe.withoutInitialCache(EngineSpatialSrGpuProbe.blockFragment()),"Compact spatial block");
            int compactResolve=link(vertex,EngineSpatialSrGpuProbe.withoutInitialCache(EngineSpatialSrGpuProbe.exactResolveFragment()),"Compact exact spatial resolve");
            int packLow=link(vertex,"#version 300 es\nprecision highp float;\nprecision highp int;\nuniform highp sampler2D image;\nout highp uvec4 color;\nvoid main(){color=uvec4(floatBitsToUint(texelFetch(image,ivec2(gl_FragCoord.xy),0).rgb),0u);}",
                    "Integrated low observation");
            final long textureBudget=4L*1024*1024;
            EngineGpuFrameMemoryPlan plan=EngineGpuFrameMemoryPlan.create(w,h,1,8,maxTexture,w*h,textureBudget);
            EngineSrGpuMemoryPlan[] srPlans=new EngineSrGpuMemoryPlan[3];
            for(int scale=2;scale<=4;scale++)
                srPlans[scale-2]=EngineSrGpuMemoryPlan.create(plan,scale,maxTexture,32L*24*16,textureBudget,true);
            try(EngineGpuLumaPair l=new EngineGpuLumaPair(luma,ts,fs,maxTexture,false);
                EngineGpuPyramid pa=new EngineGpuPyramid(pyramid,ts,fs,maxTexture);
                EngineGpuPyramid pb=new EngineGpuPyramid(pyramid,ts,fs,maxTexture);
                EngineGpuFlow fw=new EngineGpuFlow(flow,ts,fs,maxTexture);
                EngineGpuFlow bw=new EngineGpuFlow(flow,ts,fs,maxTexture);
                EngineGpuConsistency consistency=new EngineGpuConsistency(masks,ts,fs,maxTexture)){
                l.configure(plan);pa.configure(plan.pyramidPlan);pb.configure(plan.pyramidPlan);
                fw.configure(plan.flowPlan);bw.configure(plan.flowPlan);consistency.configure(plan.consistencyPlan);
                // Borrow the owner graph for this context; resources remain owned by the try block.
                EngineGpuBidirectionalFlow pair=new EngineGpuBidirectionalFlow(plan,l,pa,pb,fw,bw,null);
                glDisable(GL_DITHER);glDisable(GL_BLEND);glDisable(GL_SCISSOR_TEST);
                glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
                glPixelStorei(GL_PACK_ALIGNMENT,1);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
                int[] fbo=new int[1];glGenFramebuffers(1,fbo,0);
                int[] tex=new int[12];
                for(int scale=2;scale<=4;scale++){
                    EngineSrGpuMemoryPlan srPlan=srPlans[scale-2];
                    int ow=srPlan.outputWidth,oh=srPlan.outputHeight,n=ow*oh;
                    // Independent inventory of this diagnostic's twelve textures.
                    require(srPlan.workingBytes+srPlan.comparatorBytes==
                            40L*w*h+104L*ow*oh,"SR memory inventory drift");
                    glGenTextures(tex.length,tex,0);
                    alloc(tex[0],GL_RGBA8,w,h);alloc(tex[1],GL_RGBA8,w,h);alloc(tex[2],GL_RGBA32UI,w,h);
                    for(int i=3;i<7;i++)alloc(tex[i],i==6?GL_RGBA8:GL_RGBA32UI,ow,oh);
                    alloc(tex[7],GL_RGBA32UI,ow,oh);
                    alloc(tex[8],GL_RGBA32UI,w,h);
                    alloc(tex[9],GL_RGBA8,ow,oh);
                    alloc(tex[10],GL_RGBA32UI,ow,oh);alloc(tex[11],GL_RGBA32UI,ow,oh);
                    EngineSpatialSrReference spatial=new EngineSpatialSrReference(w,h,scale);
                    float[] oldLow=new float[w*h*3],low=new float[oldLow.length];
                    float[] oldHigh=new float[n*3],high=new float[n*3],expected=new float[n*3];
                    float[] dx=new float[n],dy=new float[n],confidence=new float[n],zero=new float[n];
                    ByteBuffer result=ByteBuffer.allocateDirect(n*4),integrated=ByteBuffer.allocateDirect(n*4);
                    IntBuffer motion=ByteBuffer.allocateDirect(n*16).order(ByteOrder.nativeOrder()).asIntBuffer();
                    for(int mode=0;mode<(scale==2?4:3);mode++){
                        for(int i=0;i<w*h;i++){
                            int v=mode==2?128:mode==3?96+(int)((i*73L+i*(long)i*19L)%64):32+(int)((i*73L+i*(long)i*19L)%192);
                            for(int c=0;c<3;c++)oldLow[3*i+c]=v/255f;
                        }
                        for(int i=0;i<w*h;i++)System.arraycopy(oldLow,3*(i/w*w+Math.max(0,i%w-(mode==1||mode==3?1:0))),low,3*i,3);
                        uploadColor(tex[0],w,h,oldLow);uploadColor(tex[1],w,h,low);
                        spatial.reconstruct(oldLow,oldHigh);spatial.reconstruct(low,high);
                        EngineTemporalSrGpuProbe.upload(tex[2],0,w,h,low);
                        EngineTemporalSrGpuProbe.upload(tex[3],1,ow,oh,high);
                        EngineTemporalSrGpuProbe.upload(tex[4],2,ow,oh,oldHigh);
                        // Raw diagnostic GL calls invalidate caches before the real producers.
                        ts.invalidateAll();fs.invalidateAll();ps.invalidateAll();
                        pair.buildFromColor(tex[0],tex[1],4,4,2,range);
                        consistency.build(pair.forwardFlowTextures(),pair.backwardFlowTextures(),
                                pair.forwardFlowEncoding(),pair.backwardFlowEncoding(),range,1.5f,0.04f,0.22f);
                        target(fbo[0],tex[5],ow,oh);
                        glUseProgram(adapter);bind(0,pair.backwardFlowTextures()[0]);bind(1,consistency.reverseTextureAt(0));
                        glUniform1i(glGetUniformLocation(adapter,"reverseFlow"),0);
                        glUniform1i(glGetUniformLocation(adapter,"reverseMask"),1);
                        glUniform1i(glGetUniformLocation(adapter,"scale"),scale);
                        glUniform1i(glGetUniformLocation(adapter,"tileSize"),plan.tileSize);
                        glUniform1i(glGetUniformLocation(adapter,"encoding"),pair.backwardFlowEncoding());
                        glUniform1f(glGetUniformLocation(adapter,"flowRange"),range);
                        glUniform2i(glGetUniformLocation(adapter,"sourceSize"),w,h);glDrawArrays(GL_TRIANGLES,0,3);
                        check("Temporal GPU flow adapter");
                        // Conservative bound known before the GPU dispatch; same policy on CPU.
                        float peak=(float)Math.hypot(range*scale,range*scale);
                        EngineTemporalHistoryPolicy gate=new EngineTemporalHistoryPolicy();
                        gate.evaluate(1,ow,oh,0,0,1_000_000_000L,0,0);
                        float weight=gate.evaluate(1,ow,oh,0,0,1_016_000_000L,peak,0).maxHistoryWeight();
                        target(fbo[0],tex[6],ow,oh);glUseProgram(temporal);
                        for(int i=0;i<4;i++)bind(i,tex[i+2]);
                        String[] names={"lowImage","currentImage","historyImage","motionImage"};
                        for(int i=0;i<4;i++)glUniform1i(glGetUniformLocation(temporal,names[i]),i);
                        glUniform1i(glGetUniformLocation(temporal,"scale"),scale);
                        glUniform1f(glGetUniformLocation(temporal,"weight"),weight);glDrawArrays(GL_TRIANGLES,0,3);
                        check("Temporal GPU flow consumer");
                        // Keep hybrid output intact. Produce both exact spatial inputs from
                        // the original color textures; share scratch only in ordered GL work.
                        spatial(fbo[0],tex[0],tex[4],tex[7],tex[8],w,h,scale,initialProgram,blockProgram,resolveProgram);
                        spatial(fbo[0],tex[1],tex[3],tex[7],tex[8],w,h,scale,initialProgram,blockProgram,resolveProgram);
                        target(fbo[0],tex[2],w,h);glUseProgram(packLow);bind(0,tex[1]);
                        glUniform1i(glGetUniformLocation(packLow,"image"),0);glDrawArrays(GL_TRIANGLES,0,3);
                        check("Integrated low observation");
                        target(fbo[0],tex[9],ow,oh);glUseProgram(temporal);
                        for(int i=0;i<4;i++)bind(i,tex[i+2]);
                        glUniform1i(glGetUniformLocation(temporal,"scale"),scale);
                        glUniform1f(glGetUniformLocation(temporal,"weight"),weight);glDrawArrays(GL_TRIANGLES,0,3);
                        check("Integrated GPU temporal output");
                        // Both consumers are submitted before the first diagnostic readback.
                        integrated.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,integrated);
                        target(fbo[0],tex[6],ow,oh);
                        result.clear();glReadPixels(0,0,ow,oh,GL_RGBA,GL_UNSIGNED_BYTE,result);
                        target(fbo[0],tex[5],ow,oh);motion.clear();
                        glReadPixels(0,0,ow,oh,GL_RGBA_INTEGER,GL_UNSIGNED_INT,motion);check("Temporal flow evidence");
                        int trusted=0,moving=0;
                        for(int i=0;i<n;i++){
                            dx[i]=Float.intBitsToFloat(motion.get(4*i));dy[i]=Float.intBitsToFloat(motion.get(4*i+1));
                            confidence[i]=Float.intBitsToFloat(motion.get(4*i+2));
                            require(Float.isFinite(dx[i])&&Float.isFinite(dy[i])&&Float.isFinite(confidence[i])
                                    &&confidence[i]>=0&&confidence[i]<=1,"Temporal flow finite");
                            if(confidence[i]>0){
                                require(confidence[i]>=.75f&&Math.hypot(dx[i],dy[i])<=32.00001
                                        &&i%ow+dx[i]>=0&&i%ow+dx[i]<=ow-1&&i/ow+dy[i]>=0&&i/ow+dy[i]<=oh-1,"Temporal flow bounds");
                                trusted++;if(Math.hypot(dx[i],dy[i])>=.5f*scale)moving++;
                            }else require(dx[i]==0&&dy[i]==0,"Rejected flow not neutral");
                        }
                        if(scale==2){
                            costRows.append(EngineProductionSrBorrowedFlowProbe.run(assets,vertex,color,w,h,tex[0],tex[1],
                                    pair.backwardFlowTextures()[0],consistency.reverseTextureAt(0),
                                    pair.backwardFlowEncoding(),plan.tileSize,range,dx,dy,confidence,mode,moving)).append('\n');
                            ts.invalidateAll();fs.invalidateAll();ps.invalidateAll();
                        }
                        // Keep the original nine-case comparator contract unchanged.
                        if(mode==3)continue;
                        EngineTemporalSrReference cpu=new EngineTemporalSrReference(w,h,scale);
                        cpu.reconstruct(oldLow,zero,zero,zero,expected,1,0,0,1_000_000_000L,0,0);
                        cpu.reconstruct(low,dx,dy,confidence,expected,1,0,0,1_016_000_000L,peak,0);
                        if(mode==0)staticTrusted+=trusted;
                        if(mode==1)movingTrusted+=moving;
                        if(mode==2){require(trusted==0&&Arrays.equals(expected,high),"Flat flow must reject");flatFallbacks++;}
                        for(int i=0;i<n;i++){
                            require((result.get(4*i+3)&255)==255&&(integrated.get(4*i+3)&255)==255,"Temporal flow alpha");
                            for(int c=0;c<3;c++){
                                int delta=Math.abs((result.get(4*i+c)&255)-Math.round(expected[3*i+c]*255f));
                                require(delta<=1,"Temporal GPU flow/CPU consumer parity");maxError=Math.max(maxError,delta);channels++;
                                int actual=integrated.get(4*i+c)&255;
                                int cpuDelta=Math.abs(actual-Math.round(expected[3*i+c]*255f));
                                int hybridDelta=Math.abs(actual-(result.get(4*i+c)&255));
                                require(cpuDelta<=1&&hybridDelta<=1,"Integrated GPU SR parity");
                                integratedError=Math.max(integratedError,cpuDelta);
                                integratedVsHybrid=Math.max(integratedVsHybrid,hybridDelta);integratedChannels++;
                            }
                        }
                        if(pair.backwardFlowEncoding()==1)encodedCases++;else floatCases++;
                        cases++;
                    }
                    int[] rolling=rollingSequence(fbo[0],tex,w,h,scale,range,initialProgram,blockProgram,resolveProgram,compactBlock,compactResolve,
                            packLow,adapter,temporal,fused,plan,pair,consistency,ts,fs,ps);
                    rollingPairs+=rolling[0];rollingChannels+=rolling[1];rollingBuilds+=rolling[2];fullBuilds+=rolling[3];
                    rollingError=Math.max(rollingError,rolling[4]);
                    costRows.append(spatialCosts(context,fbo[0],tex,w,h,scale,initialProgram,blockProgram,resolveProgram,compactBlock,compactResolve));
                    for(int unit=0;unit<5;unit++)bind(unit,0);
                    glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
                    glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
                    glDeleteTextures(tex.length,tex,0);
                }
                check("Temporal GPU flow completed");
            }
        }
        require(staticTrusted>0,"No trusted GPU static motion samples");
        return "MOTIONFG_GPU_FLOW_TEMPORAL: cases="+cases+" rgb_channels="+channels+" max_code_error="+maxError
                +" static_trusted="+staticTrusted+" moving_trusted="+movingTrusted+" flat_fallbacks="+flatFallbacks
                +" encoded_cases="+encodedCases+" float_cases="+floatCases+" scope=offscreen-only\n"
                +"MOTIONFG_INTEGRATED_SR_GPU: cases="+cases+" rgb_channels="+integratedChannels
                +" max_code_error="+integratedError+" vs_hybrid="+integratedVsHybrid+" scope=offscreen-only\n"
                +"MOTIONFG_ROLLING_SR_GPU: pairs="+rollingPairs+" rgb_channels="+rollingChannels
                +" retained_builds="+rollingBuilds+" rebuilt_builds="+fullBuilds+" max_code_error="+rollingError+" motion_path=fused spatial_path=compact scope=offscreen-only\n"
                +costRows.toString().trim();
    }
}
