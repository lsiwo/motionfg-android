package dev.lsiwo.motionfg;

import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

final class EngineRgbReconstructionReferenceTest {
    private static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    private static void reject(Runnable r) {
        try { r.run(); } catch(IllegalArgumentException expected) {return;}
        throw new AssertionError("Invalid reconstruction accepted");
    }
    private static void fixtures() {
        for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
            short[] a={0,0,0},b={(short)tr.maximum,(short)tr.maximum,(short)tr.maximum};
            byte[] zero=new byte[48];
            short[] mid=EngineRgbReconstructionReference.render(a,b,1,1,tr,.5,1,false,zero);
            check(mid[0]==(tr.maximum==255?188:948) && mid[0]==mid[1] && mid[1]==mid[2]);
            short[] endpoint=EngineRgbReconstructionReference.render(a,b,1,1,tr,0,1,false,null);
            check(Arrays.equals(endpoint,a)&&endpoint!=a);
            check(Arrays.equals(EngineRgbReconstructionReference.render(a,b,1,1,tr,.5,1,true,null),b));
            check(Arrays.equals(EngineRgbReconstructionReference.render(a,b,1,1,tr,.5,100_000_001L,false,null),b));
            check(Arrays.equals(EngineRgbReconstructionReference.render(a,a,1,1,tr,.5,1,false,null),a));
            reject(()->EngineRgbReconstructionReference.render(a,b,1,1,tr,.5,1,false,null));
            reject(()->EngineRgbReconstructionReference.render(a,b,1,1,tr,Double.NaN,1,false,zero));
            byte[] bad=zero.clone();ByteBuffer.wrap(bad).putDouble(16,.5);
            reject(()->EngineRgbReconstructionReference.render(a,b,1,1,tr,.5,1,false,bad));
        }
        System.out.println("RGB_JAVA: 16 local fixture checks passed");
    }
    public static void main(String[] args) throws Exception {
        fixtures();
        if(args.length==0)return;
        DataInputStream in=new DataInputStream(System.in);
        int count=in.readInt(),samples=0,maxError=0,changed=0;
        check(count==36);
        for(int k=0;k<count;k++) {
            int w=in.readInt(),h=in.readInt(),maximum=in.readInt(),n=Math.multiplyExact(w,h);
            check(n>0&&n<=4096&&(maximum==255||maximum==1023));
            EngineRgbReconstructionReference.Transfer tr=maximum==255?EngineRgbReconstructionReference.Transfer.SRGB_REC709:EngineRgbReconstructionReference.Transfer.PQ_REC2020;
            double t=in.readDouble();short[] a=new short[3*n],b=new short[3*n];
            for(short[] p:new short[][]{a,b})for(int i=0;i<p.length;i++)p[i]=in.readShort();
            byte[] field=new byte[48*n];in.readFully(field);
            short[] out=EngineRgbReconstructionReference.render(a,b,w,h,tr,t,16_000_000L,false,field);
            for(short v:out) {int err=Math.abs(v-in.readUnsignedShort());maxError=Math.max(maxError,err);if(err!=0)changed++;samples++;}
        }
        check(in.read()==-1 && maxError<=1);
        System.out.println("RGB_JAVA_PARITY frames="+count+" channels="+samples+" differing="+changed+" max_code_error="+maxError);
    }
}
