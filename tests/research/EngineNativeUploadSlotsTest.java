package dev.lsiwo.motionfg;

final class EngineNativeUploadSlotsTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void invalid(Runnable r) {
        try {r.run();}catch(IllegalStateException expected){checks++;return;}
        throw new AssertionError("Invalid transition accepted");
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
        System.out.println("NATIVE_UPLOAD_SLOTS: "+checks+" checks passed");
    }
}
