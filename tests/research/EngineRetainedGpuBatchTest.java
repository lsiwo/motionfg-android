package dev.lsiwo.motionfg;

final class EngineRetainedGpuBatchTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("Lease check "+(checks+1));checks++;}
    private static void reject(Runnable r) {try{r.run();}catch(IllegalStateException|IllegalArgumentException expected){checks++;return;}throw new AssertionError("Invalid transition accepted");}
    private static EngineRetainedGpuBatch.Ticket begin(EngineRetainedGpuBatch b,long g,long s,int count) {
        long[] targets=new long[count],deadlines=new long[count];
        for(int i=0;i<count;i++){targets[i]=100+100*(i+1)/(count+1);deadlines[i]=300+20*i;}
        return b.begin(g,s,100,200,210,300,10,targets,deadlines);
    }
    public static void main(String[] args) {
        for(int n=1;n<=3;n++) {
            EngineRetainedGpuBatch b=new EngineRetainedGpuBatch(n);b.advance(4,1);
            EngineRetainedGpuBatch.Ticket t=begin(b,4,1,n);
            check(t!=null&&t.size()==n);check(b.state(t)==EngineRetainedGpuBatch.State.WRITING);
            check(begin(b,4,1,n)==null);check(b.claim(t,210)==-1);reject(()->b.consumerComplete(t));
            b.submitted(t);check(b.claim(t,215)==-1);reject(()->b.retire(t));
            check(b.producerComplete(t,220));check(b.state(t)==EngineRetainedGpuBatch.State.READY);
            for(int i=0;i<n;i++) {check(b.claim(t,221+2*i)==i);check(b.valid(t,i,222+2*i));check(!b.valid(t,i-1,222+2*i));}
            check(b.claim(t,230)==-1);check(!b.valid(t,n-1,230));
            b.retire(t);check(begin(b,4,1,n)==null);check(!b.valid(t,0,231));
            b.consumerComplete(t);check(b.state(t)==null);reject(()->b.consumerComplete(t));
            EngineRetainedGpuBatch.Ticket next=begin(b,4,1,n);check(next!=null&&next!=t);b.abort(next);b.submitted(next);
            check(!b.producerComplete(next,220));b.retire(next);b.consumerComplete(next);check(b.state(next)==null);
        }
        EngineRetainedGpuBatch b=new EngineRetainedGpuBatch(3);b.advance(4,1);
        EngineRetainedGpuBatch.Ticket t=begin(b,4,1,3);b.submitted(t);b.advance(4,2);
        check(begin(b,4,2,3)==null);check(!b.producerComplete(t,220));check(b.claim(t,220)==-1);b.retire(t);b.consumerComplete(t);
        EngineRetainedGpuBatch.Ticket late=begin(b,4,2,3);b.submitted(late);check(!b.producerComplete(late,291));b.retire(late);b.consumerComplete(late);
        EngineRetainedGpuBatch.Ticket skip=begin(b,4,2,3);b.submitted(skip);check(b.producerComplete(skip,290));check(b.claim(skip,291)==1);check(b.valid(skip,1,310));check(!b.valid(skip,1,311));check(b.claim(skip,311)==2);b.advance(5,0);check(!b.valid(skip,2,311));check(begin(b,5,0,3)==null);b.retire(skip);b.consumerComplete(skip);
        EngineRetainedGpuBatch.Ticket reverse=begin(b,5,0,3);b.submitted(reverse);check(b.producerComplete(reverse,220));check(b.claim(reverse,219)==-1);check(b.state(reverse)==EngineRetainedGpuBatch.State.DISCARDED);b.retire(reverse);b.consumerComplete(reverse);
        check(b.begin(5,0,100,200,210,200,10,new long[]{150},new long[]{301})==null);
        check(b.begin(5,0,100,200,210,300,10,new long[]{150,150},new long[]{300,320})==null);
        check(b.begin(5,0,100,200,210,300,10,new long[]{150},new long[]{215})==null);
        reject(()->b.advance(4,9));
        EngineRetainedGpuBatch other=new EngineRetainedGpuBatch(3);other.advance(5,0);EngineRetainedGpuBatch.Ticket foreign=begin(other,5,0,3);reject(()->b.submitted(foreign));
        EngineRetainedGpuBatch.Ticket last=begin(b,5,0,3);check(last!=null);b.abandonContext();check(b.state(last)==null);check(begin(b,5,0,3)==null);reject(()->b.submitted(last));
        System.out.println("RETAINED_GPU_LEASE: "+checks+" lifecycle checks passed (simulated fences)");
    }
}
