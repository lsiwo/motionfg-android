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
    public static void main(String[] args) {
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
