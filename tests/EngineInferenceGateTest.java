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
    public static void main(String[] args) {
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
