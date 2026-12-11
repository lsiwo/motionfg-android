package dev.lsiwo.motionfg;

import android.content.res.AssetManager;
import static android.opengl.GLES30.*;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
import java.security.MessageDigest;
import java.util.Arrays;

/** Offscreen A/B only: reuse motion and consistency across up to three retained phases.
 * Dedicated context, immutable sources, sequential consumer on the same GL thread.
 * Never delivers an output texture to the live renderer or changes its policies. */
final class EnginePreparedGpuProbe {
    private static final long BUDGET=64L*1024*1024;
    private static final class Group {
        final String row;
        final int phases;
        Group(String row,int phases) {this.row=row;this.phases=phases;}
    }
    private EnginePreparedGpuProbe() {}
    private static void require(boolean valid,String message) {
        if(!valid)throw new AssertionError(message);
    }
    private static void check(String op) {GlContext.checkGlError(glGetError(),op);}
    static String run(AssetManager assets,boolean nativeQuality,Consumer<String> progress) throws Exception {
        StringBuilder report=new StringBuilder();int phases=0;
        for(int[] size:new int[][]{{640,360},{1280,720},{1920,1080}}) {
            String geometry="prepared "+size[0]+"x"+size[1]+" ";
            Consumer<String> stage=name->progress.accept(geometry+name);
            stage.accept("context_begin");
            // All GL resources, including partially allocated names on failure,
            // are reclaimed by destruction of this dedicated non-shared context.
            try(GlContext context=new GlContext(GlContext.SDR,false)) {
                Group group=one(context,assets,size[0],size[1],nativeQuality,stage);
                report.append(group.row).append('\n');phases+=group.phases;
                stage.accept("context_close_begin");
            }
            stage.accept("geometry_complete");
        }
        require(phases>=3&&phases<=9,"Incomplete GPU comparison");
        return report.append("MOTIONFG_PREPARED_GPU: groups=3 retained_hash_matched_phases=").append(phases)
                .append(" scope=offscreen-only\n").toString();
    }
    private static Group one(GlContext context,AssetManager assets,int w,int h,boolean nativeQuality,Consumer<String> stage) throws Exception {
        stage.accept("caps_begin");
        int[] limit=new int[1],units=new int[1];
        glGetIntegerv(GL_MAX_TEXTURE_SIZE,limit,0);
        glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS,units,0);check("Prepared GPU caps");
        EngineQualityPolicy.Settings q=EngineQualityPolicy.forProfile(nativeQuality?CaptureProfile.NATIVE:CaptureProfile.PERFORMANCE);
        long sourceBytes=12L*w*h; // two source textures and validation RGBA8 copy
        EngineGpuFrameMemoryPlan plan=EngineGpuFrameMemoryPlan.create(w,h,q.pyramidLevels,q.preferredTileSize,
                limit[0],(long)w*h,BUDGET-sourceBytes);
        long base=plan.totalBytes+sourceBytes;
        int count=EnginePreparedGpuCapacity.choose(w,h,base,BUDGET,3);
        require(count>0,"No retained output fits budget");
        long total=EnginePreparedGpuCapacity.total(w,h,base,BUDGET,count);
        float[] phases=new float[count];
        for(int i=0;i<count;i++)phases[i]=(float)(i+1)/(count+1);
        stage.accept("source_begin");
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
        stage.accept("shader_compile_begin");
        int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"triangle.vert");
        String color=GlProgram.load(assets,"color.glsl");
        GlProgram[] p=new GlProgram[5];String[] names={"luma.frag","engine_pyramid.frag","engine_flow.frag","engine_consistency.frag","engine_reconstruct.frag"};
        for(int i=0;i<p.length;i++)p[i]=new GlProgram(assets,vertex,color,names[i],ts,ps,counters);
        stage.accept("pipeline_create_begin");
        EngineGpuLumaPair luma=new EngineGpuLumaPair(p[0],ts,fs,limit[0],false);luma.configure(plan);
        EngineGpuPyramid pa=new EngineGpuPyramid(p[1],ts,fs,limit[0]);pa.configure(plan.pyramidPlan);
        EngineGpuPyramid pb=new EngineGpuPyramid(p[1],ts,fs,limit[0]);pb.configure(plan.pyramidPlan);
        EngineGpuFlow forward=new EngineGpuFlow(p[2],ts,fs,limit[0]);forward.configure(plan.flowPlan);
        EngineGpuFlow reverse=new EngineGpuFlow(p[2],ts,fs,limit[0]);reverse.configure(plan.flowPlan);
        EngineGpuBidirectionalFlow flow=new EngineGpuBidirectionalFlow(plan,luma,pa,pb,forward,reverse,null);
        EngineGpuConsistency consistency=new EngineGpuConsistency(p[3],ts,fs,limit[0]);consistency.configure(plan.consistencyPlan);
        EngineGpuReconstruction[] outputs=new EngineGpuReconstruction[count];
        for(int i=0;i<count;i++) {
            outputs[i]=new EngineGpuReconstruction(p[4],ts,fs,limit[0]);
            outputs[i].configure(w,h,plan.flowPlan.tileSize);
            require(outputs[i].outputFormat()==outputs[0].outputFormat(),"Inconsistent output format");
            require(outputs[i].outputTexture()!=0,"Missing output texture");
            for(int j=0;j<i;j++)require(outputs[i].outputTexture()!=outputs[j].outputTexture(),"Aliased phase textures");
        }
        // Both variants retain every phase in its own original-format texture.
        // No timer query or deadline admission in this comparison.
        Graph graph=new Graph(flow,consistency,outputs,phases,q,tex[0],tex[1]);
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
        // Compare only after ALL phase writes are complete, including the earliest
        // output. Distinct expected phase hashes make overwrite detection meaningful.
        stage.accept("reference_batch_begin");
        byte[][] expected=new byte[count][];
        stage.accept("reference_submit");
        graph.batch(false);EngineFullGpuProbe.completed(context);
        for(int i=0;i<count;i++) {
            expected[i]=digest(outputs[i].outputTexture(),w,h,copy,fbo[0],bytes,ts,fs,ps);
            for(int j=0;j<i;j++)require(!Arrays.equals(expected[i],expected[j]),"Indistinguishable reference phases");
        }
        stage.accept("reference_hashes_complete");
        // Exercise the new single-owner lease around real producer/consumer
        // fences. Logical timestamps below are synthetic, not device deadlines.
        EngineRetainedGpuFenceController leases=new EngineRetainedGpuFenceController(count,
                new EngineRetainedGpuFenceController.Backend() {
                    public long insert() {
                        GlContext.ensureCurrent(context,"Retained GPU fence insertion");
                        long fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                        check("Retained GPU fence insertion");
                        if(fence==0)throw new IllegalStateException("Missing GPU fence");
                        glFlush();check("Retained GPU flush");return fence;
                    }
                    public boolean signalled(long fence) {
                        GlContext.ensureCurrent(context,"Retained GPU fence poll");
                        int result=glClientWaitSync(fence,0,0L);check("Retained GPU fence poll");
                        if(result==GL_ALREADY_SIGNALED||result==GL_CONDITION_SATISFIED)return true;
                        if(result==GL_TIMEOUT_EXPIRED)return false;
                        throw new IllegalStateException("GPU fence wait failed: "+result);
                    }
                    public void delete(long fence) {
                        GlContext.ensureCurrent(context,"Retained GPU fence deletion");
                        glDeleteSync(fence);check("Retained GPU fence deletion");
                    }
                });
        leases.advance(1,1);
        long[] targets=new long[count],deadlines=new long[count];
        for(int i=0;i<count;i++){targets[i]=100+100*(i+1)/(count+1);deadlines[i]=300+20*i;}
        EngineRetainedGpuBatch.Ticket ticket=leases.begin(1,1,100,200,210,300,10,targets,deadlines);
        require(ticket!=null&&leases.claim(ticket,210)==-1,"Lease before generation");
        stage.accept("retained_batch_begin");
        graph.batch(true);leases.submitted(ticket,true);
        require(leases.claim(ticket,215)==-1,"Lease before GPU completion");
        stage.accept("producer_fence_begin");
        waitForTransition(leases,ticket,EngineRetainedGpuBatch.State.PENDING,220);
        require(leases.state(ticket)==EngineRetainedGpuBatch.State.READY,"Prepared producer fence");
        stage.accept("retained_hashes_begin");
        for(int i=0;i<count;i++) {
            int phase=leases.claim(ticket,221+i*2);
            require(phase==i&&leases.valid(ticket,phase,222+i*2),"Retained phase lease");
            require(Arrays.equals(expected[i],digest(outputs[i].outputTexture(),w,h,copy,fbo[0],bytes,ts,fs,ps)),
                    "Retained GPU output mismatch "+w+"x"+h+" phase="+phases[i]);
        }
        require(leases.claim(ticket,230)==-1,"Duplicate phase");
        leases.retire(ticket);leases.advance(1,2);
        require(leases.begin(1,2,100,200,230,300,10,targets,deadlines)==null,"Reuse before consumer fence");
        stage.accept("consumer_fence_begin");
        waitForTransition(leases,ticket,EngineRetainedGpuBatch.State.RETIRING,231);
        require(leases.state(ticket)==null&&!leases.valid(ticket,0,231),"Retired lease survived");
        require(graph.preparations==count+1&&graph.reconstructions==2*count,"Unexpected parity stage count");
        // Warm both paths without synchronous readback. Timed runs include only
        // submission and observed completion fence, not parity hashing/readback.
        stage.accept("warmup_begin");
        for(int k=0;k<2;k++)for(int variant=0;variant<2;variant++) {
            graph.batch(variant==1);EngineFullGpuProbe.completed(context);
        }
        stage.accept("timed_trials_begin");
        long[][] times=new long[2][3];
        for(int r=0;r<3;r++)for(int k=0;k<2;k++) {
            int variant=(r+k)%2;
            int prepBefore=graph.preparations,renderBefore=graph.reconstructions;
            stage.accept("timed_trial_begin");
            long start=System.nanoTime();graph.batch(variant==1);
            times[variant][r]=EngineFullGpuProbe.completed(context)-start;
            require(graph.preparations-prepBefore==(variant==1?1:count)
                    &&graph.reconstructions-renderBefore==count,"Unexpected timed stage count");
        }
        stage.accept("final_hashes_begin");
        // Check the final timed prepared batch too, outside its timed interval.
        for(int i=0;i<count;i++)
            require(Arrays.equals(expected[i],digest(outputs[i].outputTexture(),w,h,copy,fbo[0],bytes,ts,fs,ps)),
                    "Retained timed output mismatch");
        return new Group("MOTIONFG_PREPARED_GPU: size="+w+"x"+h+" profile="+(nativeQuality?"native":"performance")
                +" texture_bytes="+total+" output_format="+outputs[0].outputFormat()
                +" multiplier="+(count+1)+" retained_hash_matched_phases="+count+" baseline_ns="+Arrays.toString(times[0])
                +" prepared_ns="+Arrays.toString(times[1]),count);
    }
    /** Diagnostic-only bounded wait around a single-poll controller. Never live rendering. */
    private static void waitForTransition(EngineRetainedGpuFenceController controller,
            EngineRetainedGpuBatch.Ticket ticket,EngineRetainedGpuBatch.State pending,long logicalNow)
            throws InterruptedException {
        long start=System.nanoTime();
        while(controller.state(ticket)==pending) {
            controller.poll(()->logicalNow);
            if(controller.state(ticket)!=pending)return;
            require(System.nanoTime()-start<2_000_000_000L,"Retained GPU fence timeout");
            Thread.sleep(1);
        }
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
        final EngineGpuReconstruction[] outputs;
        final float[] phases;
        final EngineQualityPolicy.Settings q;
        final int a,b;
        int preparations,reconstructions;
        Graph(EngineGpuBidirectionalFlow flow,EngineGpuConsistency consistency,EngineGpuReconstruction[] outputs,
                float[] phases,EngineQualityPolicy.Settings q,int a,int b) {
            this.flow=flow;this.consistency=consistency;this.outputs=outputs;this.phases=phases;this.q=q;this.a=a;this.b=b;
        }
        void prepare() {
            flow.buildFromColor(a,b,q.coarseSearchRadius,q.refineSearchRadius,q.patchRadius,q.maxBaseDisplacement);
            consistency.build(flow.forwardFlowTextures(),flow.backwardFlowTextures(),flow.forwardFlowEncoding(),
                    flow.backwardFlowEncoding(),q.maxBaseDisplacement,q.alpha,q.beta,q.minimumConfidence);
            preparations++;
        }
        int render(int index) {
            int range=Math.max(1,q.maxBaseDisplacement);
            int output=outputs[index].build(a,b,flow.forwardFlow().textureAt(0),flow.backwardFlow().textureAt(0),
                    consistency.textureAt(0),consistency.reverseTextureAt(0),flow.forwardFlowEncoding(),
                    flow.backwardFlowEncoding(),range,range,phases[index],false);
            reconstructions++;return output;
        }
        void batch(boolean prepared) {
            if(prepared)prepare();
            for(int i=0;i<phases.length;i++) {
                if(!prepared)prepare();
                render(i);
            }
        }
    }
}
