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
