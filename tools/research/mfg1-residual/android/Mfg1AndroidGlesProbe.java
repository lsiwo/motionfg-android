package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Random;

/** Actual Android GLES execution on an isolated instrumentation thread.
 * Synthetic coefficients; parity only, not model approval or timing qualification. */
final class Mfg1AndroidGlesProbe {
    static String run() throws Exception {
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
        return "MOTIONFG_MFG1_ANDROID: PASS rows="+count+" max_abs_fp32="+maximum+" scope=synthetic-offscreen\n";
    }
}
