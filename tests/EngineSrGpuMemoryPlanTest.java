package dev.lsiwo.motionfg;

final class EngineSrGpuMemoryPlanTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void reject(Runnable action){
        try{action.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Invalid memory plan accepted");
    }
    public static void main(String[] args){
        verifyPressureModes();

        int cases=0;
        for(int w=8;w<=32;w++)for(int h=8;h<=24;h++)for(int s=2;s<=4;s++){
            final int scale=s;
            EngineGpuFrameMemoryPlan flow=EngineGpuFrameMemoryPlan.create(w,h,1,8,4096,(long)w*h,1L<<30);
            long lr=(long)w*h,hr=lr*scale*scale;
            long working=lr*(2*4+16+16)+hr*(2*16+16+16+4);
            long control=hr*(2*16+4),total=flow.totalBytes+working+control;
            EngineSrGpuMemoryPlan plan=EngineSrGpuMemoryPlan.create(flow,scale,4096,hr,total,true);
            check(plan.outputWidth==w*scale&&plan.outputHeight==h*scale,"geometry");
            check(plan.sourcePixels==lr&&plan.outputPixels==hr,"pixels");
            check(plan.workingBytes==working&&plan.comparatorBytes==control&&plan.totalBytes==total,"inventory");
            check(plan.flowReserveBytes==flow.totalBytes&&plan.budgetBytes==total,"shared budget");
            EngineSrGpuMemoryPlan plain=EngineSrGpuMemoryPlan.create(flow,scale,4096,hr,total-control,false);
            check(plain.totalBytes==total-control&&plain.comparatorBytes==0,"no comparators");
            reject(()->EngineSrGpuMemoryPlan.create(flow,scale,4096,hr,total-1,true));
            reject(()->EngineSrGpuMemoryPlan.create(flow,scale,4096,hr-1,total,true));
            final int smallLimit=Math.max(w,h)*scale-1;
            reject(()->EngineSrGpuMemoryPlan.create(flow,scale,smallLimit,hr,total,true));
            cases++;
        }
        EngineGpuFrameMemoryPlan flow=EngineGpuFrameMemoryPlan.create(640,360,1,8,4096,640L*360,1L<<30);
        reject(()->EngineSrGpuMemoryPlan.create(flow,4,4096,640L*360*16,64L*1024*1024,false));
        reject(()->EngineSrGpuMemoryPlan.create(flow,1,4096,Long.MAX_VALUE,Long.MAX_VALUE,false));
        reject(()->EngineSrGpuMemoryPlan.create(flow,5,4096,Long.MAX_VALUE,Long.MAX_VALUE,false));
        reject(()->EngineSrGpuMemoryPlan.create(null,2,4096,Long.MAX_VALUE,Long.MAX_VALUE,false));
        reject(()->EngineSrGpuMemoryPlan.create(flow,2,0,Long.MAX_VALUE,Long.MAX_VALUE,false));
        reject(()->EngineSrGpuMemoryPlan.create(flow,2,4096,0,Long.MAX_VALUE,false));
        reject(()->EngineSrGpuMemoryPlan.create(flow,2,4096,Long.MAX_VALUE,0,false));
        System.out.println("SR_GPU_MEMORY_PLAN: "+cases+" geometries and exact budget/limit boundaries passed");
    }
    private static void verifyPressureModes() {
        EngineSrGpuMemoryPlan.PressureMode[] want={
                EngineSrGpuMemoryPlan.PressureMode.TEMPORAL_ALLOWED,
                EngineSrGpuMemoryPlan.PressureMode.SPATIAL_ONLY,
                EngineSrGpuMemoryPlan.PressureMode.SOURCE_ONLY,
                EngineSrGpuMemoryPlan.PressureMode.SOURCE_ONLY};
        for(int gpu=0;gpu<4;gpu++)for(int thermal=0;thermal<4;thermal++)
            if(EngineSrGpuMemoryPlan.PressureMode.choose(gpu,thermal)!=want[Math.max(gpu,thermal)])
                throw new AssertionError("SR must honor the stricter GPU/thermal pressure");
        if(EngineSrGpuMemoryPlan.PressureMode.choose(-1,0)!=want[2]
                ||EngineSrGpuMemoryPlan.PressureMode.choose(0,-1)!=want[2])
            throw new AssertionError("invalid input must not enable an SR pass");
    }
}
