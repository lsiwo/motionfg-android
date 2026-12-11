package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class EngineResearchBatchProviderTest {
    private static final EngineModelCatalog.Contract CONTRACT=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
    private static int checks;
    private static void check(boolean ok) { ++checks; if (!ok) throw new AssertionError("check "+checks); }
    private static EngineInferenceWorker.Job job(long seq,double feature,double prior) {
        double[][] features=new double[2][12]; features[0][0]=feature;
        return new EngineInferenceWorker.Job(CONTRACT,1,seq,100,200,100,2,10,3,5,features,new double[]{prior,.7});
    }
    public static void main(String[] args) throws Exception {
        byte[] raw=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer.wrap(raw).putInt(0x4d464731).put((byte)1);
        EngineModelCatalog.Approval approval=EngineModelCatalog.research(new EngineModelCatalog.Pin(CONTRACT,
                MessageDigest.getInstance("SHA-256").digest(raw),"batch fixture")).open(CONTRACT,raw);
        AtomicLong clock=new AtomicLong(110);
        AtomicInteger calls=new AtomicInteger();
        double[] returned=new double[2];
        EngineInferenceWorker worker=EngineInferenceWorker.forResearch(approval,(model,x,p,current)->{
            check(current.getAsBoolean()); calls.incrementAndGet();
            for(int i=0;i<p.length;i++) returned[i]=model.predict(x[i],p[i]);
            x[0][0]=Double.NaN; p[0]=Double.NaN;
            return returned;
        });
        worker.advance(1,1);
        EngineInferenceWorker.Job j=job(1,.4,.3);
        check(worker.submit(j,110)==EngineInferenceGate.Reason.READY);
        check(worker.runNext(clock::get)==EngineInferenceWorker.Run.COMPLETED);
        returned[0]=Double.NaN;
        EngineInferenceWorker.Result r=worker.take(120);
        check(r!=null && Math.abs(r.values()[0]-.3)<1e-12 && Math.abs(r.values()[1]-.7)<1e-12);
        check(worker.submit(j,110)==EngineInferenceGate.Reason.READY);
        check(worker.runNext(clock::get)==EngineInferenceWorker.Run.COMPLETED);
        check(worker.take(120)!=null && calls.get()==2);
        for(EngineInferenceWorker.Job invalid:new EngineInferenceWorker.Job[]{job(1,Double.NaN,.3),job(1,1.1,.3),job(1,.4,0),job(1,.4,Double.NaN)}) {
            check(worker.submit(invalid,110)==EngineInferenceGate.Reason.READY);
            check(worker.runNext(clock::get)==EngineInferenceWorker.Run.FAILED);
            check(worker.take(120)==null);
        }
        check(calls.get()==2);
        for(double[] invalid:new double[][]{null,new double[1],new double[]{Double.NaN,.5},new double[]{.5,1.1}}) {
            EngineInferenceWorker w=EngineInferenceWorker.forResearch(approval,(m,x,p,c)->invalid);
            w.advance(1,1); check(w.submit(j,110)==EngineInferenceGate.Reason.READY);
            check(w.runNext(clock::get)==EngineInferenceWorker.Run.FAILED && w.take(120)==null);
        }
        EngineInferenceWorker late=EngineInferenceWorker.forResearch(approval,(m,x,p,c)->{clock.set(196);return new double[]{.3,.7};});
        late.advance(1,1); check(late.submit(j,110)==EngineInferenceGate.Reason.READY);
        check(late.runNext(clock::get)==EngineInferenceWorker.Run.DROPPED && late.take(196)==null);
        clock.set(110);
        EngineInferenceWorker[] ref=new EngineInferenceWorker[1];
        ref[0]=EngineInferenceWorker.forResearch(approval,(m,x,p,c)->{
            ref[0].advance(1,2); check(!c.getAsBoolean()); return new double[]{.3,.7};
        });
        ref[0].advance(1,1); check(ref[0].submit(j,110)==EngineInferenceGate.Reason.READY);
        check(ref[0].runNext(clock::get)==EngineInferenceWorker.Run.DROPPED && ref[0].take(120)==null);
        EngineInferenceWorker failure=EngineInferenceWorker.forResearch(approval,(m,x,p,c)->{throw new IllegalStateException("provider fault");});
        failure.advance(1,1); check(failure.submit(j,110)==EngineInferenceGate.Reason.READY);
        check(failure.runNext(clock::get)==EngineInferenceWorker.Run.FAILED && failure.take(120)==null);
        check(failure.runNext(clock::get)==EngineInferenceWorker.Run.IDLE);
        EngineInferenceWorker cpu=EngineInferenceWorker.forResearch(approval);
        cpu.advance(1,1); check(cpu.submit(j,110)==EngineInferenceGate.Reason.READY);
        check(cpu.runNext(clock::get)==EngineInferenceWorker.Run.COMPLETED);
        check(Math.abs(cpu.take(120).values()[0]-.3)<1e-12);
        try { EngineInferenceWorker.forProduction(approval); throw new AssertionError("research promoted"); }
        catch(IllegalArgumentException expected) { ++checks; }
        try { EngineInferenceWorker.forResearch(approval,null); throw new AssertionError("null provider"); }
        catch(IllegalArgumentException expected) { ++checks; }
        System.out.println("RESEARCH_BATCH_PROVIDER: "+checks+" assertions passed (host CPU fixture only)");
    }
}
