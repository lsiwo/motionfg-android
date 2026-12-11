package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class EngineInferenceWorkerTest {
    private static final EngineModelCatalog.Contract CONTRACT=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
    private static void check(boolean b) { if (!b) throw new AssertionError(); }
    private static EngineInferenceWorker.Job job(long gen,long seq,double prior) {
        return new EngineInferenceWorker.Job(CONTRACT,gen,seq,100,200,100,2,10,3,5,
                new double[][]{new double[12]},new double[]{prior});
    }
    private static void await(CountDownLatch latch) {
        try { check(latch.await(5,TimeUnit.SECONDS)); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
    }
    public static void main(String[] args) throws Exception {
        byte[] raw=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer.wrap(raw).putInt(0x4d464731).put((byte)1);
        EngineModelCatalog.Approval approval=EngineModelCatalog.research(new EngineModelCatalog.Pin(CONTRACT,
                MessageDigest.getInstance("SHA-256").digest(raw),"unit fixture")).open(CONTRACT,raw);
        EngineInferenceWorker worker=EngineInferenceWorker.forResearch(approval);
        worker.advance(1,1);
        check(worker.runNext(()->110)==EngineInferenceWorker.Run.IDLE);
        check(worker.submit(job(1,0,.2),110)==EngineInferenceGate.Reason.STALE);
        check(worker.submit(job(1,1,.2),110)==EngineInferenceGate.Reason.READY);
        double[][] x={new double[12]}; double[] priors={.7};
        EngineInferenceWorker.Job newest=new EngineInferenceWorker.Job(CONTRACT,1,1,100,200,100,2,10,3,5,x,priors);
        x[0][0]=Double.NaN; priors[0]=Double.NaN;
        check(worker.submit(newest,110)==EngineInferenceGate.Reason.READY);
        check(worker.runNext(()->110)==EngineInferenceWorker.Run.COMPLETED);
        EngineInferenceWorker.Result result=worker.take(120);
        check(result!=null && result.job==newest && Math.abs(result.values()[0]-.7)<1e-12);
        double[] copy=result.values(); copy[0]=0.; check(result.values()[0]>.69);
        check(worker.take(120)==null);
        check(worker.canPresent(result,120));
        check(worker.submit(newest,120)==EngineInferenceGate.Reason.READY);
        check(!worker.canPresent(result,120));
        check(worker.submit(job(1,1,.4),110)==EngineInferenceGate.Reason.READY);
        check(worker.runNext(()->181)==EngineInferenceWorker.Run.DROPPED);
        check(worker.take(181)==null);
        check(worker.submit(job(1,1,Double.NaN),110)==EngineInferenceGate.Reason.READY);
        check(worker.runNext(()->110)==EngineInferenceWorker.Run.FAILED);
        check(worker.take(120)==null);
        check(worker.submit(job(1,1,.4),110)==EngineInferenceGate.Reason.READY);
        check(worker.runNext(()->110)==EngineInferenceWorker.Run.COMPLETED);
        check(worker.take(196)==null);
        check(worker.submit(job(1,1,.4),110)==EngineInferenceGate.Reason.READY);
        CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
        AtomicReference<EngineInferenceWorker.Run> status=new AtomicReference<>();
        Thread t=new Thread(()->status.set(worker.runNext(()->{entered.countDown();await(release);return 110;})));
        t.start();
        try {
            await(entered);
            check(worker.runNext(()->110)==EngineInferenceWorker.Run.BUSY);
            worker.advance(2,0);
            check(worker.submit(job(2,0,.6),110)==EngineInferenceGate.Reason.READY);
        } finally { release.countDown(); t.join(6000); }
        check(!t.isAlive() && status.get()==EngineInferenceWorker.Run.DROPPED);
        check(worker.take(120)==null);
        check(worker.runNext(()->110)==EngineInferenceWorker.Run.COMPLETED);
        check(Math.abs(worker.take(120).values()[0]-.6)<1e-12);
        check(worker.submit(job(2,0,.4),110)==EngineInferenceGate.Reason.READY);
        worker.close();
        check(worker.take(120)==null && worker.runNext(()->110)==EngineInferenceWorker.Run.IDLE);
        check(worker.submit(job(2,0,.4),110)==EngineInferenceGate.Reason.UNAVAILABLE);
        try { EngineInferenceWorker.forProduction(approval); throw new AssertionError("Research promoted"); }
        catch (IllegalArgumentException expected) { }
        EngineInferenceWorker another=EngineInferenceWorker.forResearch(approval); another.advance(1,1);
        check(another.submit(new EngineInferenceWorker.Job(EngineModelCatalog.Contract.COVERAGE_GRAY8_SRGB_V1,
                1,1,100,200,100,2,10,3,5,new double[][]{new double[12]},new double[]{.5}),110)
                ==EngineInferenceGate.Reason.INVALID);
        try { new EngineInferenceWorker.Job(CONTRACT,1,1,100,200,100,2,10,3,5,new double[4097][],new double[4097]);
            throw new AssertionError("oversized batch accepted"); } catch (IllegalArgumentException expected) { }
        // A failing caller clock must release the running slot and never publish.
        check(another.submit(job(1,1,.4),110)==EngineInferenceGate.Reason.READY);
        check(another.runNext(()->{throw new IllegalStateException("clock fixture");})==EngineInferenceWorker.Run.FAILED);
        check(another.take(120)==null && another.runNext(()->110)==EngineInferenceWorker.Run.IDLE);
        check(another.submit(job(1,1,.8),110)==EngineInferenceGate.Reason.READY);
        check(another.runNext(()->110)==EngineInferenceWorker.Run.COMPLETED);
        EngineInferenceWorker.Result recovered=another.take(120);
        check(recovered!=null && Math.abs(recovered.values()[0]-.8)<1e-12);
        // Same-generation replacement while the previous job is still running.
        check(another.submit(job(1,1,.1),110)==EngineInferenceGate.Reason.READY);
        CountDownLatch oldEntered=new CountDownLatch(1), oldRelease=new CountDownLatch(1);
        AtomicReference<EngineInferenceWorker.Run> oldStatus=new AtomicReference<>();
        Thread oldThread=new Thread(()->oldStatus.set(another.runNext(()->{
            oldEntered.countDown();await(oldRelease);return 110;
        })));
        oldThread.start();
        try {
            await(oldEntered);
            check(another.submit(job(1,1,.9),110)==EngineInferenceGate.Reason.READY);
            check(another.take(120)==null && !another.canPresent(recovered,120));
        } finally { oldRelease.countDown();oldThread.join(6000); }
        check(!oldThread.isAlive() && oldStatus.get()==EngineInferenceWorker.Run.DROPPED);
        check(another.runNext(()->110)==EngineInferenceWorker.Run.COMPLETED);
        check(Math.abs(another.take(120).values()[0]-.9)<1e-12);
        // Closing with active work must invalidate the ticket and reject new jobs.
        check(another.submit(job(1,1,.5),110)==EngineInferenceGate.Reason.READY);
        CountDownLatch closeEntered=new CountDownLatch(1), closeRelease=new CountDownLatch(1);
        AtomicReference<EngineInferenceWorker.Run> closeStatus=new AtomicReference<>();
        Thread closeThread=new Thread(()->closeStatus.set(another.runNext(()->{
            closeEntered.countDown();await(closeRelease);return 110;
        })));
        closeThread.start();
        try {
            await(closeEntered);another.close();
            check(another.submit(job(1,1,.7),110)==EngineInferenceGate.Reason.UNAVAILABLE);
            check(another.take(120)==null);
        } finally { closeRelease.countDown();closeThread.join(6000); }
        check(!closeThread.isAlive() && closeStatus.get()==EngineInferenceWorker.Run.DROPPED);
        check(another.runNext(()->110)==EngineInferenceWorker.Run.IDLE && another.take(120)==null);
        System.out.println("INFERENCE_WORKER: ownership, prediction, replacement, cancellation, deadline, failure recovery and close-race checks passed");
    }
}
