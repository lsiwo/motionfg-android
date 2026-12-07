package dev.lsiwo.motionfg;

/** Test-only retained-output capacity. The base estimate includes one FP16
 * reconstruction target, two RGBA8 sources and an RGBA8 validation target.
 * Reserve the same conservative 8 bytes/pixel for every additional output.
 * Never coarsen the existing flow plan to fit more generated frames. */
final class EnginePreparedGpuCapacity {
    private EnginePreparedGpuCapacity() {}
    static int choose(int w,int h,long baseBytes,long budget,int requestedPhases) {
        if(w<=0||h<=0||requestedPhases<1||requestedPhases>3||budget<=0)
            throw new IllegalArgumentException("Invalid retained GPU capacity");
        long pixels=(long)w*h;
        if(pixels>Long.MAX_VALUE/22||baseBytes<22*pixels)
            throw new IllegalArgumentException("Invalid base texture estimate");
        if(baseBytes>budget)return 0;
        long outputBytes=8*pixels;
        return 1+(int)Math.min(requestedPhases-1,(budget-baseBytes)/outputBytes);
    }
    static long total(int w,int h,long baseBytes,long budget,int phases) {
        if(choose(w,h,baseBytes,budget,phases)!=phases)
            throw new IllegalArgumentException("Retained outputs exceed budget");
        return baseBytes+8L*w*h*(phases-1);
    }
}
