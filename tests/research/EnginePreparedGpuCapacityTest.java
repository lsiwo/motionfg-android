package dev.lsiwo.motionfg;

final class EnginePreparedGpuCapacityTest {
    private static int checks;
    private static void check(boolean ok) {
        if(!ok)throw new AssertionError("Capacity check "+(checks+1));checks++;
    }
    private static void reject(Runnable action) {
        try {action.run();}catch(IllegalArgumentException expected){checks++;return;}
        throw new AssertionError("Invalid capacity accepted");
    }
    public static void main(String[] args) {
        int w=640,h=360;long base=24L*w*h,extra=8L*w*h;
        check(EnginePreparedGpuCapacity.choose(w,h,base,base-1,3)==0);
        check(EnginePreparedGpuCapacity.choose(w,h,base,base,3)==1);
        check(EnginePreparedGpuCapacity.choose(w,h,base,base+extra-1,3)==1);
        check(EnginePreparedGpuCapacity.choose(w,h,base,base+extra,3)==2);
        check(EnginePreparedGpuCapacity.choose(w,h,base,base+2*extra-1,3)==2);
        check(EnginePreparedGpuCapacity.choose(w,h,base,base+2*extra,3)==3);
        check(EnginePreparedGpuCapacity.choose(w,h,base,Long.MAX_VALUE,1)==1);
        check(EnginePreparedGpuCapacity.choose(w,h,base,Long.MAX_VALUE,2)==2);
        check(EnginePreparedGpuCapacity.total(w,h,base,base+2*extra,3)==base+2*extra);
        check(EnginePreparedGpuCapacity.total(w,h,base,base,1)==base);
        reject(()->EnginePreparedGpuCapacity.total(w,h,base,base+extra,3));
        reject(()->EnginePreparedGpuCapacity.choose(0,h,base,base,3));
        reject(()->EnginePreparedGpuCapacity.choose(w,h,base,base,0));
        reject(()->EnginePreparedGpuCapacity.choose(w,h,base,base,4));
        reject(()->EnginePreparedGpuCapacity.choose(w,h,22L*w*h-1,base,3));
        reject(()->EnginePreparedGpuCapacity.choose(Integer.MAX_VALUE,Integer.MAX_VALUE,Long.MAX_VALUE,Long.MAX_VALUE,3));
        check(EnginePreparedGpuCapacity.choose(1920,1080,48_000_000L,64L*1024*1024,3)==2);
        check(EnginePreparedGpuCapacity.choose(1280,720,22_000_000L,64L*1024*1024,3)==3);
        check(EnginePreparedGpuCapacity.choose(1,1,Long.MAX_VALUE-8,Long.MAX_VALUE,3)==2);
        check(EnginePreparedGpuCapacity.total(1,1,Long.MAX_VALUE-8,Long.MAX_VALUE,2)==Long.MAX_VALUE);
        if(checks!=20)throw new AssertionError("Incomplete manifest");
        System.out.println("PREPARED_GPU_CAPACITY: 20 budget and overflow checks passed");
    }
}
