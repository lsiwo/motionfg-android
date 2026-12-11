package dev.lsiwo.motionfg;

/** Thread-confined logical ownership for two genuine spatial-history slots.
 * No GL calls or cross-context synchronization. A successful commit means
 * ordered submission on the owning context, not GPU completion. The caller
 * must keep distinct textures alive and issue every producer/consumer in
 * that context's command order. Reset on resource replacement/context loss.
 */
final class EngineSpatialHistorySlots {
    static final class Ticket {
        final int writeSlot,historySlot;
        final float maxHistoryWeight;
        private final long frameId;
        private Ticket(int writeSlot,int historySlot,float weight,long frameId) {
            this.writeSlot=writeSlot;this.historySlot=historySlot;
            maxHistoryWeight=weight;this.frameId=frameId;
        }
    }

    private final EngineTemporalHistoryPolicy policy=new EngineTemporalHistoryPolicy();
    private Ticket pending;
    private int anchorSlot=-1;
    private long anchorId,session,context;

    /** genuine is a caller provenance assertion; synthetic input is rejected.
     * generation identifies the texture/context ownership lifetime.
     */
    Ticket begin(long generation,long sessionId,long frameId,boolean genuine,
            int width,int height,int rotation,int color,long timestamp,float peak,float scene) {
        if(pending!=null)throw new IllegalStateException("History transaction pending");
        if(!genuine||generation<=0||frameId<=0||width<=0||height<=0
                ||(rotation!=0&&rotation!=90&&rotation!=180&&rotation!=270)
                ||color<0||timestamp<=0||!Float.isFinite(peak)||peak<0||peak>64
                ||!Float.isFinite(scene)||scene<0||scene>1)
            throw new IllegalArgumentException("Invalid genuine history metadata");
        boolean sameOwner=anchorSlot>=0&&context==generation&&session==sessionId;
        if(sameOwner&&frameId<=anchorId)throw new IllegalArgumentException("Frame identity not increasing");
        boolean adjacent=sameOwner&&frameId-anchorId==1;
        if(!adjacent)policy.reset();
        EngineTemporalHistoryPolicy.Decision decision=policy.evaluate(sessionId,width,height,
                rotation,color,timestamp,peak,scene);
        int write=anchorSlot<0?0:1-anchorSlot;
        boolean reuse=adjacent&&decision.reuseHistory();
        pending=new Ticket(write,reuse?anchorSlot:-1,reuse?decision.maxHistoryWeight():0f,frameId);
        context=generation;session=sessionId;
        return pending;
    }

    void commit(Ticket ticket) {
        requirePending(ticket);
        anchorSlot=ticket.writeSlot;anchorId=ticket.frameId;pending=null;
    }

    /** A failed submission may have partially overwritten a target. Fail
     * closed: discard all history instead of attempting to restore the anchor.
     */
    void abort(Ticket ticket) {requirePending(ticket);reset();}

    void reset() {
        pending=null;anchorSlot=-1;anchorId=0;context=0;session=0;policy.reset();
    }

    private void requirePending(Ticket ticket) {
        if(ticket==null||ticket!=pending)throw new IllegalStateException("Foreign or stale history ticket");
    }
}
