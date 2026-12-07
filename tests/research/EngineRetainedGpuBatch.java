package dev.lsiwo.motionfg;

/** Single GL-thread research lease for one set of retained output textures.
 * Fence callbacks must follow actual producer/consumer completion; this class
 * cannot inspect GL or prove presentation. No cross-context sharing. */
final class EngineRetainedGpuBatch {
    enum State { WRITING, PENDING, READY, DISCARDED, RETIRING }
    static final class Ticket {
        final long generation, sequence;
        private final long older, newer, maxAge, reserve;
        private final long[] targets, deadlines;
        private long lastTime;
        private int next, issued=-1;
        private boolean cancelled;
        private State state=State.WRITING;
        private Ticket(long g,long s,long a,long b,long now,long age,long reserve,long[] targets,long[] deadlines) {
            generation=g;sequence=s;older=a;newer=b;lastTime=now;maxAge=age;this.reserve=reserve;
            this.targets=targets.clone();this.deadlines=deadlines.clone();
        }
        int size() {return targets.length;}
        long target(int index) {return targets[index];}
    }
    private final int capacity;
    private long generation=-1,sequence=-1;
    private Ticket active;
    private boolean closed;
    EngineRetainedGpuBatch(int capacity) {
        if(capacity<1||capacity>3)throw new IllegalArgumentException("Invalid phase capacity");
        this.capacity=capacity;
    }
    void advance(long g,long s) {
        if(closed||g<0||s<0||g<generation||(g==generation&&s<sequence))throw new IllegalArgumentException("Invalid source identity");
        if(g==generation&&s==sequence)return;
        generation=g;sequence=s;
        if(active!=null)cancel(active);
    }
    Ticket begin(long g,long s,long a,long b,long now,long age,long reserve,long[] targets,long[] deadlines) {
        if(closed||active!=null||g!=generation||s!=sequence||g<0||s<0)return null;
        if(a<0||b<=a||now<b||age<=0||reserve<=0||targets==null||deadlines==null
                ||targets.length<1||targets.length>capacity||targets.length!=deadlines.length)return null;
        long lastTarget=a,lastDeadline=b;
        for(int i=0;i<targets.length;i++) {
            if(targets[i]<=lastTarget||targets[i]>=b||deadlines[i]<=lastDeadline)return null;
            lastTarget=targets[i];lastDeadline=deadlines[i];
        }
        if(now-a>age||lastDeadline-a>age||now>=deadlines[0]||reserve>deadlines[0]-now)return null;
        return active=new Ticket(g,s,a,b,now,age,reserve,targets,deadlines);
    }
    State state(Ticket t) {return !closed&&t!=null&&active==t?t.state:null;}
    private void expect(Ticket t,State state) {
        if(state(t)!=state)throw new IllegalStateException("Invalid GPU lease transition");
    }
    private void cancel(Ticket t) {
        t.cancelled=true;t.issued=-1;
        if(t.state==State.READY)t.state=State.DISCARDED;
    }
    /** Abort partial work, but still submit a producer fence after queued commands. */
    void abort(Ticket t) {
        if(state(t)==null||t.state==State.RETIRING)throw new IllegalStateException("Invalid abort");
        cancel(t);
    }
    void submitted(Ticket t) {expect(t,State.WRITING);t.state=State.PENDING;}
    private boolean fresh(Ticket t,long now) {
        if(t.cancelled||t.generation!=generation||t.sequence!=sequence||now<t.lastTime||now-t.older>t.maxAge) {
            cancel(t);return false;
        }
        t.lastTime=now;return true;
    }
    private static boolean fits(Ticket t,int i,long now) {return now<t.deadlines[i]&&t.reserve<=t.deadlines[i]-now;}
    /** Invoke only after the actual producer fence signalled. All phases must
     * be complete before the earliest deadline, otherwise drop the batch. */
    boolean producerComplete(Ticket t,long now) {
        expect(t,State.PENDING);
        boolean ready=fresh(t,now)&&fits(t,0,now);
        if(!ready)cancel(t);
        t.state=ready?State.READY:State.DISCARDED;return ready;
    }
    /** Issue each remaining phase at most once, in order, skipping expired ones. */
    int claim(Ticket t,long now) {
        if(state(t)!=State.READY||!fresh(t,now))return -1;
        t.issued=-1;
        while(t.next<t.size()) {
            int i=t.next++;
            if(fits(t,i,now))return t.issued=i;
        }
        return -1;
    }
    /** Recheck immediately before the single-owner consumer submits its draw. */
    boolean valid(Ticket t,int phase,long now) {
        return state(t)==State.READY&&fresh(t,now)&&phase>=0&&phase==t.issued&&fits(t,phase,now);
    }
    /** Insert a consumer retirement fence after the final use (even if discarded).
     * A cancelled ticket can never release storage before producer completion. */
    void retire(Ticket t) {
        State s=state(t);
        if(s!=State.READY&&s!=State.DISCARDED)throw new IllegalStateException("Producer not complete or foreign lease");
        t.issued=-1;t.state=State.RETIRING;
    }
    void consumerComplete(Ticket t) {expect(t,State.RETIRING);active=null;}
    /** Call only when the owning context is destroyed/lost; never reuse its names. */
    void abandonContext() {closed=true;active=null;}
}
