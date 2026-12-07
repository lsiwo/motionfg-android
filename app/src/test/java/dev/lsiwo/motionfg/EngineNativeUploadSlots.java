package dev.lsiwo.motionfg;

/** Single-owner bounded upload/consumer lifetime state machine. */
final class EngineNativeUploadSlots {
    enum State { UPLOADING, READY, RETIRING }
    static final class Ticket {
        final int layer;
        private State state=State.UPLOADING;
        private Ticket(int layer) {this.layer=layer;}
    }
    private final Ticket[] active;
    private int next;
    private boolean closed;
    EngineNativeUploadSlots(int count) {
        if(count<2||count>4)throw new IllegalArgumentException("Invalid ring capacity");
        active=new Ticket[count];
    }
    Ticket reserve() {
        if(closed)return null;
        for(int i=0;i<active.length;i++) {
            int k=(next+i)%active.length;
            if(active[k]==null) {
                next=(k+1)%active.length;return active[k]=new Ticket(k);
            }
        }
        return null;
    }
    State state(Ticket t) {
        return !closed&&t!=null&&t.layer>=0&&t.layer<active.length&&active[t.layer]==t?t.state:null;
    }
    void ready(Ticket t) {
        if(state(t)!=State.UPLOADING)throw new IllegalStateException("Not uploading");
        t.state=State.READY;
    }
    void retire(Ticket t) {
        State s=state(t);
        if(s!=State.UPLOADING&&s!=State.READY)throw new IllegalStateException("Not active");
        t.state=State.RETIRING;
    }
    void recycle(Ticket t) {
        if(state(t)!=State.RETIRING)throw new IllegalStateException("Not retiring");
        active[t.layer]=null;
    }
    void close() {
        closed=true;java.util.Arrays.fill(active,null);
    }
}
