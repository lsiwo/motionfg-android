package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import dev.lsiwo.motionfg.EngineRgbReconstructionReference.Transfer;

/** Independent deterministic synthetic fields; does not invoke JNI. */
final class EnginePreparedParityTest {
    private static byte[] field(int w,int h,Random random) {
        int n=w*h;
        int[][] dx=new int[2][n],dy=new int[2][n];
        double[][] c=new double[2][n];
        for(int k=0;k<2;k++)for(int i=0;i<n;i++) {
            int x=i%w,y=i/w;
            dx[k][i]=Math.max(0,Math.min(w-1,x+random.nextInt(9)-4))-x;
            dy[k][i]=Math.max(0,Math.min(h-1,y+random.nextInt(9)-4))-y;
            c[k][i]=random.nextInt(9)/8.;
        }
        ByteBuffer b=ByteBuffer.allocate(48*n);
        for(int k=0;k<2;k++)for(int i=0;i<n;i++) {
            int j=(i/w+dy[k][i])*w+i%w+dx[k][i];
            int x=dx[k][i]+dx[1-k][j],y=dy[k][i]+dy[1-k][j];
            b.putInt(dx[k][i]).putInt(dy[k][i]).putDouble(c[k][i]).putDouble(c[k][i]*c[1-k][j]/(1.+x*x+y*y));
        }
        return b.array();
    }
    private static void require(boolean valid) {
        if(!valid)throw new AssertionError("Prepared lifecycle mismatch");
    }
    private static void reject(Runnable action) {
        try {action.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Invalid batch accepted");
    }
    private static void lifecycle() {
        int checks=0;
        for(Transfer tr:Transfer.values()) {
            short[] a={0,0,0},b={(short)tr.maximum,(short)tr.maximum,(short)tr.maximum};
            double[] phases={.25,.5,.75};byte[] zero=new byte[48];
            short[][] first=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,false,zero);
            short[][] second=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,false,zero);
            require(Arrays.deepEquals(first,second));checks++;
            require(first[0]!=first[1]&&first[1]!=first[2]&&first[0]!=first[2]);checks++;
            first[0][0]=123;
            require(Arrays.equals(first[1],second[1])&&Arrays.equals(first[2],second[2]));checks++;
            require(Arrays.deepEquals(second,EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,false,zero)));checks++;
            require(a[0]==0&&b[0]==tr.maximum);checks++;
            for(long gap:new long[]{0,-1,100_000_001L}) {
                short[][] fallback=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,gap,false,null);
                require(Arrays.equals(fallback[0],b)&&Arrays.equals(fallback[1],b)&&Arrays.equals(fallback[2],b));checks++;
                require(fallback[0]!=b&&fallback[0]!=fallback[1]&&fallback[1]!=fallback[2]&&fallback[0]!=fallback[2]);checks++;
            }
            short[][] reset=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,true,null);
            require(Arrays.equals(reset[0],b)&&reset[0]!=b);checks++;
            short[][] duplicate=EngineRgbLutCandidate.renderBatch(a,a,1,1,tr,phases,1,false,null);
            require(Arrays.equals(duplicate[0],a)&&duplicate[0]!=a&&duplicate[0]!=duplicate[1]);checks++;
            for(double[] bad:new double[][]{null,{}, {0}, {1}, {.75,.5}, {.5,.5}, {Double.NaN}, {Double.POSITIVE_INFINITY}, {.1,.2,.3,.4}}) {
                reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,bad,1,false,zero));checks++;
            }
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,false,null));checks++;
            byte[] corrupt=zero.clone();ByteBuffer.wrap(corrupt).putDouble(16,.5);
            reject(()->EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,false,corrupt));checks++;
            short[] invalid={(short)(tr.maximum+1),0,0};
            reject(()->EngineRgbLutCandidate.renderBatch(invalid,b,1,1,tr,phases,1,true,null));checks++;
        }
        if(checks!=50)throw new AssertionError("Incomplete lifecycle manifest: "+checks);
        System.out.println("PREPARED_LIFECYCLE: 50 ownership/fallback/validation checks passed");
    }
    private static void cancellation() {
        int checks=0;
        for(Transfer tr:Transfer.values()) {
            short[] a={0,0,0},b={(short)tr.maximum,(short)tr.maximum,(short)tr.maximum};
            double[] phases={.25,.5,.75};byte[] zero=new byte[48];
            short[][] expected=EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,false,zero);
            for(int stop=1;stop<=13;stop++) {
                final int cutoff=stop;int[] calls={0};
                require(EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,1,false,zero,
                        ()->++calls[0]<cutoff)==null&&calls[0]==cutoff);checks++;
            }
            int[] calls={0};
            require(Arrays.deepEquals(expected,EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,1,false,zero,
                    ()->{calls[0]++;return true;}))&&calls[0]==13);checks++;
            for(int stop=1;stop<=2;stop++) {
                final int cutoff=stop;calls[0]=0;
                require(EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,1,true,null,
                        ()->++calls[0]<cutoff)==null&&calls[0]==cutoff);checks++;
            }
            calls[0]=0;
            require(Arrays.deepEquals(EngineRgbLutCandidate.renderBatch(a,b,1,1,tr,phases,1,true,null),
                    EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,1,true,null,
                            ()->{calls[0]++;return true;}))&&calls[0]==2);checks++;
            reject(()->EngineRgbLutCandidate.renderBatchGuarded(a,b,1,1,tr,phases,1,false,zero,null));checks++;
        }
        if(checks!=36)throw new AssertionError("Incomplete cancellation manifest: "+checks);
        System.out.println("PREPARED_CANCEL: 36 all-or-nothing checkpoint checks passed");
    }
    public static void main(String[] args) {
        lifecycle();cancellation();
        int comparisons=0;
        for(Transfer tr:Transfer.values())for(int[] size:new int[][]{{1,1},{16,12},{32,24},{64,64}})
            for(int seed=0;seed<8;seed++) {
                int w=size[0],h=size[1];Random random=new Random(731L+seed);
                short[] a=new short[3*w*h],b=new short[a.length];
                for(int i=0;i<a.length;i++){a[i]=(short)random.nextInt(tr.maximum+1);b[i]=(short)random.nextInt(tr.maximum+1);}
                byte[] f=field(w,h,random);
                for(double[] phases:new double[][]{{.5},{1./3,2./3},{.25,.5,.75}}) {
                    short[][] batch=EngineRgbLutCandidate.renderBatch(a,b,w,h,tr,phases,1,false,f);
                    for(int i=0;i<phases.length;i++) {
                        short[] expected=EngineRgbReconstructionReference.render(a,b,w,h,tr,phases[i],1,false,f);
                        if(!Arrays.equals(expected,batch[i])||!Arrays.equals(expected,EngineRgbLutCandidate.render(a,b,w,h,tr,phases[i],1,false,f)))
                            throw new AssertionError("Parity mismatch "+tr+" "+w+"x"+h+" seed "+seed);
                        comparisons+=2;
                    }
                }
            }
        if(comparisons!=768)throw new AssertionError("Incomplete manifest");
        System.out.println("PREPARED_PARITY: 768 exact synthetic-field comparisons passed (no JNI)");
    }
}
