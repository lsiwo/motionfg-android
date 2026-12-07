package dev.lsiwo.motionfg;

import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

final class EngineRgbPairedVisibilityTest {
    private static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    private static void reject(Runnable r) {
        try { r.run(); } catch(IllegalArgumentException expected) {return;}
        throw new AssertionError("Invalid paired field accepted");
    }
    private static void pixel(short[] frame,int i,short[] color) { System.arraycopy(color,0,frame,3*i,3); }
    private static boolean samePixel(short[] a,short[] b,int i) {
        return a[3*i]==b[3*i] && a[3*i+1]==b[3*i+1] && a[3*i+2]==b[3*i+2];
    }
    private static void link(byte[] field,int n,int i,int j,int dx,int dy,double confidence) {
        ByteBuffer q=ByteBuffer.wrap(field);
        q.position(24*i);q.putInt(dx).putInt(dy).putDouble(confidence).putDouble(confidence*confidence);
        q.position(24*(n+j));q.putInt(-dx).putInt(-dy).putDouble(confidence).putDouble(confidence*confidence);
    }
    private static byte[] swap(byte[] field) {
        byte[] out=new byte[field.length];int half=field.length/2;
        System.arraycopy(field,half,out,0,half);System.arraycopy(field,0,out,half,half);return out;
    }
    private static void fixtures() {
        for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
            int w=12,h=5,n=w*h;short max=(short)tr.maximum;
            short[] a=new short[3*n],b=new short[3*n],red={max,0,0},blue={0,0,max};
            byte[] control=new byte[48*n],field=control.clone(),weak=control.clone();
            for(int i=0;i<n;i++){pixel(a,i,blue);pixel(b,i,blue);}
            for(int y=1;y<4;y++)for(int x=1;x<4;x++) {
                int i=y*w+x,j=i+6;pixel(a,i,red);pixel(b,j,red);
                link(field,n,i,j,6,0,1.);link(weak,n,i,j,6,0,.1);
            }
            short[] base=EngineRgbReconstructionReference.render(a,b,w,h,tr,.5,1,false,field);
            short[] paired=EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.5,1,false,field,control);
            int changed=0;
            for(int i=0;i<n;i++) {
                boolean support=i/w>=1 && i/w<4 && i%w>=4 && i%w<7;
                if(support) check(paired[3*i]==max && paired[3*i+1]==0 && paired[3*i+2]==0);
                else check(samePixel(paired,base,i));
                if(!samePixel(paired,base,i)) changed++;
            }
            check(changed>0);
            check(Arrays.equals(base,EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.5,1,false,field,field)));
            short[] weakBase=EngineRgbReconstructionReference.render(a,b,w,h,tr,.5,1,false,weak);
            check(Arrays.equals(weakBase,EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.5,1,false,weak,control)));
            check(Arrays.equals(a,EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,0,1,false,null,null)));
            check(Arrays.equals(b,EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.5,1,true,null,null)));
            check(Arrays.equals(b,EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.5,0,false,null,null)));
            reject(()->EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.5,1,false,field,null));
            byte[] bad=control.clone();ByteBuffer.wrap(bad).putDouble(16,.5);
            reject(()->EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.5,1,false,field,bad));
            short[] first=EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,.25,1,false,field,control);
            short[] reverse=EngineRgbReconstructionReference.renderPaired(b,a,w,h,tr,.75,1,false,swap(field),control);
            check(Arrays.equals(first,reverse));
            short[] disagree=b.clone();for(int y=1;y<4;y++)for(int x=7;x<10;x++)pixel(disagree,y*w+x,blue);
            check(Arrays.equals(EngineRgbReconstructionReference.render(a,disagree,w,h,tr,.5,1,false,field),
                    EngineRgbReconstructionReference.renderPaired(a,disagree,w,h,tr,.5,1,false,field,control)));
            // Competing trajectories collide at the same target: coverage=2, no override.
            byte[] collision=control.clone();short[] ca=a.clone(),cb=b.clone();
            int i=w+1,j=w+7;link(collision,n,i,j,6,0,1.);link(collision,n,j,i,-6,0,1.);
            pixel(ca,i,red);pixel(cb,j,red);pixel(ca,j,blue);pixel(cb,i,blue);
            check(Arrays.equals(EngineRgbReconstructionReference.render(ca,cb,w,h,tr,.5,1,false,collision),
                    EngineRgbReconstructionReference.renderPaired(ca,cb,w,h,tr,.5,1,false,collision,control)));
        }
        System.out.println("RGB_PAIRED_JAVA: SDR/PQ support, fallback, weak/conflict, photometric and swap fixtures passed");
    }
    public static void main(String[] args) throws Exception {
        fixtures();
        if(args.length==0)return;
        DataInputStream in=new DataInputStream(System.in);
        int count=in.readInt(),samples=0,maxError=0,differing=0,changedPixels=0;
        check(count==72);
        for(int k=0;k<count;k++) {
            int w=in.readInt(),h=in.readInt(),maximum=in.readInt(),n=Math.multiplyExact(w,h);
            check(n>0&&n<=4096&&(maximum==255||maximum==1023));
            EngineRgbReconstructionReference.Transfer tr=maximum==255?EngineRgbReconstructionReference.Transfer.SRGB_REC709:EngineRgbReconstructionReference.Transfer.PQ_REC2020;
            double t=in.readDouble();short[] a=new short[3*n],b=new short[3*n];
            for(short[] p:new short[][]{a,b})for(int i=0;i<p.length;i++)p[i]=in.readShort();
            byte[] field=new byte[48*n],control=new byte[48*n];in.readFully(field);in.readFully(control);
            short[] out=EngineRgbReconstructionReference.renderPaired(a,b,w,h,tr,t,16_000_000L,false,field,control);
            short[] base=EngineRgbReconstructionReference.render(a,b,w,h,tr,t,16_000_000L,false,field);
            for(int i=0;i<n;i++) {
                boolean supported=in.readBoolean();
                if(!supported)check(samePixel(out,base,i));
                if(!samePixel(out,base,i))changedPixels++;
            }
            for(short v:out) {int err=Math.abs(v-in.readUnsignedShort());maxError=Math.max(maxError,err);if(err!=0)differing++;samples++;}
        }
        check(in.read()==-1 && maxError<=1 && changedPixels>0);
        System.out.println("RGB_PAIRED_JAVA_PARITY frames="+count+" channels="+samples+" differing="+differing+" max_code_error="+maxError+" changed_pixels="+changedPixels);
    }
}
