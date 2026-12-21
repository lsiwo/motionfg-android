package dev.lsiwo.motionfg;

import android.content.res.AssetManager;
import static android.opengl.GLES30.*;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
import java.util.Arrays;

/** Dedicated offscreen device diagnostic for the existing full-resolution GLES pipeline.
 * No CPU reference solver, MediaProjection, window surface, swap or runtime activation. */
final class EngineFullGpuProbe {
    private static final long MIB=1024L*1024L,BUDGET=64*MIB;
    private static final long FENCE_TIMEOUT=2_000_000_000L;
    private EngineFullGpuProbe() {}
    private static void require(boolean valid,String message) {
        if(!valid)throw new AssertionError(message);
    }
    private static void check(String op) {GlContext.checkGlError(glGetError(),op);}
    static long completed(GlContext context) throws InterruptedException {
        long fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        require(fence!=0,"Missing diagnostic fence");glFlush();
        long start=System.nanoTime();
        try {
            while(true) {
                int status=glClientWaitSync(fence,0,0L);check("Full GPU fence");
                long now=System.nanoTime();
                if(status==GL_ALREADY_SIGNALED||status==GL_CONDITION_SATISFIED)return now;
                require(status==GL_TIMEOUT_EXPIRED&&now-start<FENCE_TIMEOUT,"Full GPU fence timeout/failure");
                Thread.sleep(1);
            }
        } finally {if(!context.isContextLost())glDeleteSync(fence);}
    }
    private static int channel(int x,int y,int c) {
        return 16+((x*13+y*7+(x/17^y/11)*29+c*53)&191);
    }
    static void source(int texture,int w,int h,int shift,ByteBuffer bytes) {
        bytes.clear();
        for(int y=0;y<h;y++)for(int x=0;x<w;x++) {
            for(int c=0;c<3;c++)bytes.put((byte)channel(Math.max(0,x-shift),y,c));
            bytes.put((byte)255);
        }
        bytes.flip();
        glBindTexture(GL_TEXTURE_2D,texture);
        glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,bytes);
        check("Full GPU source");
    }
    private static byte[] copyHash(int generated,int fbo,int copy,int w,int h,ByteBuffer bytes) throws Exception {
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);glViewport(0,0,w,h);
        glUseProgram(copy);glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,generated);
        glUniform1i(glGetUniformLocation(copy,"image"),0);glDrawArrays(GL_TRIANGLES,0,3);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glPixelStorei(GL_PACK_ALIGNMENT,1);
        glPixelStorei(GL_PACK_ROW_LENGTH,0);glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);
        bytes.clear();glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,bytes);check("Prepared pair parity readback");
        ByteBuffer view=bytes.duplicate();view.clear();
        java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
        digest.update(view);return digest.digest();
    }
    /** Gaussian-window SSIM (Wang et al. 2004), averaged over sampled valid
     * luma windows. No downsample or boundary padding, and no release threshold. */
    private static String translatedSsim(ByteBuffer actual,int w,int h,int shift) {
        final double c1=Math.pow(.01*255,2),c2=Math.pow(.03*255,2);
        double[] g=new double[11]; double total=0;
        for(int k=-5;k<=5;k++){g[k+5]=Math.exp(-k*k/4.5);total+=g[k+5];}
        for(int k=0;k<11;k++)g[k]/=total;
        double[] sum=new double[3];
        int windows=0;
        for(int y=21;y<h-21;y+=8)for(int x=21;x<w-21;x+=8){
            double mx=0,sxx=0;
            double[] my=new double[3],syy=new double[3],sxy=new double[3];
            for(int j=-5;j<=5;j++)for(int i=-5;i<=5;i++){
                double weight=g[j+5]*g[i+5];
                int xx=x+i,yy=y+j,at=4*(yy*w+xx);
                double ref=luma(channel(xx-shift,yy,0),channel(xx-shift,yy,1),channel(xx-shift,yy,2));
                double out=luma(actual.get(at)&255,actual.get(at+1)&255,actual.get(at+2)&255);
                int endpoint=shift<4?xx:xx-8;
                double held=luma(channel(endpoint,yy,0),channel(endpoint,yy,1),channel(endpoint,yy,2));
                double[] compare={ref,out,held};
                mx+=weight*ref;sxx+=weight*ref*ref;
                for(int k=0;k<3;k++){
                    double value=compare[k];
                    my[k]+=weight*value;syy[k]+=weight*value*value;sxy[k]+=weight*ref*value;
                }
            }
            for(int k=0;k<3;k++){
                double v1=Math.max(0,sxx-mx*mx),v2=Math.max(0,syy[k]-my[k]*my[k]);
                double cov=sxy[k]-mx*my[k];
                sum[k]+=(2*mx*my[k]+c1)*(2*cov+c2)
                        /((mx*mx+my[k]*my[k]+c1)*(v1+v2+c2));
            }
            windows++;
        }
        require(windows>0,"No SSIM windows");
        double identity=sum[0]/windows,generated=sum[1]/windows,held=sum[2]/windows;
        require(Math.abs(identity-1.0)<1e-8&&held<.95,"SSIM controls did not separate");
        require(Double.isFinite(generated)&&generated>=-1&&generated<=1.000000001,"Invalid rendered SSIM");
        return "\nMOTIONFG_TRANSLATION_SSIM: shift="+shift+" windows="+windows+" reference="+identity
                +" render="+Math.min(1,generated)+" endpoint="+held+" scope=offscreen-only";
    }

    private static double luma(int r,int g,int b) { return .2126*r+.7152*g+.0722*b; }

    private static int cutCode(int source, int x, int y) {
        if(source==0)return 116+((x/9+2*(y/7))%6);
        return 128+((2*(x/13)+(y/11))%6);
    }

    private static void uploadCutFixture(int texture,int source,int w,int h,ByteBuffer bytes) {
        bytes.clear();
        for(int y=0;y<h;y++)for(int x=0;x<w;x++) {
            byte code=(byte)cutCode(source,x,y);
            bytes.put(code).put(code).put(code).put((byte)255);
        }
        bytes.flip();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,texture);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,bytes);
        check("Full GPU cut fixture upload");
    }

    /** Observation, not a release cutoff. The supplied endpoints give no ground
     * truth about the instant of the hidden edit, but neither demands a blend. */
    private static String cutEvidence(GlContext context,EngineGpuFramePipeline pipeline,
            EngineQualityPolicy.Settings quality,int[] textures,int fbo,int copy,int w,int h,
            ByteBuffer bytes,GlTextureState textureState,GlFramebufferState framebufferState,
            GlProgramState programState) throws Exception {
        uploadCutFixture(textures[0],0,w,h,bytes);
        uploadCutFixture(textures[1],0,w,h,bytes);
        StringBuilder report=new StringBuilder();
        for(int trial=0;trial<2;trial++){
            if(trial==1)uploadCutFixture(textures[1],1,w,h,bytes);
            textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
            long now=System.nanoTime(),first=10L+2L*trial;
            EngineGpuFramePipeline.Result midpoint=pipeline.buildRealtime(now,now+2_000_000_000L,
                    now,2_000_000_000L,1_000_000L,1_000_000L,textures[0],textures[1],first,first+1,
                    quality,.5f);
            require(midpoint.syntheticOutputReady()&&!midpoint.pairAnalysisReused(),
                    "Cut diagnostic requires a fresh pipeline result");
            completed(context);
            copyHash(midpoint.outputTexture(),fbo,copy,w,h,bytes);
            int compared=0,neither=0,older=0,newer=0;
            for(int y=16;y<h-16;y++)for(int x=16;x<w-16;x++){
                int i=4*(y*w+x),a=cutCode(0,x,y),b=cutCode(trial,x,y);
                boolean matchA=true,matchB=true;
                require((bytes.get(i+3)&255)==255,"Cut diagnostic alpha differs");
                for(int c=0;c<3;c++){
                    int code=bytes.get(i+c)&255;
                    matchA&=Math.abs(code-a)<=1;
                    matchB&=Math.abs(code-b)<=1;
                }
                if(matchA)older++;
                else if(matchB)newer++;
                else neither++;
                if(trial==1){
                    int fakeBlend=(a+b)/2;
                    require(Math.abs(fakeBlend-a)>1&&Math.abs(fakeBlend-b)>1,
                            "Cut diagnostic failed to separate endpoints from a blend");
                }
                compared++;
            }
            require(compared>0,"Empty cut diagnostic ROI");
            if(trial==0)require(older==compared,"No-cut identical-frame control changed pixels");
            report.append("\nMOTIONFG_LOW_CONTRAST_CUT: fixture=")
                    .append(trial==0?"IDENTICAL_CONTROL":"HARD_CUT")
                    .append(" roi_pixels=").append(compared).append(" older=").append(older)
                    .append(" newer=").append(newer).append(" neither=").append(neither)
                    .append(" scope=offscreen-only");
        }
        return report.toString();
    }

    private static String layeredEdges(GlContext context,EngineGpuFramePipeline pipeline,
            EngineQualityPolicy.Settings quality,int[] textures,int fbo,int copy,int w,int h,
            ByteBuffer bytes,GlTextureState textureState,GlFramebufferState framebufferState,
            GlProgramState programState) throws Exception {
        require(w==EngineLayeredOcclusionOracle.WIDTH&&h==EngineLayeredOcclusionOracle.HEIGHT,
                "Unexpected layered probe geometry");
        for(int endpoint=0;endpoint<2;endpoint++){
            EngineLayeredOcclusionOracle.compose(bytes,endpoint*EngineLayeredOcclusionOracle.DISTANCE);
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,textures[endpoint]);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,bytes);
            check("Layered endpoint upload");
        }
        StringBuilder report=new StringBuilder();
        for(int shift:new int[]{4,8,12}){
            textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
            long now=System.nanoTime();
            // Fresh capture IDs for the changed pair; later phases may reuse the same analysis.
            EngineGpuFramePipeline.Result frame=pipeline.buildRealtime(now,now+2_000_000_000L,
                    now,2_000_000_000L,1_000_000L,1_000_000L,textures[0],textures[1],20L,21L,
                    quality,shift/(float)EngineLayeredOcclusionOracle.DISTANCE);
            require(frame.syntheticOutputReady()&&(shift!=4||!frame.pairAnalysisReused()),
                    "Layered diagnostic requires rendered output for the correct pair");
            completed(context);
            copyHash(frame.outputTexture(),fbo,copy,w,h,bytes);
            report.append(EngineLayeredOcclusionOracle.score(bytes,shift).rows(shift));
        }
        return report.toString();
    }

    private static String scriptedCut(GlContext context,EngineGpuFramePipeline pipeline,
            EngineQualityPolicy.Settings quality,int[] textures,int fbo,int copy,int w,int h,
            ByteBuffer bytes,GlTextureState textureState,GlFramebufferState framebufferState,
            GlProgramState programState) throws Exception {
        require(w==EngineScriptedCutOracle.W&&h==EngineScriptedCutOracle.H,"Cut fixture geometry");
        for(int endpoint=0;endpoint<2;endpoint++){
            EngineScriptedCutOracle.source(bytes,endpoint==1);
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,textures[endpoint]);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,bytes);
            check("Scripted cut endpoint upload");
        }
        StringBuilder report=new StringBuilder();
        for(int tick:new int[]{3,4,6,8,9}){
            textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
            long now=System.nanoTime();
            EngineGpuFramePipeline.Result frame=pipeline.buildRealtime(now,now+2_000_000_000L,
                    now,2_000_000_000L,1_000_000L,1_000_000L,textures[0],textures[1],30L,31L,
                    quality,tick/12.0f);
            require(frame.syntheticOutputReady()&&(tick!=3||!frame.pairAnalysisReused()),
                    "Scripted cut diagnostic did not render the selected pair");
            completed(context);
            copyHash(frame.outputTexture(),fbo,copy,w,h,bytes);
            report.append(EngineScriptedCutOracle.score(bytes,tick).row(tick));
        }
        return report.toString();
    }

    private static int hexDigit(int value) {
        if(value>='0'&&value<='9')return value-'0';
        if(value>='a'&&value<='f')return value-'a'+10;
        throw new IllegalArgumentException("Invalid MFM1 hex");
    }

    private static byte[] learnedModel(AssetManager testAssets) throws java.io.IOException {
        byte[] payload=new byte[EngineNeuralFgFrameReference.LearnedMotion.BYTES];
        try(java.io.InputStream stream=testAssets.open("research/learned_motion.mfm.hex")){
            for(int i=0;i<payload.length;i++)
                payload[i]=(byte)((hexDigit(stream.read())<<4)|hexDigit(stream.read()));
            require(stream.read()==-1,"Trailing learned model data");
        }
        return payload;
    }

    private static byte[] learnedDigest() {
        String pin="c5335b73e36abe085eaf481b6b6f9c001578e2d901da4b6a2d2289acfeadf62f";
        byte[] out=new byte[32];
        for(int i=0;i<out.length;i++)out[i]=(byte)((hexDigit(pin.charAt(2*i))<<4)|hexDigit(pin.charAt(2*i+1)));
        return out;
    }

    private static double decodeCode(int value) {
        double x=value/255.0;
        return x<=.04045?x/12.92:Math.pow((x+.055)/1.055,2.4);
    }

    private static int expectedCode(int x,int y,int c,float phase) {
        double p=x-4.0*phase;
        int left=(int)Math.floor(p);
        double f=p-left;
        double linear=decodeCode(channel(left,y,c))*(1-f)+decodeCode(channel(left+1,y,c))*f;
        double encoded=linear<=.0031308?12.92*linear:1.055*Math.pow(linear,1.0/2.4)-.055;
        return (int)Math.round(255*encoded);
    }

    /** Explicit offscreen learned mode, not a live-device or latency qualification.
     * Same factory, model loader, timing admission, pair reuse and reconstruction as
     * the research renderer. No fallback is accepted as learned output.
     */
    static String runLearned(AssetManager assets,AssetManager testAssets,Consumer<String> stage) throws Exception {
        final int w=64,h=64;
        final long relaxed=2_000_000_000L;
        byte[] model=learnedModel(testAssets),digest=learnedDigest();
        StringBuilder report=new StringBuilder();
        try(GlContext context=new GlContext(GlContext.SDR,false)){
            int[] limit=new int[1],units=new int[1];
            glGetIntegerv(GL_MAX_TEXTURE_SIZE,limit,0);
            glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS,units,0);
            check("Learned GPU caps");
            // Refine radius covers the whole +/-4 displacement domain even if
            // the coarse luma prior is inaccurate; only this tiny diagnostic uses it.
            EngineQualityPolicy.Settings quality=new EngineQualityPolicy.Settings(
                    "learned-probe",1,8,4,4,8,1,1.5f,.04f,.22f);
            EngineGpuFrameMemoryPlan plan=EngineGpuFrameMemoryPlan.create(w,h,
                    quality.pyramidLevels,quality.preferredTileSize,limit[0],w*h,
                    BUDGET-12L*w*h);
            require(plan.tileSize==8,"Learned probe geometry changed");
            int[] textures=new int[3];glGenTextures(3,textures,0);
            for(int tex:textures)require(tex!=0,"Learned texture allocation");
            ByteBuffer bytes=ByteBuffer.allocateDirect(w*h*4);
            source(textures[0],w,h,0,bytes);source(textures[1],w,h,4,bytes);
            GlTextureState ts=new GlTextureState(units[0]);
            GlProgramState ps=new GlProgramState();
            GlFramebufferState fs=new GlFramebufferState();
            GlUniformState.Counters counters=new GlUniformState.Counters();
            stage.accept("learned_shader_compile");
            int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"triangle.vert");
            String color=GlProgram.load(assets,"color.glsl");
            String[] names={"luma.frag","engine_pyramid.frag","engine_flow.frag","engine_consistency.frag","engine_reconstruct.frag"};
            GlProgram[] programs=new GlProgram[names.length];
            for(int i=0;i<names.length;i++)
                programs[i]=new GlProgram(assets,vertex,color,names[i],ts,ps,counters,i==2);
            int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,
                    "#version 300 es\nprecision highp float;\nuniform sampler2D image;\nout vec4 color;\nvoid main(){color=texelFetch(image,ivec2(gl_FragCoord.xy),0);}",
                    "Learned validation copy");
            int copy=glCreateProgram();glAttachShader(copy,vertex);glAttachShader(copy,fragment);glLinkProgram(copy);
            int[] linked=new int[1];glGetProgramiv(copy,GL_LINK_STATUS,linked,0);
            require(linked[0]!=0,"Learned validation copy link");
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,textures[2]);
            glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
            int[] fbo=new int[1];glGenFramebuffers(1,fbo,0);require(fbo[0]!=0,"Learned validation FBO");
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,textures[2],0);
            require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Learned validation framebuffer");
            ts.invalidateAll();fs.invalidateAll();ps.invalidateAll();
            try(EngineGpuFramePipeline pipeline=EngineGpuFramePipelineFactory.create(context,plan,
                    programs[0],programs[1],programs[2],programs[3],programs[4],ts,fs,limit[0],1L)){
                pipeline.configureLearnedMotionResearch(model,digest);
                int warm=0;
                while(warm<16&&!pipeline.timingReady()){
                    stage.accept("learned_calibration");
                    pipeline.calibratePairAndDiscardSynthetic(textures[0],textures[1],quality,.5f);
                    completed(context);warm++;
                }
                require(pipeline.timingReady(),"Learned timing not ready");
                float[] phases={.25f,1f/3f,.5f,2f/3f,.75f};
                for(int i=0;i<phases.length;i++){
                    float phase=phases[i];
                    stage.accept("learned_phase_"+i);
                    long now=System.nanoTime();
                    EngineGpuFramePipeline.Result result=pipeline.buildRealtime(now,now+relaxed,now,relaxed,
                            1_000_000L,1_000_000L,textures[0],textures[1],1L,2L,quality,phase);
                    require(result.syntheticOutputReady(),"Learned phase refused: "+result.reason());
                    require(result.pairAnalysisReused()==(i>0),"Learned pair reuse mismatch");
                    int generated=result.outputTexture();
                    require(completed(context)<=now+relaxed,"Learned phase completion exceeded diagnostic budget");
                    copyHash(generated,fbo[0],copy,w,h,bytes);
                    long error=0,nearest=0,count=0;
                    int maxError=0;
                    for(int y=16;y<h-16;y++)for(int x=16;x<w-16;x++){
                        int index=4*(y*w+x);require((bytes.get(index+3)&255)==255,"Learned invalid alpha");
                        for(int c=0;c<3;c++){
                            int expected=expectedCode(x,y,c,phase);
                            int e=Math.abs((bytes.get(index+c)&255)-expected);
                            error+=e;maxError=Math.max(maxError,e);
                            nearest+=Math.abs(channel(x-(phase<.5f?0:4),y,c)-expected);count++;
                        }
                    }
                    // Distinguish real synthesis from simply copying a source.
                    require(count>0&&nearest>0&&error<nearest,"Learned output did not improve on nearest source");
                    report.append("MOTIONFG_LEARNED_PHASE: phase=").append(phase)
                            .append(" mae=").append((double)error/count).append(" max_code_error=").append(maxError)
                            .append(" nearest_mae=").append((double)nearest/count)
                            .append(" reused=").append(i>0).append('\n');
                    ts.invalidateAll();fs.invalidateAll();ps.invalidateAll();
                }
            }
            report.append("MOTIONFG_LEARNED_GPU: PASS phases=5 scope=offscreen-only renderer=")
                    .append(glGetString(GL_RENDERER)).append('\n');
        }
        return report.toString();
    }

    static String run(AssetManager assets,boolean nativeQuality,Consumer<String> progress) throws Exception {
        StringBuilder report=new StringBuilder();int complete=0;
        for(int[] size:new int[][]{{640,360},{1280,720},{1920,1080}}) {
            String geometry="full "+size[0]+"x"+size[1]+" ";
            Consumer<String> stage=name->progress.accept(geometry+name);
            stage.accept("context_begin");
            // New context per geometry: no stale timing, texture, program or query state.
            try(GlContext context=new GlContext(GlContext.SDR,false)) {
                String row=one(context,assets,size[0],size[1],nativeQuality,stage);
                report.append(row).append('\n');
                if(row.contains(" status=OUTPUT_VERIFIED "))complete++;
                stage.accept("context_close_begin");
            }
            stage.accept("geometry_complete");
        }
        report.append(EngineSpatialSrGpuProbe.run(assets)).append('\n');
        report.append(EngineTemporalSrGpuProbe.run(assets)).append('\n');
        report.append(EngineTemporalSrGpuFlowProbe.run(assets)).append('\n');
        return report.append("MOTIONFG_FULL_GPU: groups=3 verified_outputs=").append(complete)
                .append(" scope=offscreen-only\n").toString();
    }
    private static String one(GlContext context,AssetManager assets,int w,int h,boolean nativeQuality,Consumer<String> stage) throws Exception {
        String prefix="MOTIONFG_FULL_GPU: size="+w+"x"+h+" profile="+(nativeQuality?"native":"performance");
        stage.accept("caps_begin");
        int[] limit=new int[1],units=new int[1];
        glGetIntegerv(GL_MAX_TEXTURE_SIZE,limit,0);glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS,units,0);
        check("Full GPU caps");
        EngineQualityPolicy.Settings quality=EngineQualityPolicy.forProfile(nativeQuality?CaptureProfile.NATIVE:CaptureProfile.PERFORMANCE);
        EngineGpuFrameMemoryPlan plan;
        long sourceAndReadbackBytes=12L*w*h; // two RGBA8 sources + RGBA8 validation target
        try {
            plan=EngineGpuFrameMemoryPlan.create(w,h,quality.pyramidLevels,quality.preferredTileSize,
                    limit[0],(long)w*h,BUDGET-sourceAndReadbackBytes);
        } catch(IllegalArgumentException incompatible) {return prefix+" status=MEMORY_OR_TEXTURE_LIMIT";}
        String memory=" estimated_texture_bytes="+(plan.totalBytes+sourceAndReadbackBytes)
                +" tile="+plan.tileSize+" levels="+plan.pyramidPlan.levelCount();
        stage.accept("source_begin");
        int[] textures=new int[3];glGenTextures(3,textures,0);
        for(int texture:textures)require(texture!=0,"Texture allocation");
        ByteBuffer bytes=ByteBuffer.allocateDirect(w*h*4);
        source(textures[0],w,h,0,bytes);source(textures[1],w,h,8,bytes);
        GlTextureState textureState=new GlTextureState(units[0]);
        GlProgramState programState=new GlProgramState();
        GlFramebufferState framebufferState=new GlFramebufferState();framebufferState.invalidateAll();
        GlUniformState.Counters counters=new GlUniformState.Counters();
        stage.accept("shader_compile_begin");
        int vertex=GlProgram.compile(GL_VERTEX_SHADER,GlProgram.load(assets,"triangle.vert"),"triangle.vert");
        String color=GlProgram.load(assets,"color.glsl");
        GlProgram[] programs=new GlProgram[5];
        String[] names={"luma.frag","engine_pyramid.frag","engine_flow.frag","engine_consistency.frag","engine_reconstruct.frag"};
        for(int i=0;i<names.length;i++)programs[i]=new GlProgram(assets,vertex,color,names[i],textureState,programState,counters);
        stage.accept("pipeline_create_begin");
        try(EngineGpuFramePipeline pipeline=EngineGpuFramePipelineFactory.create(context,plan,
                programs[0],programs[1],programs[2],programs[3],programs[4],
                textureState,framebufferState,limit[0],1L)) {
            stage.accept("calibration_begin");
            int warm=0;
            while(warm<16&&!pipeline.timingReady()) {
                stage.accept("calibration_submit");
                pipeline.calibratePairAndDiscardSynthetic(textures[0],textures[1],quality,.5f);
                stage.accept("calibration_fence");
                completed(context);warm++;
            }
            if(!pipeline.timingReady())return prefix+memory+" warmups="+warm+" status=TIMING_NOT_READY";
            stage.accept("budget_trials_begin");
            long[] budgets={8_333_333L,16_666_667L,33_333_333L};
            StringBuilder timing=new StringBuilder();
            for(long budget:budgets) {
                stage.accept("budget_trial_begin");
                long start=System.nanoTime();
                EngineGpuFramePipeline.Result result=pipeline.buildRealtime(start,start+budget,start,100_000_000L,
                        1_000_000L,1_000_000L,textures[0],textures[1],quality,.5f);
                boolean admitted=result.syntheticOutputReady();
                String reason=result.reason().name();
                long cost=result.estimatedWorkNanos();
                long done=completed(context);
                timing.append(" budget_ns=").append(budget).append(",admitted=").append(admitted)
                        .append(",reason=").append(reason).append(",estimate_ns=").append(cost)
                        .append(",submit_to_observed_fence_ns=").append(done-start)
                        .append(",within_budget=").append(admitted&&done<=start+budget);
            }
            // Relaxed diagnostic deadline, not a real-time claim.
            stage.accept("relaxed_output_begin");
            long now=System.nanoTime();
            EngineGpuFramePipeline.Result output=pipeline.buildRealtime(now,now+2_000_000_000L,now,2_000_000_000L,
                    1_000_000L,1_000_000L,textures[0],textures[1],1L,2L,quality,.5f);
            require(!output.pairAnalysisReused(),"Initial tagged output must build the full pair");
            int generated=output.outputTexture();
            long done=completed(context);
            if(generated==0||done>now+2_000_000_000L)
                return prefix+memory+" warmups="+warm+" status=NO_RELAXED_OUTPUT "+timing;
            EngineGpuFramePipeline.SrMotion srMotion=pipeline.spatialHistoryMotion(
                    textures[0],textures[1],1L,2L);
            require(srMotion!=null,"SR must borrow the exact prepared genuine pair");
            require(srMotion.reverse!=0&&srMotion.mask!=0&&srMotion.reverse!=srMotion.mask
                    &&glIsTexture(srMotion.reverse)&&glIsTexture(srMotion.mask),"Invalid borrowed SR textures");
            require(srMotion.tile==plan.tileSize&&srMotion.range==Math.max(1,quality.maxBaseDisplacement)
                    &&(srMotion.encoding==0||srMotion.encoding==1),"SR flow metadata mismatch");
            require(pipeline.spatialHistoryMotion(textures[1],textures[0],1L,2L)==null
                    &&pipeline.spatialHistoryMotion(textures[0],textures[0],1L,2L)==null
                    &&pipeline.spatialHistoryMotion(textures[0],textures[1],2L,3L)==null
                    &&pipeline.spatialHistoryMotion(textures[0],textures[1],1L,3L)==null
                    &&pipeline.spatialHistoryMotion(textures[0],textures[1],0L,1L)==null,
                    "SR admitted wrong texture or capture identity");
            check("SR borrowed flow and mask identity");
            // Convert even RGBA16F output through an explicit RGBA8 color target, rather
            // than assuming a driver-specific half-float framebuffer read format.
            stage.accept("validation_copy_begin");
            int fragment=GlProgram.compile(GL_FRAGMENT_SHADER,
                    "#version 300 es\nprecision highp float;\nuniform sampler2D image;\nout vec4 color;\nvoid main(){color=texelFetch(image,ivec2(gl_FragCoord.xy),0);}",
                    "full GPU validation copy");
            int copy=glCreateProgram();glAttachShader(copy,vertex);glAttachShader(copy,fragment);glLinkProgram(copy);
            int[] linked=new int[1];glGetProgramiv(copy,GL_LINK_STATUS,linked,0);
            require(linked[0]!=0,"Validation copy link");
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,textures[2]);
            glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
            int[] fbo=new int[1];glGenFramebuffers(1,fbo,0);require(fbo[0]!=0,"Validation FBO");
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[0]);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,textures[2],0);
            require(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Validation framebuffer");
            glViewport(0,0,w,h);glUseProgram(copy);glBindTexture(GL_TEXTURE_2D,generated);
            glUniform1i(glGetUniformLocation(copy,"image"),0);glDrawArrays(GL_TRIANGLES,0,3);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glPixelStorei(GL_PACK_ALIGNMENT,1);
            glPixelStorei(GL_PACK_ROW_LENGTH,0);glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);
            stage.accept("validation_readback_begin");
            bytes.clear();glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,bytes);check("Full GPU validation readback");
            String ssim=w==640&&h==360?translatedSsim(bytes,w,h,4):"";
            stage.accept("validation_scan_begin");
            long error=0,nearest=0,count=0,nonzero=0;
            for(int y=0;y<h;y++)for(int x=16;x<w-16;x++) {
                int i=4*(y*w+x);require((bytes.get(i+3)&255)==255,"Invalid alpha");
                for(int c=0;c<3;c++) {
                    int actual=bytes.get(i+c)&255,expected=channel(x-4,y,c);
                    error+=Math.abs(actual-expected);nearest+=Math.abs(channel(x-8,y,c)-expected);count++;
                    if(actual!=0)nonzero++;
                }
            }
            require(count>0&&nonzero>0,"Empty generated output");
            // New phase on the same pair must reuse its analysis. Force a full rebuild
            // of that exact phase by changing the capture ID without changing pixels.
            // Compare all RGBA8 bytes via SHA-256; no loosened quality tolerance.
            textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
            stage.accept("pair_reuse_submit");
            now=System.nanoTime();
            EngineGpuFramePipeline.Result reused=pipeline.buildRealtime(now,now+2_000_000_000L,now,2_000_000_000L,
                    1_000_000L,1_000_000L,textures[0],textures[1],1L,2L,quality,.25f);
            require(reused.syntheticOutputReady()&&reused.pairAnalysisReused(),"Expected same-pair analysis reuse");
            EngineGpuFramePipeline.SrMotion reusedSr=pipeline.spatialHistoryMotion(textures[0],textures[1],1L,2L);
            require(reusedSr!=null&&reusedSr.reverse==srMotion.reverse&&reusedSr.mask==srMotion.mask
                    &&reusedSr.tile==srMotion.tile&&reusedSr.range==srMotion.range
                    &&reusedSr.encoding==srMotion.encoding,"SR same-pair handle reuse mismatch");
            int reusedTexture=reused.outputTexture();
            completed(context);
            byte[] reusedHash=copyHash(reusedTexture,fbo[0],copy,w,h,bytes);
            if(w==640&&h==360)ssim+=translatedSsim(bytes,w,h,2);
            textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
            stage.accept("pair_rebuild_submit");
            now=System.nanoTime();
            EngineGpuFramePipeline.Result rebuilt=pipeline.buildRealtime(now,now+2_000_000_000L,now,2_000_000_000L,
                    1_000_000L,1_000_000L,textures[0],textures[1],1L,3L,quality,.25f);
            require(rebuilt.syntheticOutputReady()&&!rebuilt.pairAnalysisReused(),"Changed frame ID must rebuild analysis");
            int rebuiltTexture=rebuilt.outputTexture();
            completed(context);
            require(Arrays.equals(reusedHash,copyHash(rebuiltTexture,fbo[0],copy,w,h,bytes)),
                    "Cached and rebuilt phase RGBA8 hashes differ");
            stage.accept("pair_parity_verified");
            require(pipeline.spatialHistoryMotion(textures[0],textures[1],1L,2L)==null
                    &&pipeline.spatialHistoryMotion(textures[0],textures[1],1L,3L)==null,
                    "SR admitted stale or nonadjacent genuine pair");
            String preparedBudget = "";
            if (w == 640 && h == 360) {
                textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
                // This exclusive offscreen context can prove zero preceding queue debt:
                // fence covers every preceding command, with no rendering before admission.
                completed(context);
                long start=System.nanoTime();
                EngineGpuFramePipeline.Result miss=pipeline.buildPreparedForDiagnostic(
                        start+2_000_000_000L,start,2_000_000_000L,0L,
                        textures[0],textures[1],1L,4L,quality,.25f);
                require(!miss.syntheticOutputReady(),"Wrong capture identity admitted");
                if (!pipeline.diagnosticPreparedTimersSupported()) {
                    EngineGpuFramePipeline.Result unsupported=pipeline.buildPreparedForDiagnostic(
                            start+2_000_000_000L,start,2_000_000_000L,0L,
                            textures[0],textures[1],1L,3L,quality,.25f);
                    require(!unsupported.syntheticOutputReady(),"Aggregate-only driver admitted reduced cost");
                    preparedBudget = " prepared_budget=UNSUPPORTED,estimate_ns=0,observed_fence_ns=0";
                    stage.accept("prepared_budget_unsupported");
                } else {
                    // Warm distinct retained reconstruction measurements using the original full gate.
                    for(int i=0;i<12;i++) {
                        stage.accept("prepared_budget_warmup");
                        start=System.nanoTime();
                        EngineGpuFramePipeline.Result sample=pipeline.buildRealtime(start,start+2_000_000_000L,
                                start,2_000_000_000L,1_000_000L,1_000_000L,
                                textures[0],textures[1],1L,3L,quality,.25f);
                        require(sample.syntheticOutputReady()&&sample.pairAnalysisReused(),"Retained timing warm-up failed");
                        completed(context);
                    }
                    start=System.nanoTime();
                    EngineGpuFramePipeline.Result unknown=pipeline.buildPreparedForDiagnostic(
                            start+2_000_000_000L,start,2_000_000_000L,-1L,
                            textures[0],textures[1],1L,3L,quality,.25f);
                    require(!unknown.syntheticOutputReady(),"Unknown preceding queue debt admitted");
                    // Disjoint/stalled/insufficient timer samples must be reported, not bypassed.
                    start=System.nanoTime();
                    EngineGpuFramePipeline.Result reduced=pipeline.buildPreparedForDiagnostic(
                            start+2_000_000_000L,start,2_000_000_000L,0L,
                            textures[0],textures[1],1L,3L,quality,.25f);
                    if (reduced.reason()==EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP) {
                        preparedBudget = " prepared_budget=TIMING_NOT_READY,estimate_ns=0,observed_fence_ns=0";
                        stage.accept("prepared_budget_timing_not_ready");
                    } else {
                        require(reduced.syntheticOutputReady()&&reduced.pairAnalysisReused(),"Reduced diagnostic admission failed");
                        long reducedEstimate=reduced.estimatedWorkNanos();
                        int reducedTexture=reduced.outputTexture();
                        long end=completed(context);
                        require(end<=start+2_000_000_000L,"Reduced diagnostic completion exceeded relaxed deadline");
                        require(Arrays.equals(reusedHash,copyHash(reducedTexture,fbo[0],copy,w,h,bytes)),
                                "Reduced admission output differs from full rebuild");
                        preparedBudget = " prepared_budget=PARITY_VERIFIED,estimate_ns="+reducedEstimate
                                +",observed_fence_ns="+(end-start);
                        stage.accept("prepared_budget_parity_verified");
                    }
                }
            }
            // Exercise a nonvacuous reset only at the smallest geometry, after
            // the existing timing trials: no change to production or measured trials.
            String srReset="NOT_RUN_GEOMETRY";
            if(w==640&&h==360){
                textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
                completed(context);
                now=System.nanoTime();
                EngineGpuFramePipeline.Result resetControl=pipeline.buildRealtime(now,now+2_000_000_000L,
                        now,2_000_000_000L,1_000_000L,1_000_000L,
                        textures[0],textures[1],2L,3L,quality,.5f);
                require(resetControl.syntheticOutputReady(),"SR reset positive control unavailable");
                completed(context);
                require(pipeline.spatialHistoryMotion(textures[0],textures[1],2L,3L)!=null,
                        "SR reset requires admitted adjacent pair");
                pipeline.resetSpatialHistoryMotion();
                require(pipeline.spatialHistoryMotion(textures[0],textures[1],2L,3L)==null,
                        "SR history still admitted after reset");
                srReset="PASS";
            }
            String cut="";
            if(w==640&&h==360){
                stage.accept("late_translation_golden");
                textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
                long tick=System.nanoTime();
                EngineGpuFramePipeline.Result late=pipeline.buildRealtime(tick,tick+2_000_000_000L,tick,
                        2_000_000_000L,1_000_000L,1_000_000L,textures[0],textures[1],2L,3L,quality,.75f);
                require(late.syntheticOutputReady(),"Missing late translation phase");
                completed(context);
                copyHash(late.outputTexture(),fbo[0],copy,w,h,bytes);
                ssim+=translatedSsim(bytes,w,h,6);
                stage.accept("low_contrast_cut_diagnostic");
                cut=cutEvidence(context,pipeline,quality,textures,fbo[0],copy,w,h,bytes,
                        textureState,framebufferState,programState);
                stage.accept("layered_occlusion_diagnostic");
                cut+=layeredEdges(context,pipeline,quality,textures,fbo[0],copy,w,h,bytes,
                        textureState,framebufferState,programState);
                stage.accept("scripted_contrast_cut");
                cut+=scriptedCut(context,pipeline,quality,textures,fbo[0],copy,w,h,bytes,
                        textureState,framebufferState,programState);
            }
            // No quality threshold: report error relative to known translated midpoint and nearest input.
            textureState.invalidateAll();framebufferState.invalidateAll();programState.invalidateAll();
            return prefix+memory+" warmups="+warm+" status=OUTPUT_VERIFIED midpoint_mae="+(double)error/count
                    +" nearest_mae="+(double)nearest/count+" "+timing+preparedBudget
                    +"\nMOTIONFG_SR_MOTION_IDENTITY: size="+w+"x"+h+" identity=PASS reset="+srReset+" scope=offscreen-only"+cut+ssim;
        }
        // All caller-owned GL names/programs are reclaimed with this dedicated context.
    }
}
