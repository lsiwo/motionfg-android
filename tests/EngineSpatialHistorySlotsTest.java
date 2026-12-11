package dev.lsiwo.motionfg;

final class EngineSpatialHistorySlotsTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void rejects(Runnable action){
        try{action.run();}catch(IllegalArgumentException|IllegalStateException expected){return;}
        throw new AssertionError("Invalid history action accepted");
    }
    private static EngineSpatialHistorySlots.Ticket next(EngineSpatialHistorySlots slots,
            long generation,long session,long id,long timestamp,float scene) {
        return slots.begin(generation,session,id,true,64,48,0,0,timestamp,0,scene);
    }
    public static void main(String[] args){
        EngineSpatialHistorySlots slots=new EngineSpatialHistorySlots();
        EngineSpatialHistorySlots.Ticket a=next(slots,1,1,1,1_000_000_000L,0);
        check(a.writeSlot==0&&a.historySlot==-1&&a.maxHistoryWeight==0,"first");
        rejects(()->next(slots,1,1,2,1_016_000_000L,0));
        rejects(()->slots.commit(null));
        slots.commit(a);
        rejects(()->slots.commit(a));
        rejects(()->next(slots,1,1,1,1_016_000_000L,0));
        rejects(()->slots.begin(1,1,2,false,64,48,0,0,1_016_000_000L,0,0));
        EngineSpatialHistorySlots.Ticket b=next(slots,1,1,2,1_016_000_000L,0);
        check(b.writeSlot==1&&b.historySlot==0&&b.maxHistoryWeight>0,"adjacent");
        EngineSpatialHistorySlots other=new EngineSpatialHistorySlots();
        EngineSpatialHistorySlots.Ticket foreign=next(other,1,1,2,1_016_000_000L,0);
        rejects(()->slots.commit(foreign));rejects(()->slots.abort(a));
        slots.commit(b);other.abort(foreign);
        EngineSpatialHistorySlots.Ticket gap=next(slots,1,1,4,1_032_000_000L,0);
        check(gap.historySlot==-1&&gap.maxHistoryWeight==0,"identity gap");slots.commit(gap);
        EngineSpatialHistorySlots.Ticket cut=next(slots,1,1,5,1_048_000_000L,.8f);
        check(cut.historySlot==-1&&cut.maxHistoryWeight==0,"scene cut");slots.commit(cut);
        EngineSpatialHistorySlots.Ticket after=next(slots,1,1,6,1_064_000_000L,0);
        check(after.historySlot==cut.writeSlot,"current genuine anchor after cut");slots.abort(after);
        rejects(()->slots.commit(after));
        EngineSpatialHistorySlots.Ticket aborted=next(slots,1,1,7,1_080_000_000L,0);
        check(aborted.historySlot==-1,"abort reset");slots.commit(aborted);
        EngineSpatialHistorySlots.Ticket gen=next(slots,2,1,1,1_096_000_000L,0);
        check(gen.historySlot==-1,"context lifetime");slots.commit(gen);
        EngineSpatialHistorySlots.Ticket session=next(slots,2,2,1,1_112_000_000L,0);
        check(session.historySlot==-1,"session");slots.commit(session);
        EngineSpatialHistorySlots.Ticket rotation=slots.begin(2,2,2,true,64,48,90,0,1_128_000_000L,0,0);
        check(rotation.historySlot==-1,"rotation");slots.commit(rotation);
        EngineSpatialHistorySlots.Ticket geometry=slots.begin(2,2,3,true,48,64,90,0,1_144_000_000L,0,0);
        check(geometry.historySlot==-1,"geometry");slots.commit(geometry);
        EngineSpatialHistorySlots.Ticket color=slots.begin(2,2,4,true,48,64,90,1,1_160_000_000L,0,0);
        check(color.historySlot==-1,"color");slots.commit(color);
        EngineSpatialHistorySlots.Ticket stale=slots.begin(2,2,5,true,48,64,90,1,1_360_000_000L,0,0);
        check(stale.historySlot==-1,"timestamp gap");slots.commit(stale);
        EngineSpatialHistorySlots.Ticket nonmonotonic=slots.begin(2,2,6,true,48,64,90,1,1_359_000_000L,0,0);
        check(nonmonotonic.historySlot==-1,"timestamp regression");slots.commit(nonmonotonic);
        EngineSpatialHistorySlots.Ticket excessive=slots.begin(2,2,7,true,48,64,90,1,1_375_000_000L,33,0);
        check(excessive.historySlot==-1,"motion discontinuity");slots.commit(excessive);
        EngineSpatialHistorySlots.Ticket lost=next(slots,3,2,1,1_391_000_000L,0);
        slots.reset();rejects(()->slots.commit(lost));
        int transitions=0;long frame=0;int anchor=-1;
        for(int i=1;i<=10000;i++){
            boolean skip=i%7==0,abort=i%11==0;
            frame+=skip?2:1;
            EngineSpatialHistorySlots.Ticket t=next(slots,4,9,frame,2_000_000_000L+16_000_000L*i,0);
            check(t.historySlot==(anchor>=0&&!skip?anchor:-1),"model history");
            check(t.writeSlot==(anchor<0?0:1-anchor),"model target");
            check(t.historySlot!=t.writeSlot,"no alias");
            if(abort){slots.abort(t);anchor=-1;}else{slots.commit(t);anchor=t.writeSlot;}
            transitions++;
        }
        System.out.println("SPATIAL_HISTORY_SLOTS: "+transitions+" transitions and metadata/failure fixtures passed");
    }
}
