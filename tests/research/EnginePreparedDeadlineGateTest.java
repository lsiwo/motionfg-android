package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import dev.lsiwo.motionfg.EngineRgbReconstructionReference.Transfer;
import dev.lsiwo.motionfg.EngineInferenceGate.Reason;

final class EnginePreparedDeadlineGateTest {
    private static final EnginePreparedDeadlineGate.Identity ID=new EnginePreparedDeadlineGate.Identity(4,8);
    private static int checks;
    private static void check(boolean valid) {
        if(!valid)throw new AssertionError("Deadline fixture "+(checks+1));
        checks++;
    }
    private static EnginePreparedDeadlineGate gate(LongSupplier clock,AtomicReference<EnginePreparedDeadlineGate.Identity> current,
            long deadline,long age) {
        return new EnginePreparedDeadlineGate(ID,100,200,210,deadline,age,10,clock,current::get);
    }
    private static void reject(Runnable action) {
        try {action.run();}catch(IllegalArgumentException expected){checks++;return;}
        throw new AssertionError("Invalid gate accepted");
    }
    public static void main(String[] args) {
        long[] now={210};AtomicReference<EnginePreparedDeadlineGate.Identity> current=new AtomicReference<>(ID);
        EnginePreparedDeadlineGate g=gate(()->now[0],current,300,500);
        check(g.getAsBoolean());now[0]=290;check(g.getAsBoolean());now[0]=291;
        check(!g.getAsBoolean()&&g.reason()==Reason.DEADLINE);now[0]=210;check(!g.getAsBoolean()&&g.reason()==Reason.DEADLINE);
        g=gate(()->now[0],current,500,130);now[0]=230;check(g.getAsBoolean());now[0]=231;
        check(!g.getAsBoolean()&&g.reason()==Reason.STALE);
        now[0]=220;g=gate(()->now[0],current,500,500);check(g.getAsBoolean());now[0]=219;
        check(!g.getAsBoolean()&&g.reason()==Reason.INVALID);
        now[0]=210;g=gate(()->now[0],current,500,500);current.set(new EnginePreparedDeadlineGate.Identity(5,8));
        check(!g.getAsBoolean()&&g.reason()==Reason.STALE);current.set(ID);check(!g.getAsBoolean());
        g=gate(()->now[0],current,500,500);current.set(new EnginePreparedDeadlineGate.Identity(4,9));
        check(!g.getAsBoolean()&&g.reason()==Reason.STALE);current.set(ID);
        g=gate(()->now[0],current,500,500);current.set(null);check(!g.getAsBoolean()&&g.reason()==Reason.STALE);current.set(ID);
        g=gate(()->{throw new IllegalStateException("clock");},current,500,500);check(!g.getAsBoolean()&&g.reason()==Reason.INVALID);
        reject(()->new EnginePreparedDeadlineGate(ID,100,200,199,500,500,10,()->210,current::get));
        reject(()->new EnginePreparedDeadlineGate(ID,100,200,210,200,500,10,()->210,current::get));
        for(Transfer tr:Transfer.values()) {
            short[] a={0,0,0},b={(short)tr.maximum,(short)tr.maximum,(short)tr.maximum};
            byte[] field=new byte[48];double[] phases={.25,.5,.75};
            short[][] expected=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,100,false,field);
            int[] polls={0};
            g=gate(()->210+polls[0]++,current,500,500);
            check(Arrays.deepEquals(expected,EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,100,false,field,g))&&polls[0]==13);
            for(int stop=1;stop<=13;stop++) {
                final int cutoff=stop;polls[0]=0;current.set(ID);
                g=gate(()->++polls[0]>=cutoff?291:210,current,300,500);
                check(EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,100,false,field,g)==null&&g.reason()==Reason.DEADLINE&&polls[0]==cutoff);
                polls[0]=0;current.set(ID);
                g=gate(()->{if(++polls[0]==cutoff)current.set(new EnginePreparedDeadlineGate.Identity(4,9));return 210;},current,500,500);
                check(EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,100,false,field,g)==null&&g.reason()==Reason.STALE&&polls[0]==cutoff);
            }
            current.set(ID);now[0]=210;g=gate(()->now[0],current,300,500);
            check(EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,100,false,field,g)!=null);
            now[0]=291;check(!g.getAsBoolean()&&g.reason()==Reason.DEADLINE);
        }
        if(checks!=73)throw new AssertionError("Incomplete deadline manifest");
        System.out.println("PREPARED_DEADLINE: 73 clock, identity and cancellation checks passed (synthetic clock)");
    }
}
