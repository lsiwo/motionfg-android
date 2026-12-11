package dev.lsiwo.motionfg;

final class EngineRetainedGpuFenceControllerTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("Fence check "+(checks+1));checks++;}
    private static void reject(Runnable r) {try{r.run();}catch(IllegalStateException expected){checks++;return;}throw new AssertionError("Invalid transition accepted");}
    private static final class Fake implements EngineRetainedGpuFenceController.Backend {
        int inserts,polls,deletes;long owned;
        boolean ready,failInsert,failPoll,failDelete;
        Runnable afterPoll=()->{},afterDelete=()->{};
        public long insert(){if(owned!=0)throw new AssertionError("Two fences");inserts++;ready=false;if(failInsert)return 0;return owned=inserts;}
        public boolean signalled(long f){if(f!=owned||f==0)throw new AssertionError("Wrong poll");polls++;if(failPoll)throw new IllegalStateException("poll failure");afterPoll.run();return ready;}
        public void delete(long f){if(f!=owned||!ready)throw new AssertionError("Wrong delete");deletes++;if(failDelete)throw new IllegalStateException("delete failure");owned=0;afterDelete.run();}
    }
    private static EngineRetainedGpuBatch.Ticket begin(EngineRetainedGpuFenceController c,long sequence){return c.begin(4,sequence,100,200,210,300,10,new long[]{125,150,175},new long[]{300,320,340});}
    private static void completionClock() {
        for(int mode=0;mode<5;mode++) {
            Fake f=new Fake();EngineRetainedGpuFenceController c=new EngineRetainedGpuFenceController(3,f);c.advance(4,1);
            EngineRetainedGpuBatch.Ticket t=begin(c,1);c.submitted(t,true);
            long[] now={220};int[] reads={0};
            c.poll(()->{reads[0]++;return now[0];});
            check(reads[0]==0&&c.state(t)==EngineRetainedGpuBatch.State.PENDING);
            f.ready=true;
            if(mode==0)f.afterPoll=()->now[0]=290;
            if(mode==1)f.afterPoll=()->now[0]=291;
            if(mode==2)f.afterDelete=()->now[0]=291;
            if(mode==3)f.afterDelete=()->now[0]=209;
            if(mode==4) {
                reject(()->c.poll(()->{throw new IllegalStateException("clock failure");}));
                check(c.broken()&&c.claim(t,220)==-1&&begin(c,1)==null&&f.deletes==1);
                c.abandonContext();continue;
            }
            c.poll(()->{reads[0]++;return now[0];});
            check(reads[0]==1&&f.deletes==1);
            check(c.state(t)==(mode==0?EngineRetainedGpuBatch.State.READY:EngineRetainedGpuBatch.State.DISCARDED));
            check(c.claim(t,now[0])==(mode==0?0:-1));
            c.retire(t);f.ready=true;c.poll(()->{throw new AssertionError("Retirement must not sample producer clock");});
            check(c.state(t)==null&&f.deletes==2);
        }
        Fake f=new Fake();EngineRetainedGpuFenceController c=new EngineRetainedGpuFenceController(3,f);c.advance(4,1);
        EngineRetainedGpuBatch.Ticket t=begin(c,1);c.submitted(t,true);
        try {c.poll(null);throw new AssertionError("Missing clock accepted");}catch(IllegalArgumentException expected){checks++;}
        check(f.polls==0&&c.state(t)==EngineRetainedGpuBatch.State.PENDING&&!c.broken());
    }
    public static void main(String[] args) {
        Fake f=new Fake();EngineRetainedGpuFenceController c=new EngineRetainedGpuFenceController(3,f);c.advance(4,1);
        EngineRetainedGpuBatch.Ticket t=begin(c,1);check(t!=null);c.poll(()->210);check(f.polls==0);
        reject(()->c.retire(t));check(f.inserts==0);c.submitted(t,true);check(f.inserts==1);reject(()->c.submitted(t,true));
        for(int i=0;i<5;i++){c.poll(()->215);check(c.claim(t,215)==-1&&f.polls==i+1&&f.deletes==0);}
        f.ready=true;c.poll(()->220);check(f.deletes==1&&c.state(t)==EngineRetainedGpuBatch.State.READY);
        for(int i=0;i<3;i++){check(c.claim(t,221+i*2)==i);check(c.valid(t,i,222+i*2));}
        check(c.claim(t,230)==-1);c.retire(t);check(f.inserts==2);check(begin(c,1)==null);c.advance(4,2);c.poll(()->231);check(begin(c,2)==null&&f.deletes==1);
        f.ready=true;c.poll(()->232);check(f.deletes==2&&c.state(t)==null);
        EngineRetainedGpuBatch.Ticket cancelled=begin(c,2);check(cancelled!=null);c.submitted(cancelled,false);f.ready=true;c.poll(()->220);check(c.state(cancelled)==EngineRetainedGpuBatch.State.DISCARDED&&c.claim(cancelled,221)==-1);
        c.retire(cancelled);f.ready=true;c.poll(()->222);check(f.inserts==4&&f.deletes==4);
        EngineRetainedGpuBatch.Ticket stale=begin(c,2);c.submitted(stale,true);c.advance(4,3);c.poll(()->220);check(begin(c,3)==null);f.ready=true;c.poll(()->221);check(c.state(stale)==EngineRetainedGpuBatch.State.DISCARDED);c.retire(stale);f.ready=true;c.poll(()->222);check(f.deletes==6);
        for(int mode=0;mode<4;mode++) {
            Fake bad=new Fake();EngineRetainedGpuFenceController x=new EngineRetainedGpuFenceController(3,bad);x.advance(4,1);EngineRetainedGpuBatch.Ticket q=begin(x,1);
            if(mode==0){bad.failInsert=true;reject(()->x.submitted(q,true));}
            else {x.submitted(q,true);bad.ready=true;if(mode==1){bad.failPoll=true;reject(()->x.poll(()->220));}else if(mode==2){bad.failDelete=true;reject(()->x.poll(()->220));}else{x.poll(()->220);bad.failInsert=true;reject(()->x.retire(q));}}
            check(x.broken());check(begin(x,1)==null);check(x.claim(q,220)==-1&&!x.valid(q,0,220));reject(()->x.poll(()->220));int deletes=bad.deletes;x.abandonContext();check(bad.deletes==deletes&&begin(x,1)==null);
        }
        completionClock();
        System.out.println("RETAINED_GPU_FENCES: "+checks+" nonblocking and failure checks passed (mock backend)");
    }
}
