package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

final class EngineModelRuntimeTest {
    private static int checks;
    private static void check(boolean ok) { if(!ok) throw new AssertionError("check "+checks); checks++; }
    private static void reject(Runnable r) {
        try { r.run(); } catch(IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError("invalid runtime admission accepted");
    }
    private static void await(CountDownLatch latch) {
        try { check(latch.await(5,TimeUnit.SECONDS)); }
        catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
    }
    private static EngineModelCatalog.Approval approval() throws Exception {
        byte[] raw=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer.wrap(raw).putInt(0x4d464731).put((byte)1);
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(raw);
        EngineModelCatalog.Contract contract=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
        return EngineModelCatalog.research(new EngineModelCatalog.Pin(contract,digest,"runtime fixture"))
                .open(contract,raw);
    }
    private static final class Fake implements EngineInferenceBackend {
        boolean available=true, supported=true, initialized=true, warmed=true, block, throwInfer, blockInitialize, blockWarm;
        double[] output;
        CountDownLatch initializeEntered,initializeRelease,warmEntered,warmRelease;
        int initializeCalls,warmCalls,inferCalls,cancelCalls,closeCalls;
        CountDownLatch entered,release;
        double firstFeature;
        @Override public String id() { return "test-backend"; }
        @Override public boolean supports(EngineModelCatalog.Contract c) { return supported && c==EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1; }
        @Override public boolean isAvailable() { return available; }
        @Override public boolean initialize(EngineModelCatalog.Approval a,BooleanSupplier current) {
            initializeCalls++;
            if(blockInitialize) {
                initializeEntered.countDown();
                try { initializeRelease.await(5,TimeUnit.SECONDS); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            }
            return initialized && current.getAsBoolean() && a!=null && a.contract==EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
        }
        @Override public boolean warmUp(BooleanSupplier current) {
            warmCalls++;
            if(blockWarm) {
                warmEntered.countDown();
                try { warmRelease.await(5,TimeUnit.SECONDS); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            }
            return warmed && current.getAsBoolean();
        }
        @Override public double[] infer(EngineNeuralFusionReference model,double[][] features,
                double[] priors,BooleanSupplier current) {
            inferCalls++; firstFeature=features[0][0];
            if(throwInfer) throw new IllegalStateException("fixture failure");
            if(block) {
                entered.countDown();
                try { release.await(5,TimeUnit.SECONDS); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            }
            if(!current.getAsBoolean()) return null;
            return output==null?priors.clone():output.clone();
        }
        @Override public void cancel() { cancelCalls++; }
        @Override public void close() { closeCalls++; }
    }
    private static EngineModelRuntime.Result run(EngineModelRuntime runtime,double value) {
        return runtime.infer(new double[][]{new double[12]},new double[]{value},()->true);
    }
    public static void main(String[] args) throws Exception {
        EngineModelCatalog.Approval approval=approval();
        reject(()->EngineModelRuntime.forProduction(approval,new Fake()));
        reject(()->EngineModelRuntime.forResearch(null,new Fake()));
        reject(()->EngineModelRuntime.forResearch(approval,null));

        Fake unavailable=new Fake(); unavailable.available=false;
        EngineModelRuntime runtime=EngineModelRuntime.forResearch(approval,unavailable);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.UNAVAILABLE);
        check(runtime.state()==EngineModelRuntime.State.FAILED && unavailable.initializeCalls==0 && unavailable.closeCalls==1);

        Fake unsupported=new Fake(); unsupported.supported=false;
        runtime=EngineModelRuntime.forResearch(approval,unsupported);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.UNAVAILABLE && unsupported.initializeCalls==0);

        Fake initFailure=new Fake(); initFailure.initialized=false;
        runtime=EngineModelRuntime.forResearch(approval,initFailure);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.FAILED && initFailure.warmCalls==0 && initFailure.closeCalls==1);

        Fake warmFailure=new Fake(); warmFailure.warmed=false;
        runtime=EngineModelRuntime.forResearch(approval,warmFailure);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.FAILED && warmFailure.initializeCalls==1
                && warmFailure.warmCalls==1 && warmFailure.closeCalls==1);

        Fake backend=new Fake();
        runtime=EngineModelRuntime.forResearch(approval,backend);
        check(runtime.state()==EngineModelRuntime.State.NEW && runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY && backend.initializeCalls==1 && backend.warmCalls==1);
        check(runtime.backendId().equals("test-backend"));
        check(runtime.infer(new double[0][],new double[0],()->true).status==EngineModelRuntime.Status.INVALID);
        check(runtime.infer(new double[][]{new double[11]},new double[]{.5},()->true).status==EngineModelRuntime.Status.INVALID);
        check(runtime.infer(new double[][]{new double[12]},new double[]{Double.NaN},()->true).status==EngineModelRuntime.Status.INVALID);
        double[][] invalid={{Double.NaN,0,0,0,0,0,0,0,0,0,0,0}};
        check(runtime.infer(invalid,new double[]{.5},()->true).status==EngineModelRuntime.Status.INVALID);
        double[][] input={{.25,0,0,0,0,0,0,0,0,0,0,0}}; double[] prior={.7};
        EngineModelRuntime.Result completed=runtime.infer(input,prior,()->true);
        input[0][0]=.9; prior[0]=.1;
        check(completed.status==EngineModelRuntime.Status.COMPLETED && completed.values()[0]==.7);
        check(backend.firstFeature==.25 && backend.inferCalls==1);
        double[] copy=completed.values(); copy[0]=0; check(completed.values()[0]==.7);
        check(runtime.infer(new double[][]{new double[12]},new double[]{.5},()->false).status==EngineModelRuntime.Status.DROPPED);
        check(backend.inferCalls==1);

        backend.block=true; backend.entered=new CountDownLatch(1); backend.release=new CountDownLatch(1);
        AtomicReference<EngineModelRuntime.Result> cancelled=new AtomicReference<>();
        EngineModelRuntime activeRuntime=runtime;
        Thread thread=new Thread(()->cancelled.set(run(activeRuntime,.4)));
        thread.start(); await(backend.entered);
        check(run(runtime,.5).status==EngineModelRuntime.Status.BUSY);
        runtime.cancelCurrent(); backend.release.countDown(); thread.join(6000);
        check(!thread.isAlive() && cancelled.get().status==EngineModelRuntime.Status.DROPPED);
        check(runtime.state()==EngineModelRuntime.State.READY && backend.cancelCalls==1);
        backend.block=false;
        check(run(runtime,.6).status==EngineModelRuntime.Status.COMPLETED);

        backend.block=true; backend.entered=new CountDownLatch(1); backend.release=new CountDownLatch(1);
        AtomicReference<EngineModelRuntime.Result> closed=new AtomicReference<>();
        Thread closing=new Thread(()->closed.set(run(activeRuntime,.3)));
        closing.start(); await(backend.entered); runtime.close();
        check(runtime.state()==EngineModelRuntime.State.CLOSED && backend.closeCalls==0);
        backend.release.countDown(); closing.join(6000);
        check(!closing.isAlive() && closed.get().status==EngineModelRuntime.Status.DROPPED && backend.closeCalls==1);
        check(run(runtime,.5).status==EngineModelRuntime.Status.UNAVAILABLE);

        Fake preparing=new Fake(); preparing.blockInitialize=true;
        preparing.initializeEntered=new CountDownLatch(1); preparing.initializeRelease=new CountDownLatch(1);
        EngineModelRuntime preparingRuntime=EngineModelRuntime.forResearch(approval,preparing);
        AtomicReference<EngineModelRuntime.Status> prepareStatus=new AtomicReference<>();
        Thread prepareThread=new Thread(()->prepareStatus.set(preparingRuntime.prepare(()->true)));
        prepareThread.start(); await(preparing.initializeEntered); preparingRuntime.close();
        check(preparingRuntime.state()==EngineModelRuntime.State.CLOSED && preparing.closeCalls==0);
        preparing.initializeRelease.countDown(); prepareThread.join(6000);
        check(!prepareThread.isAlive() && prepareStatus.get()==EngineModelRuntime.Status.DROPPED
                && preparing.closeCalls==1);

        Fake warming=new Fake(); warming.blockWarm=true;
        warming.warmEntered=new CountDownLatch(1); warming.warmRelease=new CountDownLatch(1);
        EngineModelRuntime warmingRuntime=EngineModelRuntime.forResearch(approval,warming);
        AtomicReference<EngineModelRuntime.Status> warmStatus=new AtomicReference<>();
        Thread warmThread=new Thread(()->warmStatus.set(warmingRuntime.prepare(()->true)));
        warmThread.start(); await(warming.warmEntered); warmingRuntime.cancelCurrent();
        warming.warmRelease.countDown(); warmThread.join(6000);
        check(!warmThread.isAlive() && warmStatus.get()==EngineModelRuntime.Status.DROPPED
                && warmingRuntime.state()==EngineModelRuntime.State.FAILED && warming.closeCalls==1);

        Fake badOutput=new Fake(); badOutput.output=new double[]{Double.NaN};
        runtime=EngineModelRuntime.forResearch(approval,badOutput);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        check(run(runtime,.5).status==EngineModelRuntime.Status.FAILED);
        check(runtime.state()==EngineModelRuntime.State.FAILED && badOutput.closeCalls==1);

        Fake exception=new Fake(); exception.throwInfer=true;
        runtime=EngineModelRuntime.forResearch(approval,exception);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        check(run(runtime,.5).status==EngineModelRuntime.Status.FAILED);
        check(runtime.state()==EngineModelRuntime.State.FAILED && exception.closeCalls==1);

        Fake invalidSnapshot=new Fake();
        runtime=EngineModelRuntime.forResearch(approval,invalidSnapshot);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        double[][] changedFeatures={new double[12]};
        double[] changedPriors={.5};
        check(runtime.infer(changedFeatures,changedPriors,()->{
            changedFeatures[0][0]=Double.NaN;
            return true;
        }).status==EngineModelRuntime.Status.INVALID);
        changedFeatures[0][0]=0;
        check(runtime.infer(changedFeatures,changedPriors,()->{
            changedPriors[0]=1.0;
            return true;
        }).status==EngineModelRuntime.Status.INVALID);
        changedPriors[0]=.5;
        check(runtime.infer(changedFeatures,changedPriors,()->{
            changedFeatures[0]=null;
            return true;
        }).status==EngineModelRuntime.Status.INVALID);
        check(invalidSnapshot.inferCalls==0 && runtime.state()==EngineModelRuntime.State.READY);
        check(run(runtime,.5).status==EngineModelRuntime.Status.COMPLETED);
        runtime.close();

        Fake oversized=new Fake();
        runtime=EngineModelRuntime.forResearch(approval,oversized);
        check(runtime.prepare(()->true)==EngineModelRuntime.Status.READY);
        check(runtime.infer(new double[4097][12],new double[4097],()->true).status==EngineModelRuntime.Status.INVALID);
        check(oversized.inferCalls==0);
        runtime.close();
        System.out.println("MODEL_RUNTIME: "+checks+" backend admission, lifecycle, cache, cancellation, bounded input, output validation and fallback checks passed");
    }
}
