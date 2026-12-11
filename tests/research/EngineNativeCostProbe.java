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
    private static void reject(Runnable call) {
        try {call.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Invalid prepared batch accepted");
    }
    private static void fixtures() {
        for(Transfer tr:Transfer.values()) {
            short[] a={0,0,0},b={(short)tr.maximum,(short)tr.maximum,(short)tr.maximum};
            byte[] zero=new byte[48];
            for(double[] phases:new double[][]{{.5},{1./3,2./3},{.25,.5,.75}}) {
                short[][] prepared=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,false,zero);
                for(int i=0;i<phases.length;i++)
                    require(Arrays.equals(prepared[i],EngineRgbReconstructionReference.render(a,b,1,1,tr,phases[i],1,false,zero)),"Prepared fixture mismatch");
            }
            short[][] reset=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,new double[]{.25,.5,.75},1,true,null);
            require(Arrays.equals(reset[0],b)&&reset[0]!=b&&reset[0]!=reset[1],"Reset ownership");
            short[][] duplicate=EngineRgbLutCandidate.renderBatch(a,a,1,1,tr,new double[]{.25,.5},1,false,null);
            require(Arrays.equals(duplicate[0],a)&&duplicate[0]!=duplicate[1],"Duplicate ownership");
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,new double[]{.5,.5},1,false,zero));
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,new double[]{Double.NaN},1,false,zero));
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,new double[]{0},1,false,zero));
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,new double[]{1},1,false,zero));
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,new double[]{.5},1,false,null));
            byte[] bad=zero.clone();java.nio.ByteBuffer.wrap(bad).putDouble(16,.5);
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,new double[]{.5},1,false,bad));
        }
    }
    static String run(String platform) {
        fixtures();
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
                double[] phases={.25,.5,.75};
                require(Arrays.deepEquals(expected,EngineRgbLutCandidate.renderBatch(a,b,w,h,tr,phases,33_333_333L,false,field)),"Prepared warmup mismatch");
                comparisons+=6;
                long[] solve=new long[REPEATS],baseline=new long[REPEATS],lut=new long[REPEATS],prepared=new long[REPEATS];
                for(int r=0;r<REPEATS;r++) {
                    long start=System.nanoTime();
                    byte[] actual=solver.estimate(a,b,w,h,tr.maximum);
                    solve[r]=System.nanoTime()-start;
                    require(Arrays.equals(field,actual),"Nondeterministic JNI field");
                    // Rotate the order of three variants. Equality checking is untimed;
                    // each variant's own validation and allocation remain in the measured interval.
                    for(int k=0;k<3;k++) {
                        int variant=(k+r)%3;
                        start=System.nanoTime();
                        short[][] result=variant==2?EngineRgbLutCandidate.renderBatch(a,b,w,h,tr,phases,33_333_333L,false,field):
                                render(a,b,w,h,tr,field,variant==1);
                        long elapsed=System.nanoTime()-start;
                        (variant==2?prepared:variant==1?lut:baseline)[r]=elapsed;
                        require(Arrays.deepEquals(expected,result),"Reconstruction mismatch "+w+"x"+h+" "+tr+" scene="+scene+" variant="+variant);
                        if(variant!=0)comparisons+=3;
                    }
                }
                groups++;
                report.append("MOTIONFG_NATIVE_COST_NS: platform=").append(platform)
                        .append(" size=").append(w).append('x').append(h).append(" transfer=").append(tr)
                        .append(" scene=").append(scene==0?"translation":"occlusion")
                        .append(" solve=").append(Arrays.toString(solve))
                        .append(" baseline=").append(Arrays.toString(baseline))
                        .append(" lut=").append(Arrays.toString(lut))
                        .append(" prepared=").append(Arrays.toString(prepared)).append('\n');
            }
        require(groups==12&&comparisons==288,"Incomplete cost manifest");
        return report.append("MOTIONFG_NATIVE_COST: groups=12 repeats=3 exact_candidate_phases=288\n").toString();
    }
    public static void main(String[] args) {System.out.print(run("host"));}
}
