package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicInteger;

final class EngineJavaCpuReferenceBackendTest {
    private static int checks;
    private static void check(boolean value) {
        if(!value) throw new AssertionError("check "+checks);
        checks++;
    }
    private static EngineModelCatalog.Approval approval() throws Exception {
        byte[] raw=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer buffer=ByteBuffer.wrap(raw);
        buffer.putInt(0x4d464731).put((byte)1);
        for(int i=0;i<EngineNeuralFusionReference.PARAMETERS;i++)
            buffer.putDouble(((i%13)-6)*0.004);
        EngineModelCatalog.Contract contract=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
        return EngineModelCatalog.research(new EngineModelCatalog.Pin(contract,
                MessageDigest.getInstance("SHA-256").digest(raw),"Java CPU reference fixture"))
                .open(contract,raw);
    }
    public static void main(String[] args) throws Exception {
        EngineModelCatalog.Approval approval=approval();
        EngineJavaCpuReferenceBackend backend=new EngineJavaCpuReferenceBackend();
        check(backend.id().equals("mfg1-java-cpu-reference"));
        check(backend.isAvailable());
        check(backend.supports(EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1));
        check(backend.supports(EngineModelCatalog.Contract.COVERAGE_GRAY8_SRGB_V1));
        check(!backend.supports(null));

        EngineModelRuntime runtime=EngineModelRuntime.forResearch(approval,backend);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        double[][] features={
            {.1,.2,.3,.4,.5,.6,.7,.8,.9,.1,.2,.3},
            {.9,.8,.7,.6,.5,.4,.3,.2,.1,.9,.8,.7},
            {0,1,0,1,0,1,0,1,0,1,0,1}
        };
        double[] priors={.25,.6,.9};
        double[] expected=new double[priors.length];
        for(int i=0;i<expected.length;i++) expected[i]=approval.model().predict(features[i],priors[i]);
        EngineModelRuntime.Result result=runtime.infer(features,priors,()->true);
        check(result.status==EngineModelRuntime.Status.COMPLETED);
        double[] values=result.values();
        check(values.length==expected.length);
        for(int i=0;i<values.length;i++) check(values[i]==expected[i]);
        check(runtime.backendId().equals(backend.id()));

        AtomicInteger callbacks=new AtomicInteger();
        EngineModelRuntime.Result dropped=runtime.infer(new double[][]{new double[12]},
                new double[]{.5},()->{
                    if(callbacks.incrementAndGet()==3) runtime.cancelCurrent();
                    return true;
                });
        check(dropped.status==EngineModelRuntime.Status.DROPPED);
        check(runtime.state()==EngineModelRuntime.State.READY);
        check(runtime.infer(new double[][]{new double[12]},new double[]{.5},()->true).status
                ==EngineModelRuntime.Status.COMPLETED);

        runtime.close();
        check(runtime.state()==EngineModelRuntime.State.CLOSED);
        check(!backend.isAvailable());
        check(!backend.supports(EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1));
        check(runtime.infer(new double[][]{new double[12]},new double[]{.5},()->true).status
                ==EngineModelRuntime.Status.UNAVAILABLE);
        System.out.println("JAVA_CPU_REFERENCE_BACKEND: "+checks
                +" exact reference parity, model reuse, cooperative cancellation and close checks passed");
    }
}
