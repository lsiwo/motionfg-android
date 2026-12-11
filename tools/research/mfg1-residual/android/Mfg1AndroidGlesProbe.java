package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Random;

/** Actual Android GLES execution on an isolated instrumentation thread.
 * Synthetic coefficients; parity only, not model approval or timing qualification. */
final class Mfg1AndroidGlesProbe {
    private static Mfg1RgbCaptureSource.Observation[] capturePair() throws Exception {
        // Actual GL_RGBA8 texture -> PBO/fence -> typed RGB capture. This
        // is an offscreen fixture, not device screen acquisition.
        int width=16,height=12;
        Mfg1RgbCaptureSource.Observation[] pair=new Mfg1RgbCaptureSource.Observation[2];
        short[][] expected=new short[2][width*height*3];
        try(GlContext context=new GlContext(GlContext.SDR,false)){
            int[] textures=new int[2];
            android.opengl.GLES30.glGenTextures(2,textures,0);
            try(Mfg1RgbCaptureSource source=new Mfg1RgbCaptureSource(context,3,width,height,
                    EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709)){
                for(int j=0;j<2;j++){
                    java.nio.ByteBuffer rgba=java.nio.ByteBuffer.allocateDirect(width*height*4);
                    for(int y=0;y<height;y++)for(int x=0;x<width;x++){
                        int i=y*width+x,k=Math.max(0,x-2*j);
                        for(int c=0;c<3;c++){
                            int v=(k*43+y*71+k*y*19+c*83)&255;
                            expected[j][3*i+c]=(short)v;rgba.put((byte)v);
                        }
                        rgba.put((byte)255);
                    }
                    rgba.flip();
                    android.opengl.GLES30.glBindTexture(android.opengl.GLES30.GL_TEXTURE_2D,textures[j]);
                    android.opengl.GLES30.glTexStorage2D(android.opengl.GLES30.GL_TEXTURE_2D,1,
                            android.opengl.GLES30.GL_RGBA8,width,height);
                    android.opengl.GLES30.glTexSubImage2D(android.opengl.GLES30.GL_TEXTURE_2D,0,0,0,width,height,
                            android.opengl.GLES30.GL_RGBA,android.opengl.GLES30.GL_UNSIGNED_BYTE,rgba);
                    GlContext.checkGlError(android.opengl.GLES30.glGetError(),"MFG1 capture fixture upload");
                    if(!source.submit(textures[j],j,1+j*33_000_000L))
                        throw new AssertionError("MFG1 capture ring full");
                }
                long start=System.nanoTime();
                while((pair[0]==null||pair[1]==null)&&System.nanoTime()-start<2_000_000_000L){
                    for(Mfg1RgbCaptureSource.Observation observation:source.poll()){
                        if(observation.sequence<0||observation.sequence>1||pair[(int)observation.sequence]!=null)
                            throw new AssertionError("MFG1 capture identity");
                        pair[(int)observation.sequence]=observation;
                    }
                    if(pair[0]==null||pair[1]==null)Thread.sleep(1);
                }
                for(int j=0;j<2;j++)if(pair[j]==null||!java.util.Arrays.equals(expected[j],pair[j].copyRgb()))
                    throw new AssertionError("MFG1 capture color or row order");
            }finally{
                if(!context.isContextLost())android.opengl.GLES30.glDeleteTextures(2,textures,0);
            }
        }
        return pair;
    }
    static String run() throws Exception {
        Mfg1RgbCaptureSource.Observation[] captured=capturePair();
        int count=0; double maximum=0;
        try (Mfg1AndroidGlesTransport transport=new Mfg1AndroidGlesTransport(4096,2_000_000_000L)) {
            Mfg1GlesBatchBridge bridge=new Mfg1GlesBatchBridge(transport,4096);
            for(EngineModelCatalog.Contract c:EngineModelCatalog.Contract.values()) {
                Random random=new Random(64177+c.ordinal());
                ByteBuffer raw=ByteBuffer.allocate(EngineNeuralFusionReference.MODEL_BYTES)
                        .putInt(0x4d464731).put((byte)c.kind.id);
                for(int i=0;i<225;i++)raw.putDouble(2*random.nextDouble()-1);
                EngineModelCatalog.Approval model=EngineModelCatalog.research(new EngineModelCatalog.Pin(c,
                        MessageDigest.getInstance("SHA-256").digest(raw.array()),"Android synthetic fixture")).open(c,raw.array());
                for(int n:new int[]{1,257,4096}) {
                    double[][] x=new double[n][12]; double[] p=new double[n];
                    for(int i=0;i<n;i++) {
                        for(int k=0;k<12;k++)x[i][k]=random.nextDouble();
                        p[i]=0.001+0.998*random.nextDouble();
                    }
                    double[] reference=EngineInferenceWorker.packedFloatResearchProvider().predict(model.model(),x,p,()->true);
                    double[] actual=bridge.predict(model.model(),x,p,()->true);
                    if(actual==null||actual.length!=n) throw new AssertionError("MFG1 result length");
                    for(int i=0;i<n;i++) {
                        double error=Math.abs(reference[i]-actual[i]);
                        if(!Double.isFinite(error)||error>1e-5)throw new AssertionError("MFG1 FP32 parity: "+error);
                        maximum=Math.max(maximum,error);
                    }
                    count+=n;
                }
            }
            // Exercise the real frame feature producer and reconstruction, not
            // an invented gather tensor. A separate fixture keeps the same model
            // and frames for CPU FP64, packed CPU FP32 and GLES.
            EngineModelCatalog.Contract fg=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
            Random frames=new Random(64179);
            ByteBuffer checkpoint=ByteBuffer.allocate(EngineNeuralFusionReference.MODEL_BYTES)
                    .putInt(0x4d464731).put((byte)fg.kind.id);
            for(int i=0;i<225;i++)checkpoint.putDouble(.5*(2*frames.nextDouble()-1));
            EngineModelCatalog.Approval approval=EngineModelCatalog.research(new EngineModelCatalog.Pin(fg,
                    MessageDigest.getInstance("SHA-256").digest(checkpoint.array()),"frame fixture")).open(fg,checkpoint.array());
            int frameCount=0,changedPixels=0;
            for(int[] size:new int[][]{{16,12},{48,32},{64,64}}){
                int width=size[0],height=size[1],n=width*height;
                byte[] a=new byte[n],b=new byte[n];
                frames.nextBytes(a);
                for(int i=0;i<n;i++)b[i]=a[i/width*width+Math.max(0,i%width-2)];
                for(int y=height/4;y<height/2;y++)
                    for(int x=width/3;x<width/2;x++)b[y*width+x]=(byte)219;
                EngineNeuralFgFrameReference.Pair pair=EngineNeuralFgFrameReference.prepare(a,b,width,height);
                for(double phase:new double[]{.25,.5,.75}){
                    byte[] cpu=pair.render(phase,33_000_000L,false,approval);
                    byte[] packed=pair.renderWithResearchProvider(phase,33_000_000L,false,approval,
                            EngineInferenceWorker.packedFloatResearchProvider(),()->true);
                    java.util.concurrent.atomic.AtomicInteger batches=new java.util.concurrent.atomic.AtomicInteger();
                    byte[] gpu=pair.renderWithResearchProvider(phase,33_000_000L,false,approval,
                            (m,x,p,current)->{batches.incrementAndGet();return bridge.predict(m,x,p,current);},()->true);
                    byte[] analytic=pair.render(phase,33_000_000L,false,null);
                    if(gpu==null||packed==null||batches.get()!=1||gpu.length!=n)
                        throw new AssertionError("FG frame batch missing");
                    for(int i=0;i<n;i++){
                        if(Math.abs((cpu[i]&255)-(gpu[i]&255))>1
                                ||Math.abs((packed[i]&255)-(gpu[i]&255))>1)
                            throw new AssertionError("FG frame parity at "+i);
                        if(gpu[i]!=analytic[i])changedPixels++;
                    }
                    frameCount++;
                }
                EngineInferenceWorker.BatchProvider forbidden=(m,x,p,current)->{throw new AssertionError("Fallback invoked provider");};
                if(!java.util.Arrays.equals(a,pair.renderWithResearchProvider(0,1,false,approval,forbidden,()->true))
                        ||!java.util.Arrays.equals(b,pair.renderWithResearchProvider(.5,1,true,approval,forbidden,()->true))
                        ||pair.renderWithResearchProvider(.5,1,false,approval,forbidden,()->false)!=null)
                    throw new AssertionError("FG fallback/cancellation");
                boolean rejected=false;
                try {
                    pair.renderWithResearchProvider(.5,33_000_000L,false,approval,(m,x,p,current)->new double[0],()->true);
                }catch(IllegalStateException expected){rejected=true;}
                if(!rejected)throw new AssertionError("Malformed FG output accepted");
            }
            if(frameCount!=9||changedPixels==0)throw new AssertionError("FG frame effect absent");
            android.util.Log.i("MotionFG","MOTIONFG_MFG1_FRAME: PASS frames="+frameCount+" changed_pixels="+changedPixels);
            // Exercise actual GLES reconstruction through the frame mailbox.
            // Synthetic clock checks identity and admission, not physical deadlines.
            byte[] first=new byte[192],second=new byte[192];
            frames.nextBytes(first);
            for(int i=0;i<192;i++)second[i]=first[i/16*16+Math.max(0,i%16-2)];
            try(Mfg1FrameMailbox mailbox=new Mfg1FrameMailbox(approval,bridge)){
                mailbox.advance(1,1);
                Mfg1FrameMailbox.Job job=new Mfg1FrameMailbox.Job(1,1,first,second,16,12,
                        0,33_000_000L,16_500_000L,100_000_000L,100_000_000L,
                        1_000_000L,1_000_000L,1_000_000L,1_000_000L,false);
                byte[] expected=EngineNeuralFgFrameReference.prepare(first,second,16,12)
                        .renderWithResearchProvider(.5,33_000_000L,false,approval,
                                EngineInferenceWorker.packedFloatResearchProvider(),()->true);
                if(mailbox.submit(job,34_000_000L)!=EngineInferenceGate.Reason.READY||
                        mailbox.runNext(()->35_000_000L)!=Mfg1FrameMailbox.Run.COMPLETE)
                    throw new AssertionError("MFG1 mailbox generation");
                Mfg1FrameMailbox.Frame frame=mailbox.take(36_000_000L);
                byte[] pixels=mailbox.pixelsIfCurrent(frame,36_000_000L);
                if(pixels==null||pixels.length!=expected.length||mailbox.take(36_000_000L)!=null)
                    throw new AssertionError("MFG1 mailbox lease");
                for(int i=0;i<pixels.length;i++)if(Math.abs((pixels[i]&255)-(expected[i]&255))>1)
                    throw new AssertionError("MFG1 mailbox parity");
                pixels[0]^=1;
                if(mailbox.pixelsIfCurrent(frame,36_000_000L)[0]==pixels[0])
                    throw new AssertionError("MFG1 mailbox copy");
                if(mailbox.pixelsIfCurrent(frame,100_000_000L)!=null)
                    throw new AssertionError("MFG1 expired lease");
                mailbox.advance(1,2);
                if(mailbox.pixelsIfCurrent(frame,36_000_000L)!=null||
                        mailbox.submit(job,36_000_000L)!=EngineInferenceGate.Reason.STALE)
                    throw new AssertionError("MFG1 stale identity");
            }
            android.util.Log.i("MotionFG","MOTIONFG_MFG1_MAILBOX: PASS scope=synthetic-offscreen");
            // Exercise the existing luminance-adapted RGB feature contract on GLES.
            // Independent RGB channels; not a new RGB-trained or PQ model.
            int rgbFrames=0,rgbChanged=0;
            for(int[] size:new int[][]{{16,12},{64,64}}){
                int width=size[0],height=size[1],n=width*height;
                short[] a=new short[3*n],b=new short[3*n];
                for(int i=0;i<a.length;i++)a[i]=(short)frames.nextInt(256);
                for(int i=0;i<n;i++)System.arraycopy(a,3*(i/width*width+Math.max(0,i%width-2)),b,3*i,3);
                for(int y=height/4;y<height/2;y++)for(int x=width/3;x<width/2;x++){
                    int p=3*(y*width+x);b[p]=230;b[p+1]=15;b[p+2]=97;
                }
                EngineNeuralFgFrameReference.RgbPair pair=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(
                        a,b,width,height,EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709);
                for(double phase:new double[]{.25,.5,.75}){
                    short[] scalar=pair.render(phase,33_000_000L,false,approval);
                    short[] gpu=pair.renderWithLumaResearchProvider(phase,33_000_000L,false,approval,bridge,()->true);
                    short[] analytic=pair.render(phase,33_000_000L,false);
                    if(gpu==null||gpu.length!=3*n)throw new AssertionError("RGB batch output");
                    for(int i=0;i<gpu.length;i++){
                        if(gpu[i]<0||gpu[i]>255||Math.abs(gpu[i]-scalar[i])>1)
                            throw new AssertionError("RGB channel parity at "+i);
                        if(gpu[i]!=analytic[i])rgbChanged++;
                    }
                    rgbFrames++;
                }
                EngineInferenceWorker.BatchProvider forbidden=(m,v,p,c)->{throw new AssertionError("Unexpected RGB provider");};
                if(!java.util.Arrays.equals(a,pair.renderWithLumaResearchProvider(0,1,false,approval,forbidden,()->true))
                        ||!java.util.Arrays.equals(b,pair.renderWithLumaResearchProvider(.5,1,true,approval,forbidden,()->true))
                        ||pair.renderWithLumaResearchProvider(.5,1,false,approval,forbidden,()->false)!=null)
                    throw new AssertionError("RGB fallback");
                boolean rejected=false;
                try{pair.renderWithLumaResearchProvider(.5,33_000_000L,false,approval,
                        (m,v,p,c)->new double[0],()->true);}catch(IllegalStateException expectedFailure){rejected=true;}
                if(!rejected)throw new AssertionError("RGB invalid output accepted");
            }
            EngineNeuralFgFrameReference.RgbPair pq=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(
                    new short[3],new short[3],1,1,EngineNeuralFgFrameReference.RgbTransfer.PQ_REC2020);
            boolean pqRejected=false;
            try{pq.renderWithLumaResearchProvider(.5,1,false,approval,bridge,()->true);}
            catch(IllegalArgumentException expectedFailure){pqRejected=true;}
            if(!pqRejected||rgbFrames!=6||rgbChanged==0)throw new AssertionError("RGB scope or effect");
            android.util.Log.i("MotionFG","MOTIONFG_MFG1_RGB: PASS frames="+rgbFrames+" changed_channels="+rgbChanged);
            // Exercise the same mailbox and identity gates with explicit RGB SDR.
            short[] rgbA=new short[576],rgbB=new short[576];
            for(int i=0;i<rgbA.length;i++)rgbA[i]=(short)frames.nextInt(256);
            for(int i=0;i<192;i++)System.arraycopy(rgbA,3*(i/16*16+Math.max(0,i%16-2)),rgbB,3*i,3);
            EngineNeuralFgFrameReference.RgbTransfer sdr=EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709;
            try(Mfg1FrameMailbox mailbox=new Mfg1FrameMailbox(approval,bridge)){
                mailbox.advance(2,1);
                Mfg1FrameMailbox.Job job=new Mfg1FrameMailbox.Job(2,1,rgbA,rgbB,16,12,sdr,
                        0,33_000_000L,16_500_000L,100_000_000L,100_000_000L,
                        1_000_000L,1_000_000L,1_000_000L,1_000_000L,false);
                short[] reference=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(rgbA,rgbB,16,12,sdr)
                        .renderWithLumaResearchProvider(.5,33_000_000L,false,approval,
                                EngineInferenceWorker.packedFloatResearchProvider(),()->true);
                rgbA[0]=(short)(255-rgbA[0]); // queued pair must own its input
                if(mailbox.submit(job,34_000_000L)!=EngineInferenceGate.Reason.READY||
                        mailbox.runNext(()->35_000_000L)!=Mfg1FrameMailbox.Run.COMPLETE)
                    throw new AssertionError("RGB mailbox generation");
                Mfg1FrameMailbox.Frame frame=mailbox.take(36_000_000L);
                short[] pixels=mailbox.rgbIfCurrent(frame,36_000_000L);
                if(frame==null||frame.transfer!=sdr||pixels==null||pixels.length!=reference.length||
                        mailbox.pixelsIfCurrent(frame,36_000_000L)!=null)
                    throw new AssertionError("RGB typed lease");
                for(int i=0;i<pixels.length;i++)if(Math.abs(pixels[i]-reference[i])>1)
                    throw new AssertionError("RGB mailbox parity");
                pixels[0]^=1;
                if(mailbox.rgbIfCurrent(frame,36_000_000L)[0]==pixels[0]||
                        mailbox.rgbIfCurrent(frame,100_000_000L)!=null)
                    throw new AssertionError("RGB lease ownership or expiry");
                mailbox.advance(2,2);
                if(mailbox.rgbIfCurrent(frame,36_000_000L)!=null)
                    throw new AssertionError("RGB stale lease");
                boolean rejected=false;
                try{new Mfg1FrameMailbox.Job(2,2,rgbA,rgbB,16,12,
                        EngineNeuralFgFrameReference.RgbTransfer.PQ_REC2020,
                        0,33_000_000L,16_500_000L,100_000_000L,100_000_000L,
                        1,1,1,1,false);}catch(IllegalArgumentException expected){rejected=true;}
                if(!rejected)throw new AssertionError("PQ admitted to RGB SDR mailbox");
            }
            android.util.Log.i("MotionFG","MOTIONFG_MFG1_RGB_MAILBOX: PASS scope=synthetic-offscreen");
            // Use the captured bytes and metadata, not direct fixture arrays,
            // through the existing typed frame mailbox and neural GLES transport.
            try(Mfg1FrameMailbox mailbox=new Mfg1FrameMailbox(approval,bridge)){
                mailbox.advance(captured[1].generation,captured[1].sequence);
                Mfg1FrameMailbox.Job job=Mfg1RgbCaptureSource.job(captured[0],captured[1],
                        16_500_001L,100_000_001L,100_000_000L,1,1,1,1,false);
                short[] expected=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(
                        captured[0].copyRgb(),captured[1].copyRgb(),16,12,captured[1].transfer)
                        .renderWithLumaResearchProvider(.5,33_000_000L,false,approval,
                                EngineInferenceWorker.packedFloatResearchProvider(),()->true);
                if(mailbox.submit(job,34_000_000L)!=EngineInferenceGate.Reason.READY||
                        mailbox.runNext(()->35_000_000L)!=Mfg1FrameMailbox.Run.COMPLETE)
                    throw new AssertionError("Captured MFG1 job failed");
                Mfg1FrameMailbox.Frame result=mailbox.take(36_000_000L);
                short[] actual=mailbox.rgbIfCurrent(result,36_000_000L);
                if(actual==null||actual.length!=expected.length)throw new AssertionError("Captured MFG1 output missing");
                for(int i=0;i<actual.length;i++)if(Math.abs(actual[i]-expected[i])>1)
                    throw new AssertionError("Captured MFG1 output parity");
            }
            android.util.Log.i("MotionFG","MOTIONFG_MFG1_CAPTURE: PASS scope=offscreen-rgba8-pbo");
            // Pre-submission cancellation leaves resources reusable. Cancellation
            // after draw retires the dedicated context and rejects further work.
            float[] x=new float[12],w=new float[228];
            if(transport.execute(1,x,w,()->false)!=null)throw new AssertionError("Early cancellation");
            if(transport.execute(1,x,w,()->true)==null)throw new AssertionError("Early cancellation poisoned context");
            java.util.concurrent.atomic.AtomicInteger checks=new java.util.concurrent.atomic.AtomicInteger();
            if(transport.execute(1,x,w,()->checks.getAndIncrement()==0)!=null)
                throw new AssertionError("Late cancellation published output");
            boolean refused=false;
            try { transport.execute(1,x,w,()->true); } catch(IllegalStateException expected) { refused=true; }
            if(!refused)throw new AssertionError("Retired context reused");
        } catch(Mfg1AndroidGlesTransport.Unsupported unsupported) {
            return "MOTIONFG_MFG1_ANDROID: UNSUPPORTED "+unsupported.getMessage()+"\n";
        }
        // The previous transport has been closed before creating a new owner.
        // Cancellation after submission must retire it, never retry the same work.
        try(Mfg1AndroidGlesOwner owner=new Mfg1AndroidGlesOwner(16,2_000_000_000L,2,0)){
            float[] x=new float[12],w=new float[228];
            if(owner.execute(1,x,w,()->false)!=null||owner.contextAttempts()!=0)
                throw new AssertionError("Cancelled owner allocated context");
            float[] first=owner.execute(1,x,w,()->true);
            if(first==null||first.length!=4||first[0]!=0||first[3]!=1||owner.contextAttempts()!=1)
                throw new AssertionError("Owner first context");
            java.util.concurrent.atomic.AtomicInteger checks=new java.util.concurrent.atomic.AtomicInteger();
            // owner precheck, owner post-init check, transport precheck, then fence poll.
            if(owner.execute(1,x,w,()->checks.getAndIncrement()<3)!=null||owner.contextAttempts()!=1)
                throw new AssertionError("Owner cancellation or same-job retry");
            float[] recovered=owner.execute(1,x,w,()->true);
            if(recovered==null||recovered[0]!=0||recovered[3]!=1||owner.contextAttempts()!=2)
                throw new AssertionError("Owner recovery");
            checks.set(0);
            if(owner.execute(1,x,w,()->checks.getAndIncrement()<3)!=null||!owner.unavailable())
                throw new AssertionError("Owner retirement limit");
            boolean refused=false;
            try{owner.execute(1,x,w,()->true);}catch(IllegalStateException expected){refused=true;}
            if(!refused||owner.contextAttempts()!=2)throw new AssertionError("Owner exceeded context limit");
        }
        android.util.Log.i("MotionFG","MOTIONFG_MFG1_OWNER: PASS contexts=2 scope=offscreen-recovery");
        // Complete captured-pair path on a separate persistent GPU worker.
        // Fixed logical clock for deterministic admission, not timing evidence.
        EngineModelCatalog.Contract workerContract=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
        ByteBuffer workerModel=ByteBuffer.allocate(EngineNeuralFusionReference.MODEL_BYTES)
                .putInt(0x4d464731).put((byte)workerContract.kind.id);
        for(int i=0;i<225;i++)workerModel.putDouble((i%11-5)*.05);
        EngineModelCatalog.Approval workerApproval=EngineModelCatalog.research(new EngineModelCatalog.Pin(
                workerContract,MessageDigest.getInstance("SHA-256").digest(workerModel.array()),
                "captured pair worker fixture")).open(workerContract,workerModel.array());
        short[] workerExpected=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(
                captured[0].copyRgb(),captured[1].copyRgb(),16,12,captured[1].transfer)
                .renderWithLumaResearchProvider(.5,33_000_000L,false,workerApproval,
                        EngineInferenceWorker.packedFloatResearchProvider(),()->true);
        Mfg1RgbWorkerSession session=new Mfg1RgbWorkerSession(workerApproval,()->35_000_000L,
                2_000_000_000L,2,0);
        try{
            session.advance(captured[1].generation,captured[1].sequence);
            if(session.submit(captured[0],captured[1],16_500_001L,100_000_001L,
                    100_000_000L,1,1,1,1,false)!=EngineInferenceGate.Reason.READY)
                throw new AssertionError("MFG1 worker admission");
            long started=System.nanoTime();
            Mfg1FrameMailbox.Frame frame=null;
            while(frame==null&&!session.terminated()&&System.nanoTime()-started<5_000_000_000L){
                frame=session.take();if(frame==null)Thread.sleep(1);
            }
            short[] actual=session.rgbIfCurrent(frame);
            if(actual==null||actual.length!=workerExpected.length)
                throw new AssertionError("MFG1 worker output: "+session.lastRun()+" "+session.terminalFailure());
            for(int i=0;i<actual.length;i++)if(Math.abs(actual[i]-workerExpected[i])>1)
                throw new AssertionError("MFG1 worker parity");
            // Complete the GPU -> worker -> GPU offscreen path. Do not feed
            // generated pixels to the genuine-capture pairing API.
            try(GlContext outputContext=new GlContext(GlContext.SDR,false)){
                int[] texture=new int[1];
                android.opengl.GLES30.glGenTextures(1,texture,0);
                try{
                    android.opengl.GLES30.glBindTexture(android.opengl.GLES30.GL_TEXTURE_2D,texture[0]);
                    android.opengl.GLES30.glTexStorage2D(android.opengl.GLES30.GL_TEXTURE_2D,1,
                            android.opengl.GLES30.GL_RGBA8,16,12);
                    GlContext.checkGlError(android.opengl.GLES30.glGetError(),"MFG1 output fixture allocation");
                    Mfg1RgbOutputUpload output=new Mfg1RgbOutputUpload(outputContext,16,12);
                    if(!output.upload(texture[0],session,frame)||output.textureIfCurrent(session,frame)!=texture[0])
                        throw new AssertionError("MFG1 output upload");
                    try(EngineGlesOutputCaptureAdapter readback=new EngineGlesOutputCaptureAdapter(
                            outputContext,16,12,2,EngineGlesOutputCaptureAdapter.PixelFormat.RGBA8)){
                        if(!readback.submitTexture(texture[0],16,12,frame.sequence,frame.target))
                            throw new AssertionError("MFG1 output readback admission");
                        EngineGlesOutputCaptureAdapter.CapturedFrame read=null;
                        long start=System.nanoTime();
                        while(read==null&&System.nanoTime()-start<2_000_000_000L){
                            for(EngineGlesOutputCaptureAdapter.CapturedFrame item:readback.pollCompleted()){
                                if(read!=null)throw new AssertionError("Duplicate output readback");
                                read=item;
                            }
                            if(read==null)Thread.sleep(1);
                        }
                        if(read==null||!read.rowOriginBottomLeft||read.pixels.length!=16*12*4||
                                read.frameIndex!=frame.sequence||read.sourceTimestampNs!=frame.target)
                            throw new AssertionError("MFG1 output readback metadata");
                        for(int i=0;i<16*12;i++){
                            for(int c=0;c<3;c++)if((read.pixels[4*i+c]&255)!=actual[3*i+c])
                                throw new AssertionError("MFG1 output RGB or row orientation");
                            if((read.pixels[4*i+3]&255)!=255)throw new AssertionError("MFG1 output alpha");
                        }
                    }
                    session.advance(captured[1].generation,captured[1].sequence+1);
                    if(session.rgbIfCurrent(frame)!=null||output.textureIfCurrent(session,frame)!=0||
                            output.upload(texture[0],session,frame))
                        throw new AssertionError("MFG1 stale output accepted");
                }finally{
                    if(!outputContext.isContextLost())android.opengl.GLES30.glDeleteTextures(1,texture,0);
                }
            }
            android.util.Log.i("MotionFG","MOTIONFG_MFG1_OUTPUT: PASS scope=offscreen-rgba8-roundtrip");
        }finally{
            session.close();
            long started=System.nanoTime();
            while(!session.terminated()&&System.nanoTime()-started<5_000_000_000L)Thread.sleep(1);
            if(!session.terminated()||session.terminalFailure()!=null)
                throw new AssertionError("MFG1 worker teardown: "+session.terminalFailure());
        }
        android.util.Log.i("MotionFG","MOTIONFG_MFG1_WORKER: PASS scope=offscreen-captured-pair");
        return "MOTIONFG_MFG1_ANDROID: PASS rows="+count+" max_abs_fp32="+maximum+" scope=synthetic-offscreen\n";
    }
}
