package dev.lsiwo.motionfg;

import java.util.function.LongSupplier;

/** Test-only integration seam. Caller supplies a worker thread and serializes
 * final output with generation changes. No GL, Android or runtime activation. */
final class EngineNativeBatchMailbox {
    enum Run { IDLE, BUSY, DROPPED, REAL_ONLY, REJECTED, COMPLETE }
    private final EngineNativeFrameBatch.Solver solver;
    private final EngineNativeMotionConfidence.Limits motion;
    private final EngineNativeSceneGuard.Limits scene;
    private EngineNativeFrameBatch.Identity current;
    private Ticket pending, running, latest;
    private EngineNativeFrameBatch.Result ready;
    private int next;
    private Phase lastIssued;
    private boolean closed;
    private static final class Ticket {
        final EngineNativeFrameBatch.Request request;
        Ticket(EngineNativeFrameBatch.Request request) { this.request=request; }
    }
    static final class Phase {
        final long target;
        private final Ticket ticket;
        private final EngineNativeFrameBatch.Result result;
        private final int index;
        private boolean uploadClaimed;
        private Phase(Ticket ticket,EngineNativeFrameBatch.Result result,int index) {
            this.ticket=ticket;this.result=result;this.index=index;this.target=result.target(index);
        }
    }
    EngineNativeBatchMailbox(EngineNativeFrameBatch.Solver solver,
            EngineNativeMotionConfidence.Limits motion,EngineNativeSceneGuard.Limits scene) {
        if(motion==null||scene==null)throw new IllegalArgumentException("Explicit limits required");
        this.solver=solver;this.motion=motion;this.scene=scene;
    }
    private static boolean same(EngineNativeFrameBatch.Identity a,EngineNativeFrameBatch.Identity b) {
        return a!=null&&b!=null&&a.generation==b.generation&&a.sequence==b.sequence;
    }
    synchronized void advance(EngineNativeFrameBatch.Identity id) {
        if(closed||id==null||(current!=null&&(id.generation<current.generation
                ||(id.generation==current.generation&&id.sequence<current.sequence))))
            throw new IllegalArgumentException("Invalid generation or sequence");
        if(!same(id,current)) {
            current=id;pending=null;latest=null;ready=null;next=0;lastIssued=null;
        }
    }
    private static boolean fresh(EngineNativeFrameBatch.Request q,long now) {
        // Conservative bound on oldest source, in addition to the batch's newer-source gate.
        return now>=q.newer&&now-q.older<=q.maxAge;
    }
    synchronized boolean submit(EngineNativeFrameBatch.Request q,long now) {
        if(closed||solver==null||q==null||!same(q.id,current)||!fresh(q,now)||latest!=null)return false;
        latest=pending=new Ticket(q);ready=null;next=0;lastIssued=null;
        return true;
    }
    private synchronized EngineNativeFrameBatch.Identity identity(Ticket ticket) {
        return !closed&&latest==ticket&&same(current,ticket.request.id)?current:null;
    }
    Run runNext(LongSupplier clock) {
        final Ticket ticket;
        synchronized(this) {
            if(running!=null)return Run.BUSY;
            if(closed||pending==null)return Run.IDLE;
            running=ticket=pending;pending=null;
        }
        try {
            if(clock==null||identity(ticket)==null||!fresh(ticket.request,clock.getAsLong()))return Run.DROPPED;
            EngineNativeFrameBatch.Result result=EngineNativeFrameBatch.runSceneGuarded(
                    ticket.request,solver,clock,()->identity(ticket),motion,scene);
            long now=clock.getAsLong();
            synchronized(this) {
                if(identity(ticket)==null||!fresh(ticket.request,now))return Run.DROPPED;
                if(result.status==EngineNativeFrameBatch.Status.REAL_ONLY)return Run.REAL_ONLY;
                if(result.status!=EngineNativeFrameBatch.Status.COMPLETE)return Run.REJECTED;
                if(result.frameIfCurrent(0,current,now)==null)return Run.DROPPED;
                ready=result;next=0;lastIssued=null;return Run.COMPLETE;
            }
        } catch(RuntimeException failure) {
            return Run.REJECTED;
        } finally {
            synchronized(this) {running=null;}
        }
    }
    /** Issue phases at most once in target order, discarding expired phases.
     * Caller still needs to call pixelsIfCurrent immediately before using pixels. */
    synchronized Phase takeNext(long now) {
        if(closed||ready==null||latest==null||!fresh(latest.request,now))return null;
        while(next<ready.size()) {
            int i=next++;
            if(ready.frameIfCurrent(i,current,now)!=null) {
                lastIssued=new Phase(latest,ready,i);return lastIssued;
            }
        }
        return null;
    }
    synchronized short[] pixelsIfCurrent(Phase phase,long now) {
        if(phase==null||phase!=lastIssued||identity(phase.ticket)==null||!fresh(phase.ticket.request,now))return null;
        return phase.result.frameIfCurrent(phase.index,current,now);
    }
    /** Issue one immutable SDR upload payload; caller must revalidate before GL use.
     * A later phase or identity change invalidates this lease, not an already copied buffer. */
    synchronized EngineNativeSdrUploadPacket claimSdrUpload(Phase phase,long now) {
        if(phase==null||phase.uploadClaimed||phase.ticket.request.transfer!=EngineRgbReconstructionReference.Transfer.SRGB_REC709)return null;
        short[] pixels=pixelsIfCurrent(phase,now);
        if(pixels==null)return null;
        EngineNativeFrameBatch.Request q=phase.ticket.request;
        EngineNativeSdrUploadPacket packet=new EngineNativeSdrUploadPacket(q.w,q.h,q.id.generation,q.id.sequence,phase.target,pixels);
        phase.uploadClaimed=true;return packet;
    }
    synchronized void close() {
        closed=true;current=null;pending=null;latest=null;ready=null;next=0;lastIssued=null;
    }
}
