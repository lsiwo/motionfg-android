package dev.lsiwo.motionfg;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Worker-confined, one-batch research gate. Reuses the native inference policy.
 * Supply an atomic identity snapshot and timestamps in one monotonic domain.
 * The first failure is sticky. Caller must still serialize final publication. */
final class EnginePreparedDeadlineGate implements BooleanSupplier {
    static final class Identity {
        final long generation,sequence;
        Identity(long generation,long sequence) {
            if(generation<0||sequence<0)throw new IllegalArgumentException("Invalid identity");
            this.generation=generation;this.sequence=sequence;
        }
    }
    private final Identity expected;
    private final long older,deadline,maxAge,reserve;
    private final LongSupplier clock;
    private final Supplier<Identity> current;
    private long previous;
    private EngineInferenceGate.Reason reason=EngineInferenceGate.Reason.READY;

    EnginePreparedDeadlineGate(Identity expected,long older,long newer,long started,long earliestDeadline,
            long maxAge,long reserve,LongSupplier clock,Supplier<Identity> current) {
        if(expected==null||older<0||newer<=older||started<newer||earliestDeadline<=newer
                ||maxAge<=0||reserve<=0||clock==null||current==null)
            throw new IllegalArgumentException("Invalid prepared deadline gate");
        this.expected=expected;this.older=older;this.previous=started;this.deadline=earliestDeadline;
        this.maxAge=maxAge;this.reserve=reserve;this.clock=clock;this.current=current;
    }
    @Override public boolean getAsBoolean() {
        if(reason!=EngineInferenceGate.Reason.READY)return false;
        try {
            long now=clock.getAsLong();Identity actual=current.get();
            reason=actual==null?EngineInferenceGate.Reason.STALE:EngineInferenceGate.after(
                    expected.generation,expected.sequence,actual.generation,actual.sequence,
                    older,previous,now,deadline,maxAge,reserve,true);
            if(reason==EngineInferenceGate.Reason.READY)previous=now;
        } catch(RuntimeException failure) {
            reason=EngineInferenceGate.Reason.INVALID;
        }
        return reason==EngineInferenceGate.Reason.READY;
    }
    EngineInferenceGate.Reason reason() {return reason;}
}
