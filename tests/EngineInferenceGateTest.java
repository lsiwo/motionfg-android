package dev.lsiwo.motionfg;

final class EngineInferenceGateTest {
    private static void expect(EngineInferenceGate.Reason actual, EngineInferenceGate.Reason expected) {
        if (actual != expected) throw new AssertionError(actual+" != "+expected);
    }
    private static EngineInferenceGate.Reason before(boolean approved, boolean available, long gen,
            long seq, long now, long deadline, long infer) {
        return EngineInferenceGate.before(approved,available,gen,seq,3,7,100,now,deadline,100,2,infer,3,5);
    }
    private static EngineInferenceGate.Reason after(long gen,long seq,long now,long deadline,boolean valid) {
        return EngineInferenceGate.after(gen,seq,3,7,100,110,now,deadline,100,5,valid);
    }
    // Independent arbitrary-precision oracle: never add four long costs in long arithmetic.
    private static void budgetBoundaries() {
        long[] values={1,2,7,Long.MAX_VALUE/2,Long.MAX_VALUE-1,Long.MAX_VALUE};
        int count=0;
        for(long pre:values)for(long infer:values)for(long post:values)for(long reserve:values) {
            java.math.BigInteger sum=java.math.BigInteger.valueOf(pre)
                    .add(java.math.BigInteger.valueOf(infer))
                    .add(java.math.BigInteger.valueOf(post))
                    .add(java.math.BigInteger.valueOf(reserve));
            for(long remaining:values) {
                EngineInferenceGate.Reason expected=sum.compareTo(java.math.BigInteger.valueOf(remaining))<=0
                        ?EngineInferenceGate.Reason.READY:EngineInferenceGate.Reason.BUDGET;
                expect(EngineInferenceGate.before(true,true,3,7,3,7,0,0,remaining,
                        Long.MAX_VALUE,pre,infer,post,reserve),expected);
                count++;
            }
        }
        if(count!=7776)throw new AssertionError("Incomplete matrix");
        long max=Long.MAX_VALUE;
        expect(EngineInferenceGate.before(true,true,3,7,3,7,max-10,max-4,max,6,1,1,1,1),
                EngineInferenceGate.Reason.READY);
        expect(EngineInferenceGate.before(true,true,3,7,3,7,max-10,max-4,max,5,1,1,1,1),
                EngineInferenceGate.Reason.STALE);
        expect(EngineInferenceGate.after(3,7,3,7,max-10,max-8,max-2,max,8,2,true),
                EngineInferenceGate.Reason.READY);
        expect(EngineInferenceGate.after(3,7,3,7,max-10,max-8,max-1,max,9,2,true),
                EngineInferenceGate.Reason.DEADLINE);
        System.out.println("INFERENCE_GATE: "+count+" arbitrary-precision budget comparisons and 4 timestamp boundaries passed");
    }
    public static void main(String[] args) {
        budgetBoundaries();
        expect(before(true,true,3,7,110,130,10),EngineInferenceGate.Reason.READY);
        expect(before(true,true,3,7,110,129,10),EngineInferenceGate.Reason.BUDGET);
        expect(before(false,true,3,7,110,130,10),EngineInferenceGate.Reason.UNAPPROVED);
        expect(before(true,false,3,7,110,130,10),EngineInferenceGate.Reason.UNAVAILABLE);
        expect(before(true,true,2,7,110,130,10),EngineInferenceGate.Reason.STALE);
        expect(before(true,true,3,6,110,130,10),EngineInferenceGate.Reason.STALE);
        expect(before(true,true,3,7,201,240,10),EngineInferenceGate.Reason.STALE);
        expect(before(true,true,3,7,99,130,10),EngineInferenceGate.Reason.INVALID);
        expect(before(true,true,3,7,110,110,10),EngineInferenceGate.Reason.DEADLINE);
        expect(before(true,true,3,7,110,130,0),EngineInferenceGate.Reason.INVALID);
        expect(before(true,true,3,7,110,Long.MAX_VALUE,Long.MAX_VALUE),EngineInferenceGate.Reason.BUDGET);
        expect(after(3,7,125,130,true),EngineInferenceGate.Reason.READY);
        expect(after(3,7,126,130,true),EngineInferenceGate.Reason.DEADLINE);
        expect(after(3,7,125,130,false),EngineInferenceGate.Reason.BAD_OUTPUT);
        expect(after(4,7,125,130,true),EngineInferenceGate.Reason.STALE);
        expect(after(3,8,125,130,true),EngineInferenceGate.Reason.STALE);
        expect(after(3,7,201,240,true),EngineInferenceGate.Reason.STALE);
        expect(after(3,7,109,130,true),EngineInferenceGate.Reason.INVALID);
        System.out.println("INFERENCE_GATE: 18 checks passed");
    }
}
