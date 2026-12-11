package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import dev.lsiwo.motionfg.EngineRgbReconstructionReference.Transfer;

/** Host CPU microbenchmark on deterministic synthetic fields. No JNI or GPU. */
final class EnginePreparedHostBenchmark {
    private static final int WARMUP=24, REPEATS=21;
    private static final double[] PHASES={.25,.5,.75};
    private static byte[] field(int w,int h) {
        ByteBuffer data=ByteBuffer.allocate(48*w*h);
        for(int dir=0;dir<2;dir++)for(int y=0;y<h;y++)for(int x=0;x<w;x++) {
            int step=dir==0?2:-2;
            int dest=Math.max(0,Math.min(w-1,x+step));
            int back=Math.max(0,Math.min(w-1,dest-step));
            int residual=back-x;
            data.putInt(dest-x).putInt(0).putDouble(1.).putDouble(1./(1.+residual*residual));
        }
        return data.array();
    }
    private static short[][] run(int mode,short[] a,short[] b,int w,int h,Transfer tr,byte[] field) {
        if(mode==2)return EngineRgbLutCandidate.renderBatch(a,b,w,h,tr,PHASES,33_333_333L,false,field);
        short[][] frames=new short[3][];
        for(int i=0;i<3;i++)frames[i]=mode==0?
                EngineRgbReconstructionReference.render(a,b,w,h,tr,PHASES[i],33_333_333L,false,field):
                EngineRgbLutCandidate.render(a,b,w,h,tr,PHASES[i],33_333_333L,false,field);
        return frames;
    }
    private static void equal(short[][] a,short[][] b) {
        if(!Arrays.deepEquals(a,b))throw new AssertionError("Nonidentical output");
    }
    private static long median(long[] values) {
        long[] copy=values.clone();Arrays.sort(copy);return copy[copy.length/2];
    }
    public static void main(String[] args) {
        int comparisons=0;
        for(Transfer tr:Transfer.values())for(int[] size:new int[][]{{16,12},{32,24},{64,64}}) {
            int w=size[0],h=size[1];Random random=new Random(731L);
            short[] a=new short[3*w*h],b=new short[a.length];
            for(int i=0;i<a.length;i++)a[i]=(short)random.nextInt(tr.maximum+1);
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)
                System.arraycopy(a,3*(y*w+Math.max(0,x-2)),b,3*(y*w+x),3);
            byte[] f=field(w,h);short[][] expected=run(0,a,b,w,h,tr,f);
            for(int i=0;i<WARMUP;i++)for(int k=0;k<3;k++)equal(expected,run((k+i)%3,a,b,w,h,tr,f));
            long[][] times=new long[3][REPEATS];
            for(int i=0;i<REPEATS;i++)for(int k=0;k<3;k++) {
                int mode=(i+k)%3;long start=System.nanoTime();
                short[][] result=run(mode,a,b,w,h,tr,f);times[mode][i]=System.nanoTime()-start;
                equal(expected,result);comparisons+=3;
            }
            System.out.printf(java.util.Locale.ROOT,"HOST_PREPARED size=%dx%d transfer=%s baseline_ns=%d lut_ns=%d prepared_ns=%d%n",w,h,tr,median(times[0]),median(times[1]),median(times[2]));
        }
        if(comparisons!=1134)throw new AssertionError("Incomplete benchmark");
        System.out.println("HOST_PREPARED: 6 groups, 21 samples per variant, 1134 timed phase comparisons; no JNI/GPU");
    }
}
