package dev.lsiwo.motionfg;

import java.util.Arrays;
import dev.lsiwo.motionfg.EngineRgbReconstructionReference.Transfer;

/** Host and opt-in Android CPU reference cost probe. Never a real-time or GPU benchmark. */
final class EngineNativeCostProbe {
    private static final int REPEATS=3;
    private static void require(boolean value,String reason) {
        if(!value)throw new AssertionError(reason);
    }
    private static short[][] render(short[] a,short[] b,int w,int h,Transfer tr,byte[] field,boolean lut) {
        short[][] frames=new short[3][];
        for(int i=0;i<3;i++) {
            double t=(i+1)*.25;
            frames[i]=lut?EngineRgbLutCandidate.render(a,b,w,h,tr,t,33_333_333L,false,field):
                    EngineRgbReconstructionReference.render(a,b,w,h,tr,t,33_333_333L,false,field);
        }
        return frames;
    }
    static String run(String platform) {
        require("host".equals(platform)||"android".equals(platform),"Unknown platform");
        EngineNativeFrameBatch.Solver solver=EngineNativeFrameBatch.openNative();
        require(solver!=null,"Missing JNI");
        StringBuilder report=new StringBuilder();
        int groups=0,comparisons=0;
        for(int[] size:new int[][]{{16,12},{32,24},{64,64}})for(Transfer tr:Transfer.values())
            for(int scene=0;scene<2;scene++) {
                int w=size[0],h=size[1],n=w*h;
                short[] a=new short[3*n],b=new short[3*n];
                // Nonlinear code patterns across the entire transfer code range.
                for(int i=0;i<a.length;i++)a[i]=(short)((i*73L+i*i*19L+17L*scene)%(tr.maximum+1));
                for(int y=0;y<h;y++)for(int x=0;x<w;x++) {
                    int j=y*w+x,src=y*w+Math.max(0,x-2);
                    System.arraycopy(a,3*src,b,3*j,3);
                    if(scene==1&&x>=w/3&&x<w/2&&y>=h/3&&y<h*2/3)
                        for(int c=0;c<3;c++)b[3*j+c]=(short)(tr.maximum-b[3*j+c]);
                }
                byte[] field=solver.estimate(a,b,w,h,tr.maximum);
                require(EngineNativeMotionReference.valid(field,w,h),"Invalid reference field");
                short[][] expected=render(a,b,w,h,tr,field,false);
                require(Arrays.deepEquals(expected,render(a,b,w,h,tr,field,true)),"LUT warmup mismatch");
                comparisons+=3;
                long[] solve=new long[REPEATS],baseline=new long[REPEATS],lut=new long[REPEATS];
                for(int r=0;r<REPEATS;r++) {
                    long start=System.nanoTime();
                    byte[] actual=solver.estimate(a,b,w,h,tr.maximum);
                    solve[r]=System.nanoTime()-start;
                    require(Arrays.equals(field,actual),"Nondeterministic JNI field");
                    // Alternate order; validation and comparison excluded from timing.
                    for(int k=0;k<2;k++) {
                        boolean candidate=((k+r)&1)==1;
                        start=System.nanoTime();
                        short[][] result=render(a,b,w,h,tr,field,candidate);
                        long elapsed=System.nanoTime()-start;
                        (candidate?lut:baseline)[r]=elapsed;
                        require(Arrays.deepEquals(expected,result),"Reconstruction mismatch "+w+"x"+h+" "+tr+" scene="+scene);
                        if(candidate)comparisons+=3;
                    }
                }
                groups++;
                report.append("MOTIONFG_NATIVE_COST_NS: platform=").append(platform)
                        .append(" size=").append(w).append('x').append(h).append(" transfer=").append(tr)
                        .append(" scene=").append(scene==0?"translation":"occlusion")
                        .append(" solve=").append(Arrays.toString(solve))
                        .append(" baseline=").append(Arrays.toString(baseline))
                        .append(" lut=").append(Arrays.toString(lut)).append('\n');
            }
        require(groups==12&&comparisons==144,"Incomplete cost manifest");
        return report.append("MOTIONFG_NATIVE_COST: groups=12 repeats=3 exact_candidate_phases=144\n").toString();
    }
    public static void main(String[] args) {System.out.print(run("host"));}
}
