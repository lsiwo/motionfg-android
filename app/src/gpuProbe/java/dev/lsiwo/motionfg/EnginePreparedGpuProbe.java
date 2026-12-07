package dev.lsiwo.motionfg;

import android.content.res.AssetManager;
import static android.opengl.GLES30.*;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;

/** Offscreen A/B only: reuse motion and consistency across three phases.
 * Dedicated context, immutable sources, sequential consumer on the same GL thread.
 * Never delivers an output texture to the live renderer or changes its policies. */
final class EnginePreparedGpuProbe {
    private static final long BUDGET=64L*1024*1024;
    private static final float[] PHASES={.25f,.5f,.75f};
    private EnginePreparedGpuProbe() {}
    private static void require(boolean valid,String message) {
        if(!valid)throw new AssertionError(message);
    }
    private static void check(String op) {GlContext.checkGlError(glGetError(),op);}
    static String run(AssetManager assets,boolean nativeQuality) throws Exception {
        StringBuilder report=new StringBuilder();int phases=0;
        for(int[] size:new int[][]{{640,360},{1280,720},{1920,1080}}) {
            // All GL resources, including partially allocated names on failure,
            // are reclaimed by destruction of this dedicated non-shared context.
            try(GlContext context=new GlContext(GlContext.SDR,false)) {
                report.append(one(context,assets,size[0],size[1],nativeQuality)).append('\n');
                phases+=3;
            }
        }
        require(phases==9,"Incomplete GPU comparison");
        return report.append("MOTIONFG_PREPARED_GPU: groups=3 hash_matched_phases=9 scope=offscreen-only\n").toString();
    }
    private static String one(GlContext context,AssetManager assets,int w,int h,boolean nativeQuality) throws Exception {
        int[] limit=new int[1],units=new int[1];
        glGetIntegerv(GL_MAX_TEXTURE_SIZE,limit,0);
        glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS,units,0);check("Prepared GPU caps");
        EngineQualityPolicy.Settings q=EngineQualityPolicy.forProfile(nativeQuality?CaptureProfile.NATIVE:CaptureProfile.PERFORMANCE);
        long sourceBytes=12L*w*h; // two source textures and validation RGBA8 copy
        EngineGpuFrameMemoryPlan plan=EngineGpuFrameMemoryPlan.create(w,h,q.pyramidLevels,q.preferredTileSize,
                limit[0],(long)w*h,BUDGET-sourceBytes);
        int[] tex=new int[3];glGenTextures(3,tex,0);
        for(int t:tex)require(t!=0,"Prepared texture allocation");
        ByteBuffer bytes=ByteBuffer.allocateDirect(w*h*4);
        EngineFullGpuProbe.source(tex[0],w,h,0,bytes);
        EngineFullGpuProbe.source(tex[1],w,h,8,bytes);
        glDisable(GL_DITHER);
        GlTextureState ts=new GlTextureState(units[0]);
        GlProgramState ps=new GlProgramState();
        GlFramebufferState fs=new GlFramebufferState();fs.invalidateAll();
        GlUniformState.Counters counters=new GlUniformState.Counters();
        int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"triangle.vert");
        String color=GlProgram.load(assets,"color.glsl");
        GlProgram[] p=new GlProgram[5];String[] names={"luma.frag","engine_pyramid.frag","engine_flow.frag","engine_consistency.frag","engine_reconstruct.frag"};
        for(int i=0;i<p.length;i++)p[i]=new GlProgram(assets,vertex,color,names[i],ts,ps,counters);
        EngineGpuLumaPair luma=new EngineGpuLumaPair(p[0],ts,fs,limit[0],false);luma.configure(plan);
        EngineGpuPyramid pa=new EngineGpuPyramid(p[1],ts,fs,limit[0]);pa.configure(plan.pyramidPlan);
        EngineGpuPyramid pb=new EngineGpuPyramid(p[1],ts,fs,limit[0]);pb.configure(plan.pyramidPlan);
        EngineGpuFlow forward=new EngineGpuFlow(p[2],ts,fs,limit[0]);forward.configure(plan.flowPlan);
        EngineGpuFlow reverse=new EngineGpuFlow(p[2],ts,fs,limit[0]);reverse.configure(plan.flowPlan);
        EngineGpuBidirectionalFlow flow=new EngineGpuBidirectionalFlow(plan,luma,pa,pb,forward,reverse,null);
        EngineGpuConsistency consistency=new EngineGpuConsistency(p[3],ts,fs,limit[0]);consistency.configure(plan.consistencyPlan);
        EngineGpuReconstruction reconstruction=new EngineGpuReconstruction(p[4],ts,fs,limit[0]);
        reconstruction.configure(w,h,plan.flowPlan.tileSize);
        // Same programs and allocations for both paths; no timer query or
        // deadline admission, so elapsed values are observed batch completion.
        Graph graph=new Graph(flow,consistency,reconstruction,q,tex[0],tex[1]);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,tex[2]);
        glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        int[] fbo=new int[1];glGenFramebuffers(1,fbo,0);require(fbo[0]!=0,"Prepared readback FBO");
        glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[2],0);
        require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Prepared validation target");
        int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,
                "#version 300 es\nprecision highp float;\nuniform sampler2D image;\nout vec4 color;\nvoid main(){color=texelFetch(image,ivec2(gl_FragCoord.xy),0);}",
                "prepared GPU copy");
        int copy=glCreateProgram();glAttachShader(copy,vertex);glAttachShader(copy,fragment);glLinkProgram(copy);
        int[] linked=new int[1];glGetProgramiv(copy,GL_LINK_STATUS,linked,0);
        require(linked[0]!=0,"Prepared copy link");check("Prepared setup");
        ts.invalidateAll();fs.invalidateAll();ps.invalidateAll();
        // Compare hashes of every RGBA8 code value, not just a sample of pixels.
        byte[][] expected=new byte[3][];
        for(int i=0;i<3;i++) {
            graph.prepare();int output=graph.render(PHASES[i]);
            expected[i]=digest(output,w,h,copy,fbo[0],bytes,ts,fs,ps);
        }
        graph.prepare();
        for(int i=0;i<3;i++) {
            int output=graph.render(PHASES[i]);
            require(Arrays.equals(expected[i],digest(output,w,h,copy,fbo[0],bytes,ts,fs,ps)),
                    "Prepared GPU output mismatch "+w+"x"+h+" phase="+PHASES[i]);
        }
        require(graph.preparations==4&&graph.reconstructions==6,"Unexpected parity stage count");
        // Warm both paths without synchronous readback. Timed runs include only
        // submission and observed completion fence, not parity hashing/readback.
        for(int k=0;k<2;k++)for(int variant=0;variant<2;variant++) {
            graph.batch(variant==1);EngineFullGpuProbe.completed(context);
        }
        long[][] times=new long[2][3];
        for(int r=0;r<3;r++)for(int k=0;k<2;k++) {
            int variant=(r+k)%2;
            int prepBefore=graph.preparations,renderBefore=graph.reconstructions;
            long start=System.nanoTime();graph.batch(variant==1);
            times[variant][r]=EngineFullGpuProbe.completed(context)-start;
            require(graph.preparations-prepBefore==(variant==1?1:3)
                    &&graph.reconstructions-renderBefore==3,"Unexpected timed stage count");
        }
        return "MOTIONFG_PREPARED_GPU: size="+w+"x"+h+" profile="+(nativeQuality?"native":"performance")
                +" texture_bytes="+(plan.totalBytes+sourceBytes)+" output_format="+reconstruction.outputFormat()
                +" hash_matched_phases=3 baseline_ns="+Arrays.toString(times[0])
                +" prepared_ns="+Arrays.toString(times[1]);
    }
    private static byte[] digest(int output,int w,int h,int copy,int fbo,ByteBuffer bytes,
            GlTextureState ts,GlFramebufferState fs,GlProgramState ps) throws Exception {
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);glViewport(0,0,w,h);glUseProgram(copy);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,output);
        glUniform1i(glGetUniformLocation(copy,"image"),0);glDrawArrays(GL_TRIANGLES,0,3);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glPixelStorei(GL_PACK_ALIGNMENT,1);
        glPixelStorei(GL_PACK_ROW_LENGTH,0);glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);
        bytes.clear();glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,bytes);check("Prepared readback");
        long nonzero=0;
        for(int i=0;i<w*h*4;i+=4) {
            require((bytes.get(i+3)&255)==255,"Prepared invalid alpha");
            if((bytes.get(i)|bytes.get(i+1)|bytes.get(i+2))!=0)nonzero++;
        }
        require(nonzero>0,"Prepared empty output");
        bytes.position(0);bytes.limit(w*h*4);
        MessageDigest sha=MessageDigest.getInstance("SHA-256");sha.update(bytes);
        ts.invalidateAll();fs.invalidateAll();ps.invalidateAll();
        return sha.digest();
    }
    private static final class Graph {
        final EngineGpuBidirectionalFlow flow;
        final EngineGpuConsistency consistency;
        final EngineGpuReconstruction reconstruction;
        final EngineQualityPolicy.Settings q;
        final int a,b;
        int preparations,reconstructions;
        Graph(EngineGpuBidirectionalFlow flow,EngineGpuConsistency consistency,EngineGpuReconstruction reconstruction,
                EngineQualityPolicy.Settings q,int a,int b) {
            this.flow=flow;this.consistency=consistency;this.reconstruction=reconstruction;this.q=q;this.a=a;this.b=b;
        }
        void prepare() {
            flow.buildFromColor(a,b,q.coarseSearchRadius,q.refineSearchRadius,q.patchRadius,q.maxBaseDisplacement);
            consistency.build(flow.forwardFlowTextures(),flow.backwardFlowTextures(),flow.forwardFlowEncoding(),
                    flow.backwardFlowEncoding(),q.maxBaseDisplacement,q.alpha,q.beta,q.minimumConfidence);
            preparations++;
        }
        int render(float phase) {
            int range=Math.max(1,q.maxBaseDisplacement);
            int output=reconstruction.build(a,b,flow.forwardFlow().textureAt(0),flow.backwardFlow().textureAt(0),
                    consistency.textureAt(0),consistency.reverseTextureAt(0),flow.forwardFlowEncoding(),
                    flow.backwardFlowEncoding(),range,range,phase,false);
            reconstructions++;return output;
        }
        void batch(boolean prepared) {
            if(prepared)prepare();
            for(float phase:PHASES) {
                if(!prepared)prepare();
                render(phase);
            }
        }
    }
}
