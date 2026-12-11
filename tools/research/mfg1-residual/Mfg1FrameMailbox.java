package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.util.function.LongSupplier;

/** Bounded frame-level research integration. Caller supplies genuine grayscale or explicitly typed RGB
 * SDR observations and an external worker that owns the GPU provider. No live
 * capture or presentation call. One pending, one running, one consumable result.
 * Identity/lease must be checked again at actual use, with caller serialization. */
final class Mfg1FrameMailbox implements AutoCloseable {
    enum Run { IDLE, BUSY, DROPPED, REAL_ONLY, REJECTED, COMPLETE }
    static final class Job {
        final long generation, sequence, older, newer, target, deadline, maxAge;
        final long pre, infer, post, reserve;
        final int width,height;
        final boolean reset;
        private final byte[] a,b;
        private final short[] rgbA,rgbB;
        final EngineNeuralFgFrameReference.RgbTransfer transfer;
        Job(long generation,long sequence,byte[] a,byte[] b,int width,int height,
                long older,long newer,long target,long deadline,long maxAge,
                long pre,long infer,long post,long reserve,boolean reset) {
            long n=(long)width*height;
            if(generation<0||sequence<0||width<=0||height<=0||n>4096||
                    a==null||b==null||a.length!=n||b.length!=n||
                    older<0||newer<=older||target<=older||target>=newer||
                    deadline<=newer||maxAge<=0||pre<=0||infer<=0||post<=0||reserve<=0)
                throw new IllegalArgumentException("Invalid MFG1 frame request");
            this.generation=generation;this.sequence=sequence;
            this.a=a.clone();this.b=b.clone();this.rgbA=null;this.rgbB=null;this.transfer=null;
            this.width=width;this.height=height;
            this.older=older;this.newer=newer;this.target=target;this.deadline=deadline;
            this.maxAge=maxAge;this.pre=pre;this.infer=infer;this.post=post;
            this.reserve=reserve;this.reset=reset;
        }
        /** Explicit full-range sRGB/Rec.709 RGB code values. Never infer transfer
         * from pixel contents or admit PQ to the grayscale-trained model. */
        Job(long generation,long sequence,short[] a,short[] b,int width,int height,
                EngineNeuralFgFrameReference.RgbTransfer transfer,
                long older,long newer,long target,long deadline,long maxAge,
                long pre,long infer,long post,long reserve,boolean reset) {
            long n=(long)width*height;
            if(generation<0||sequence<0||width<=0||height<=0||n>4096||
                    transfer!=EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709||
                    a==null||b==null||a.length!=3*n||b.length!=3*n||
                    older<0||newer<=older||target<=older||target>=newer||
                    deadline<=newer||maxAge<=0||pre<=0||infer<=0||post<=0||reserve<=0)
                throw new IllegalArgumentException("Invalid MFG1 RGB request");
            this.rgbA=a.clone();this.rgbB=b.clone();
            for(short[] image:new short[][]{rgbA,rgbB})for(short value:image)
                if(value<0||value>255)throw new IllegalArgumentException("Invalid SDR RGB code");
            this.a=null;this.b=null;this.transfer=transfer;
            this.generation=generation;this.sequence=sequence;
            this.width=width;this.height=height;
            this.older=older;this.newer=newer;this.target=target;this.deadline=deadline;
            this.maxAge=maxAge;this.pre=pre;this.infer=infer;this.post=post;
            this.reserve=reserve;this.reset=reset;
        }
        boolean rgb(){return transfer!=null;}
        boolean duplicate(){return rgb()?Arrays.equals(rgbA,rgbB):Arrays.equals(a,b);}
    }
    private static final class Ticket {
        final Job job;
        Ticket(Job job){this.job=job;}
    }
    static final class Frame {
        final long generation,sequence,target;
        final int width,height;
        private final Ticket ticket;
        private final long started;
        private final byte[] pixels;
        private final short[] rgb;
        final EngineNeuralFgFrameReference.RgbTransfer transfer;
        private Frame(Ticket ticket,long started,byte[] pixels,short[] rgb){
            Job j=ticket.job;
            this.ticket=ticket;this.started=started;this.pixels=pixels==null?null:pixels.clone();
            this.rgb=rgb==null?null:rgb.clone();this.transfer=j.transfer;
            generation=j.generation;sequence=j.sequence;target=j.target;
            width=j.width;height=j.height;
        }
    }
    private final EngineModelCatalog.Approval approval;
    private final EngineInferenceWorker.BatchProvider provider;
    private long generation=-1,sequence=-1;
    private Ticket pending,running,latest;
    private Frame ready,issued;
    private boolean closed;
    Mfg1FrameMailbox(EngineModelCatalog.Approval approval,EngineInferenceWorker.BatchProvider provider){
        if(approval==null||approval.deployment()||
                approval.contract!=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1||provider==null)
            throw new IllegalArgumentException("Research FG approval required");
        this.approval=approval;this.provider=provider;
    }
    synchronized void advance(long gen,long seq){
        if(closed||gen<0||seq<0||gen<generation||(gen==generation&&seq<sequence))
            throw new IllegalArgumentException("Invalid identity advance");
        if(gen!=generation||seq!=sequence){
            generation=gen;sequence=seq;pending=null;latest=null;ready=null;issued=null;
        }
    }
    private EngineInferenceGate.Reason before(Job j,long now){
        if(closed)return EngineInferenceGate.Reason.UNAVAILABLE;
        if(now<j.newer)return EngineInferenceGate.Reason.INVALID;
        return EngineInferenceGate.before(true,true,j.generation,j.sequence,generation,sequence,
                j.older,now,j.deadline,j.maxAge,j.pre,j.infer,j.post,j.reserve);
    }
    synchronized EngineInferenceGate.Reason submit(Job job,long now){
        if(job==null)return EngineInferenceGate.Reason.INVALID;
        EngineInferenceGate.Reason reason=before(job,now);
        if(reason==EngineInferenceGate.Reason.READY){
            pending=latest=new Ticket(job);ready=null;issued=null;
        }
        return reason;
    }
    private synchronized boolean current(Ticket ticket,long started,long now){
        Job j=ticket.job;
        return !closed&&latest==ticket&&now>=j.newer&&
                EngineInferenceGate.after(j.generation,j.sequence,generation,sequence,
                        j.older,started,now,j.deadline,j.maxAge,j.reserve,true)
                        ==EngineInferenceGate.Reason.READY;
    }
    Run runNext(LongSupplier clock){
        if(clock==null)throw new IllegalArgumentException("Monotonic clock required");
        final Ticket ticket;
        synchronized(this){
            if(running!=null)return Run.BUSY;
            if(closed||pending==null)return Run.IDLE;
            running=ticket=pending;pending=null;
        }
        Job j=ticket.job;
        try{
            final long started=clock.getAsLong();
            synchronized(this){
                if(latest!=ticket||before(j,started)!=EngineInferenceGate.Reason.READY)return Run.DROPPED;
            }
            if(j.reset||j.newer-j.older>100_000_000L||j.duplicate())
                return Run.REAL_ONLY;
            // Bounded but synchronous pair preparation is confined to this worker.
            EngineNeuralFgFrameReference.Pair pair=j.rgb()?null:
                    EngineNeuralFgFrameReference.prepare(j.a,j.b,j.width,j.height);
            EngineNeuralFgFrameReference.RgbPair rgbPair=j.rgb()?
                    EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(j.rgbA,j.rgbB,j.width,j.height,j.transfer):null;
            long prepared=clock.getAsLong();
            if(!current(ticket,started,prepared))return Run.DROPPED;
            // Re-admit remaining costs after preparation, not just at enqueue.
            long left=j.deadline-prepared;
            if(j.infer>left||j.post>left-j.infer||j.reserve>left-j.infer-j.post)return Run.DROPPED;
            double phase=(double)(j.target-j.older)/(j.newer-j.older);
            java.util.function.BooleanSupplier active=()->current(ticket,started,clock.getAsLong());
            byte[] pixels=pair==null?null:pair.renderWithResearchProvider(phase,j.newer-j.older,false,approval,provider,active);
            short[] rgb=rgbPair==null?null:rgbPair.renderWithLumaResearchProvider(phase,j.newer-j.older,false,approval,provider,active);
            long finished=clock.getAsLong();
            synchronized(this){
                if(!current(ticket,started,finished))return Run.DROPPED;
                if(j.rgb()){
                    if(rgb==null||rgb.length!=3*j.width*j.height)return Run.REJECTED;
                    for(short value:rgb)if(value<0||value>255)return Run.REJECTED;
                }else if(pixels==null||pixels.length!=j.width*j.height)return Run.REJECTED;
                ready=new Frame(ticket,started,pixels,rgb);return Run.COMPLETE;
            }
        }catch(RuntimeException failure){
            return Run.REJECTED;
        }finally{
            synchronized(this){running=null;}
        }
    }
    synchronized Frame take(long now){
        Frame frame=ready;ready=null;
        if(frame==null||!current(frame.ticket,frame.started,now))return null;
        issued=frame;return frame;
    }
    /** Returns an owned copy only while the issued lease is current. No API
     * can revoke an already copied array; presentation owner must serialize use. */
    synchronized byte[] pixelsIfCurrent(Frame frame,long now){
        return frame!=null&&frame==issued&&frame.pixels!=null&&current(frame.ticket,frame.started,now)?frame.pixels.clone():null;
    }
    synchronized short[] rgbIfCurrent(Frame frame,long now){
        return frame!=null&&frame==issued&&frame.rgb!=null&&current(frame.ticket,frame.started,now)?frame.rgb.clone():null;
    }
    @Override public synchronized void close(){
        closed=true;pending=null;latest=null;ready=null;issued=null;
    }
}
