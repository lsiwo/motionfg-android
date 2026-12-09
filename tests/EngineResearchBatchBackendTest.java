package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class EngineResearchBatchBackendTest {
    private static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        byte[] raw=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer.wrap(raw).putInt(0x4d464731).put((byte)1);
        EngineModelCatalog.Contract contract=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
        EngineModelCatalog.Approval approval=EngineModelCatalog.research(new EngineModelCatalog.Pin(contract,
                MessageDigest.getInstance("SHA-256").digest(raw),"research batch fixture")).open(contract,raw);
        final int[] calls={0};
        EngineInferenceWorker.BatchProvider provider=(model,features,priors,current)->{
            calls[0]++;
            if(!current.getAsBoolean()) return null;
            return priors.clone();
        };
        EngineResearchBatchBackend backend=new EngineResearchBatchBackend(provider);

        // A cancellation from another thread must complete while initialize evaluates the
        // supplied predicate; this detects invoking external callbacks under the backend lock.
        CountDownLatch cancelled=new CountDownLatch(1);
        boolean initialized=backend.initialize(approval,()->{
            Thread cancel=new Thread(()->{backend.cancel();cancelled.countDown();});
            cancel.start();
            try { return cancelled.await(5,TimeUnit.SECONDS); }
            catch(InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        });
        check(initialized && cancelled.getCount()==0);

        EngineModelRuntime runtime=EngineModelRuntime.forResearch(approval,backend);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        check(calls[0]==1);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY && calls[0]==1);
        EngineModelRuntime.Result result=runtime.infer(new double[][]{new double[12],new double[12]},
                new double[]{.25,.75},()->true);
        check(result.status==EngineModelRuntime.Status.COMPLETED);
        check(result.values()[0]==.25 && result.values()[1]==.75 && calls[0]==2);
        runtime.cancelCurrent();
        check(runtime.infer(new double[][]{new double[12]},new double[]{.6},()->true).status==EngineModelRuntime.Status.COMPLETED);
        runtime.close();
        check(runtime.state()==EngineModelRuntime.State.CLOSED);
        check(runtime.infer(new double[][]{new double[12]},new double[]{.5},()->true).status==EngineModelRuntime.Status.UNAVAILABLE);
        System.out.println("RESEARCH_BATCH_BACKEND: callback lock isolation, warm-up, one-model reuse, cancellation and close checks passed");
    }
}
