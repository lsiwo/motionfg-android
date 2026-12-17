package dev.lsiwo.motionfg;

/** Logical texture-storage preflight for the integrated rolling GLES SR graph.
 * No GL allocations. Includes two original RGBA8 sources, even when borrowed,
 * and the entire existing flow/FG reservation (including its FG output).
 * Driver overhead, default surfaces, other capture buffers and allocator
 * transients must be covered by additional caller headroom.
 */
final class EngineSrGpuMemoryPlan {
    static final int LOW_BYTES_PER_PIXEL=40; // 2 RGBA8 sources + exact LR + LR block shift
    static final int HIGH_BYTES_PER_PIXEL=68; // 2 exact history + motion + Lanczos cache + RGBA8 output
    static final int COMPARATOR_BYTES_PER_PIXEL=36; // 2 exact rebuilds + RGBA8 control

    /** Additional opt-in SR pass policy; independent of the prepared motion-grid range. */
    enum PressureMode {
        TEMPORAL_ALLOWED, SPATIAL_ONLY, SOURCE_ONLY;
        static PressureMode choose(int gpuTier, int thermalTier) {
            if (gpuTier < 0 || thermalTier < 0) return SOURCE_ONLY;
            int pressure = Math.max(gpuTier, thermalTier);
            return pressure >= 2 ? SOURCE_ONLY : pressure == 1 ? SPATIAL_ONLY : TEMPORAL_ALLOWED;
        }
    }

    final int width,height,scale,outputWidth,outputHeight;
    final long sourcePixels,outputPixels,workingBytes,comparatorBytes,flowReserveBytes,totalBytes,budgetBytes;
    private EngineSrGpuMemoryPlan(int width,int height,int scale,int ow,int oh,long source,long output,
            long working,long comparator,long flow,long total,long budget) {
        this.width=width;this.height=height;this.scale=scale;outputWidth=ow;outputHeight=oh;
        sourcePixels=source;outputPixels=output;workingBytes=working;comparatorBytes=comparator;
        flowReserveBytes=flow;totalBytes=total;budgetBytes=budget;
    }

    static EngineSrGpuMemoryPlan create(EngineGpuFrameMemoryPlan flow,int scale,
            int maxTextureSize,long maxOutputPixels,long budgetBytes,boolean diagnosticComparators) {
        if(flow==null||scale<2||scale>4||maxTextureSize<=0||maxOutputPixels<=0||budgetBytes<=0)
            throw new IllegalArgumentException("Invalid SR memory limits");
        int w=flow.pyramidPlan.sourceWidth,h=flow.pyramidPlan.sourceHeight;
        if(w<=0||h<=0||w>maxTextureSize/scale||h>maxTextureSize/scale)
            throw new IllegalArgumentException("SR output exceeds texture size");
        int ow=w*scale,oh=h*scale;
        long source=mul(w,h),output=mul(ow,oh);
        if(output>maxOutputPixels||source!=flow.sourcePixels)
            throw new IllegalArgumentException("SR output pixel limit or inconsistent source");
        long working=add(mul(source,LOW_BYTES_PER_PIXEL),mul(output,HIGH_BYTES_PER_PIXEL));
        long comparator=diagnosticComparators?mul(output,COMPARATOR_BYTES_PER_PIXEL):0;
        long total=add(add(working,comparator),flow.totalBytes);
        if(total>budgetBytes)throw new IllegalArgumentException("SR texture budget exceeded");
        return new EngineSrGpuMemoryPlan(w,h,scale,ow,oh,source,output,working,comparator,
                flow.totalBytes,total,budgetBytes);
    }

    private static long mul(long a,long b){
        if(a<0||b<0||(a!=0&&b>Long.MAX_VALUE/a))
            throw new IllegalArgumentException("SR memory multiplication overflow");
        return a*b;
    }
    private static long add(long a,long b){
        if(a<0||b<0||a>Long.MAX_VALUE-b)
            throw new IllegalArgumentException("SR memory addition overflow");
        return a+b;
    }
}
