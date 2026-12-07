package dev.lsiwo.motionfg;

import java.util.function.LongSupplier;

/** Single GL-thread research controller. Backend poll must never wait.
 * Fence errors poison the texture set; only context teardown can recover it. */
final class EngineRetainedGpuFenceController {
    interface Backend {
        long insert();
        boolean signalled(long fence);
        void delete(long fence);
    }
    private final EngineRetainedGpuBatch leases;
    private final Backend backend;
    private EngineRetainedGpuBatch.Ticket active;
    private long fence;
    private boolean broken, closed;
    EngineRetainedGpuFenceController(int capacity,Backend backend) {
        if(backend==null)throw new IllegalArgumentException("Missing fence backend");
        leases=new EngineRetainedGpuBatch(capacity);this.backend=backend;
    }
    boolean broken() {return broken;}
    private void usable() {if(closed||broken)throw new IllegalStateException("Fence controller unavailable");}
    void advance(long g,long s) {usable();leases.advance(g,s);}
    EngineRetainedGpuBatch.Ticket begin(long g,long s,long a,long b,long now,long age,long reserve,long[] targets,long[] deadlines) {
        if(closed||broken||active!=null)return null;
        return active=leases.begin(g,s,a,b,now,age,reserve,targets,deadlines);
    }
    EngineRetainedGpuBatch.State state(EngineRetainedGpuBatch.Ticket t) {
        return closed||broken?null:leases.state(t);
    }
    private void require(EngineRetainedGpuBatch.Ticket t,EngineRetainedGpuBatch.State expected) {
        usable();if(t==null||t!=active||leases.state(t)!=expected)throw new IllegalStateException("Unexpected fence transition");
    }
    private void insert() {
        if(fence!=0)throw new IllegalStateException("Fence still owned");
        try {
            fence=backend.insert();
            if(fence==0)throw new IllegalStateException("Missing fence");
        } catch(RuntimeException failure) {broken=true;throw failure;}
    }
    /** After all queued writes (also on partial failure), insert a producer fence. */
    void submitted(EngineRetainedGpuBatch.Ticket t,boolean complete) {
        require(t,EngineRetainedGpuBatch.State.WRITING);
        if(!complete)leases.abort(t);
        insert();leases.submitted(t);
    }
    /** One zero-wait poll. No loops, sleeps or finish. The completion timestamp
     * is sampled AFTER signal observation and fence deletion, never before a
     * possibly slow driver call. The clock must share the source clock domain. */
    void poll(LongSupplier clock) {
        usable();if(clock==null)throw new IllegalArgumentException("Missing completion clock");
        if(active==null)return;
        EngineRetainedGpuBatch.State state=leases.state(active);
        if(state!=EngineRetainedGpuBatch.State.PENDING&&state!=EngineRetainedGpuBatch.State.RETIRING)return;
        try {
            if(fence==0)throw new IllegalStateException("Missing owned fence");
            if(!backend.signalled(fence))return;
            backend.delete(fence);fence=0;
            if(state==EngineRetainedGpuBatch.State.PENDING)leases.producerComplete(active,clock.getAsLong());
            else {leases.consumerComplete(active);active=null;}
        } catch(RuntimeException failure) {broken=true;throw failure;}
    }
    int claim(EngineRetainedGpuBatch.Ticket t,long now) {
        return closed||broken?-1:leases.claim(t,now);
    }
    boolean valid(EngineRetainedGpuBatch.Ticket t,int phase,long now) {
        return !closed&&!broken&&leases.valid(t,phase,now);
    }
    /** After the final same-context consumer command, insert a retirement fence. */
    void retire(EngineRetainedGpuBatch.Ticket t) {
        usable();EngineRetainedGpuBatch.State state=leases.state(t);
        if(t==null||t!=active||(state!=EngineRetainedGpuBatch.State.READY&&state!=EngineRetainedGpuBatch.State.DISCARDED))
            throw new IllegalStateException("Producer not complete");
        insert();leases.retire(t);
    }
    /** Only on destruction/loss of the owning context. Do not delete GL names. */
    void abandonContext() {closed=true;active=null;fence=0;leases.abandonContext();}
}
