package dev.lsiwo.motionfg;

final class EngineNativeUploadSlotsTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void invalid(Runnable r) {
        try {r.run();}catch(IllegalStateException expected){checks++;return;}
        throw new AssertionError("Invalid transition accepted");
    }
    // Independent occupancy model; does not assume the ring's allocation order.
    private static void stress(int capacity) {
        EngineNativeUploadSlots ring=new EngineNativeUploadSlots(capacity);
        EngineNativeUploadSlots.Ticket[] live=new EngineNativeUploadSlots.Ticket[capacity];
        EngineNativeUploadSlots.State[] expected=new EngineNativeUploadSlots.State[capacity];
        java.util.ArrayList<EngineNativeUploadSlots.Ticket> stale=new java.util.ArrayList<>();
        EngineNativeUploadSlots foreign=new EngineNativeUploadSlots(capacity);
        stale.add(foreign.reserve());
        java.util.Random random=new java.util.Random(0x4d46474cL+capacity);
        int allocations=0,recycles=0,cancelled=0,consumed=0,pressure=0;
        for(int step=0;step<12000;step++) {
            int k=random.nextInt(capacity),action=random.nextInt(5);
            final EngineNativeUploadSlots.Ticket ticket=live[k];
            EngineNativeUploadSlots.State s=expected[k];
            if(action==0) {
                boolean free=false;
                for(EngineNativeUploadSlots.Ticket t:live)if(t==null)free=true;
                EngineNativeUploadSlots.Ticket next=ring.reserve();
                check((next!=null)==free);
                if(next!=null) {
                    check(next.layer>=0&&next.layer<capacity&&live[next.layer]==null);
                    live[next.layer]=next;expected[next.layer]=EngineNativeUploadSlots.State.UPLOADING;
                    allocations++;
                } else pressure++;
            } else if(action==1) {
                if(s==EngineNativeUploadSlots.State.UPLOADING) {
                    ring.ready(ticket);expected[k]=EngineNativeUploadSlots.State.READY;
                } else invalid(()->ring.ready(ticket));
            } else if(action==2) {
                if(s==EngineNativeUploadSlots.State.UPLOADING||s==EngineNativeUploadSlots.State.READY) {
                    ring.retire(ticket);expected[k]=EngineNativeUploadSlots.State.RETIRING;
                    if(s==EngineNativeUploadSlots.State.UPLOADING)cancelled++;else consumed++;
                } else invalid(()->ring.retire(ticket));
            } else if(action==3) {
                if(s==EngineNativeUploadSlots.State.RETIRING) {
                    ring.recycle(ticket);stale.add(ticket);live[k]=null;expected[k]=null;recycles++;
                } else invalid(()->ring.recycle(ticket));
            } else {
                EngineNativeUploadSlots.Ticket old=stale.get(random.nextInt(stale.size()));
                check(ring.state(old)==null);
                invalid(()->ring.ready(old));invalid(()->ring.retire(old));invalid(()->ring.recycle(old));
            }
            for(int i=0;i<capacity;i++)check(ring.state(live[i])==expected[i]);
        }
        check(allocations>100&&recycles>100&&cancelled>100&&consumed>100&&pressure>100);
        ring.close();ring.close();check(ring.reserve()==null);
        for(EngineNativeUploadSlots.Ticket t:live)check(ring.state(t)==null);
        for(EngineNativeUploadSlots.Ticket t:stale)check(ring.state(t)==null);
        check(foreign.state(stale.get(0))==EngineNativeUploadSlots.State.UPLOADING);
        foreign.close();
    }
    public static void main(String[] args) {
        EngineNativeUploadSlots ring=new EngineNativeUploadSlots(2);
        EngineNativeUploadSlots.Ticket a=ring.reserve(),b=ring.reserve();
        check(a.layer!=b.layer&&ring.reserve()==null);
        check(ring.state(a)==EngineNativeUploadSlots.State.UPLOADING);
        invalid(()->ring.recycle(a));
        ring.ready(a);check(ring.state(a)==EngineNativeUploadSlots.State.READY&&ring.reserve()==null);
        invalid(()->ring.ready(a));invalid(()->ring.recycle(a));
        ring.retire(a);check(ring.state(a)==EngineNativeUploadSlots.State.RETIRING&&ring.reserve()==null);
        invalid(()->ring.retire(a));ring.recycle(a);check(ring.state(a)==null);
        EngineNativeUploadSlots.Ticket c=ring.reserve();
        check(c!=a&&c.layer==a.layer&&ring.state(a)==null);
        invalid(()->ring.ready(a));
        ring.retire(b);check(ring.reserve()==null);ring.recycle(b);
        check(ring.state(b)==null&&ring.reserve()!=null);
        EngineNativeUploadSlots foreign=new EngineNativeUploadSlots(2);
        check(ring.state(foreign.reserve())==null);
        ring.close();check(ring.state(c)==null&&ring.reserve()==null);
        invalid(()->ring.retire(c));
        for(int capacity=2;capacity<=4;capacity++)stress(capacity);
        System.out.println("NATIVE_UPLOAD_SLOTS: "+checks+" checks passed");
    }
}
