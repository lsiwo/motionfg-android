package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class Mfg1GlesBatchBridgeTest {
    private static int checks;
    private static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check " + checks); }
    private static void rejected(Runnable call) {
        try { call.run(); } catch (IllegalArgumentException | IllegalStateException expected) { checks++; return; }
        throw new AssertionError("accepted invalid input");
    }
    private static EngineModelCatalog.Approval model(EngineModelCatalog.Contract contract) throws Exception {
        Random r = new Random(225531 + contract.ordinal());
        byte[] raw = new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer b = ByteBuffer.wrap(raw).putInt(0x4d464731).put((byte)contract.kind.id);
        for (int i = 0; i < 225; i++) b.putDouble(2*r.nextDouble()-1);
        return EngineModelCatalog.research(new EngineModelCatalog.Pin(contract,
                MessageDigest.getInstance("SHA-256").digest(raw), "bridge fixture")).open(contract, raw);
    }
    private static float[] residual(int rows, float[] x, float[] w) {
        check(x.length == rows * 12 && w.length == 228);
        check(w[225] == 0 && w[226] == 0 && w[227] == 0);
        float[] out = new float[4 * rows];
        for (int i=0;i<rows;i++) {
            float sum=0;
            for(int j=0;j<16;j++) {
                float dot=0;
                for(int k=0;k<12;k++) dot += w[j*12+k]*x[i*12+k];
                sum += w[208+j]*(float)Math.tanh(dot+w[192+j]);
            }
            out[i*4]=sum; out[i*4+3]=1;
        }
        w[224]=Float.NaN; x[0]=Float.NaN; // owned input arrays
        return out;
    }
    private static EngineInferenceWorker.Job job(EngineModelCatalog.Contract c, double[][] x, double[] p) {
        return new EngineInferenceWorker.Job(c,1,1,100,200,100,2,10,3,5,x,p);
    }
    public static void main(String[] args) throws Exception {
        int total=0;
        for (EngineModelCatalog.Contract c : EngineModelCatalog.Contract.values()) {
            EngineModelCatalog.Approval a=model(c);
            AtomicInteger calls=new AtomicInteger();
            Mfg1GlesBatchBridge bridge=new Mfg1GlesBatchBridge((n,x,w,current)->{
                calls.incrementAndGet(); return residual(n,x,w);
            },4096);
            int n=4096;
            Random random=new Random(235531+c.ordinal());
            double[][] x=new double[n][12]; double[] p=new double[n];
            for(int i=0;i<n;i++) {
                for(int k=0;k<12;k++) x[i][k]=random.nextDouble();
                p[i]=Math.max(1e-12,Math.min(1-1e-12,random.nextDouble()));
            }
            p[0]=Double.MIN_VALUE;p[1]=Math.nextDown(1.0);
            double[] ref=EngineInferenceWorker.packedFloatResearchProvider().predict(a.model(),x,p,()->true);
            EngineInferenceWorker worker=EngineInferenceWorker.forResearch(a,bridge);
            worker.advance(1,1);
            check(worker.submit(job(c,x,p),110)==EngineInferenceGate.Reason.READY);
            check(worker.runNext(()->110)==EngineInferenceWorker.Run.COMPLETED);
            double[] got=worker.take(120).values();
            double max=0;
            for(int i=0;i<n;i++) max=Math.max(max,Math.abs(got[i]-ref[i]));
            check(max==0); check(calls.get()==1); total+=n;
            System.out.printf(java.util.Locale.ROOT,"%s rows=%d max_vs_fp32=%.12g%n",c,n,max);
            rejected(()->bridge.predict(a.model(),new double[][]{new double[11]},new double[]{.5},()->true));
            rejected(()->bridge.predict(a.model(),new double[][]{new double[12]},new double[]{0},()->true));
            check(bridge.predict(a.model(),x,p,()->false)==null && calls.get()==1);
            Mfg1GlesBatchBridge small=new Mfg1GlesBatchBridge((nn,xx,ww,cc)->{throw new AssertionError("oversized draw");},1);
            rejected(()->small.predict(a.model(),x,p,()->true));
            double[][] one={new double[12]};double[] prior={.5};
            for(float[] invalid : new float[][]{null,new float[3],new float[]{Float.NaN,0,0,1},new float[]{1601,0,0,1},new float[]{0,0,1,1},new float[]{0,0,0,0}}) {
                Mfg1GlesBatchBridge bad=new Mfg1GlesBatchBridge((nn,xx,ww,cc)->invalid,1);
                EngineInferenceWorker failed=EngineInferenceWorker.forResearch(a,bad);failed.advance(1,1);
                check(failed.submit(job(c,one,prior),110)==EngineInferenceGate.Reason.READY);
                check(failed.runNext(()->110)==EngineInferenceWorker.Run.FAILED && failed.take(120)==null);
            }
            AtomicLong time=new AtomicLong(110);
            Mfg1GlesBatchBridge late=new Mfg1GlesBatchBridge((nn,xx,ww,cc)->{time.set(200);return new float[]{0,0,0,1};},1);
            EngineInferenceWorker expired=EngineInferenceWorker.forResearch(a,late);expired.advance(1,1);
            check(expired.submit(job(c,one,prior),110)==EngineInferenceGate.Reason.READY);
            check(expired.runNext(time::get)==EngineInferenceWorker.Run.DROPPED && expired.take(200)==null);
        }
        System.out.println("MFG1_JAVA_BRIDGE: " + total + " rows, " + checks + " checks passed; simulated transport only");
    }
}
