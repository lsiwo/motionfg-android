package dev.lsiwo.motionfg;

import java.io.DataInputStream;
import java.io.DataOutputStream;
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

    private static byte[] collisionField(double middleConfidence,boolean reverse) {
        // A[0] -> B[2], A[1] -> B[1], all remaining links have zero confidence.
        ByteBuffer f=ByteBuffer.allocate(144);
        for(int direction=0;direction<2;direction++) {
            boolean back=(direction==1)^reverse;
            for(int i=0;i<3;i++) {
                boolean moving=i==(back?2:0);
                double confidence=moving?1:i==1?middleConfidence:0;
                f.putInt(moving?(back?-2:2):0).putInt(0)
                        .putDouble(confidence).putDouble(confidence*confidence);
            }
        }
        return f.array();
    }
    private static void collisionFixtures() {
        for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
            short m=(short)tr.maximum;
            short[] a={m,0,0, 0,0,m, 0,0,0},b={0,0,0, 0,0,m, m,0,0};
            byte[] weak=collisionField(0,false),conflict=collisionField(1,false);
            EngineRgbReconstructionReference.CollisionLimits l=new EngineRgbReconstructionReference.CollisionLimits(.8,.01,.1,.1,0);
            short[] baseline=EngineRgbReconstructionReference.render(a,b,3,1,tr,.5,1,false,weak);
            EngineRgbReconstructionReference.CollisionResult r=EngineRgbReconstructionReference.renderCollisionGuarded(a,b,3,1,tr,.5,1,false,weak,l);
            check(r.collisionPixels==1&&r.admittedPixels==1&&r.changedPixels==1);
            check(r.pixels[3]==m&&r.pixels[4]==0&&r.pixels[5]==0&&baseline[5]>0);
            for(int i:new int[]{0,1,2,6,7,8})check(r.pixels[i]==baseline[i]);
            EngineRgbReconstructionReference.CollisionResult swap=EngineRgbReconstructionReference.renderCollisionGuarded(b,a,3,1,tr,.5,1,false,collisionField(0,true),l);
            check(swap.admittedPixels==1&&swap.pixels[3]==r.pixels[3]&&swap.pixels[5]==r.pixels[5]);
            r=EngineRgbReconstructionReference.renderCollisionGuarded(a,b,3,1,tr,.5,1,false,conflict,l);
            check(r.collisionPixels==1&&r.admittedPixels==0&&Arrays.equals(r.pixels,EngineRgbReconstructionReference.render(a,b,3,1,tr,.5,1,false,conflict)));
            r=EngineRgbReconstructionReference.renderCollisionGuarded(a,b,3,1,tr,.25,1,false,weak,l);
            check(r.admittedPixels==0&&Arrays.equals(r.pixels,EngineRgbReconstructionReference.render(a,b,3,1,tr,.25,1,false,weak)));
            short[] different=b.clone();different[6]=0;different[8]=m;
            r=EngineRgbReconstructionReference.renderCollisionGuarded(a,different,3,1,tr,.5,1,false,weak,l);
            check(r.admittedPixels==0&&Arrays.equals(r.pixels,EngineRgbReconstructionReference.render(a,different,3,1,tr,.5,1,false,weak)));
            byte[] staticField=new byte[144];
            r=EngineRgbReconstructionReference.renderCollisionGuarded(a,b,3,1,tr,.5,1,false,staticField,l);
            check(r.collisionPixels==0&&r.changedPixels==0&&Arrays.equals(r.pixels,EngineRgbReconstructionReference.render(a,b,3,1,tr,.5,1,false,staticField)));
            r=EngineRgbReconstructionReference.renderCollisionGuarded(a,b,3,1,tr,.5,1,true,null,l);
            check(r.collisionPixels==0&&Arrays.equals(r.pixels,b)&&r.pixels!=b);
            reject(()->EngineRgbReconstructionReference.renderCollisionGuarded(a,b,3,1,tr,.5,1,false,null,l));
        }
        reject(()->new EngineRgbReconstructionReference.CollisionLimits(Double.NaN,.01,.1,.1,0));
        reject(()->new EngineRgbReconstructionReference.CollisionLimits(.8,.01,.5,.1,0));
        reject(()->new EngineRgbReconstructionReference.CollisionLimits(.8,.01,.1,0,0));
        System.out.println("RGB_COLLISION: SDR/PQ fixture checks passed");
    }

    private static byte[] detailField(boolean trustedMoving,boolean weakNeighbor) {
        ByteBuffer f=ByteBuffer.allocate(48*15);
        for(int d=0;d<2;d++)for(int i=0;i<15;i++) {
            boolean moving=i==(d==0?5:9);
            boolean outside=i==5||i==9;
            double conf=outside?(moving&&trustedMoving?1:0):weakNeighbor&&i==6?0:1;
            f.putInt(moving?(d==0?4:-4):0).putInt(0).putDouble(conf).putDouble(conf*conf);
        }
        return f.array();
    }
    private static void detailFixtures() {
        for(EngineRgbReconstructionReference.Transfer tr:EngineRgbReconstructionReference.Transfer.values()) {
            short m=(short)tr.maximum;
            short[] a=new short[45],b=new short[45];
            a[21]=b[21]=m; // Static high contrast center.
            a[17]=b[29]=m; // Blue moving link crosses the center.
            b[0]=1; // Distinct real endpoints; outside the 3x3 patch.
            byte[] weak=detailField(false,false);
            EngineRgbReconstructionReference.DetailLimits l=new EngineRgbReconstructionReference.DetailLimits(.8,.2);
            short[] baseline=EngineRgbReconstructionReference.render(a,b,5,3,tr,.5,1,false,weak);
            EngineRgbReconstructionReference.DetailResult r=EngineRgbReconstructionReference.renderStaticDetailGuarded(a,b,5,3,tr,.5,1,false,weak,l);
            check(r.eligiblePixels==1&&r.changedPixels==1&&baseline[23]>0);
            check(r.pixels[21]==m&&r.pixels[22]==0&&r.pixels[23]==0);
            for(int i=0;i<45;i++)if(i<21||i>23)check(r.pixels[i]==baseline[i]);
            byte[] strong=detailField(true,false);
            r=EngineRgbReconstructionReference.renderStaticDetailGuarded(a,b,5,3,tr,.5,1,false,strong,l);
            check(r.eligiblePixels==0&&Arrays.equals(r.pixels,EngineRgbReconstructionReference.render(a,b,5,3,tr,.5,1,false,strong)));
            byte[] neighbor=detailField(false,true);
            r=EngineRgbReconstructionReference.renderStaticDetailGuarded(a,b,5,3,tr,.5,1,false,neighbor,l);
            check(r.eligiblePixels==0&&r.changedPixels==0);
            short[] different=b.clone();different[18]=1;
            r=EngineRgbReconstructionReference.renderStaticDetailGuarded(a,different,5,3,tr,.5,1,false,weak,l);
            check(r.eligiblePixels==0&&r.changedPixels==0);
            short[] flatA=a.clone(),flatB=b.clone();flatA[21]=flatB[21]=0;
            r=EngineRgbReconstructionReference.renderStaticDetailGuarded(flatA,flatB,5,3,tr,.5,1,false,weak,l);
            check(r.eligiblePixels==0&&r.changedPixels==0);
            r=EngineRgbReconstructionReference.renderStaticDetailGuarded(a,b,5,3,tr,.5,1,true,null,l);
            check(r.eligiblePixels==0&&Arrays.equals(r.pixels,b)&&r.pixels!=b);
            reject(()->EngineRgbReconstructionReference.renderStaticDetailGuarded(a,b,5,3,tr,.5,1,false,null,l));
        }
        reject(()->new EngineRgbReconstructionReference.DetailLimits(0,.2));
        reject(()->new EngineRgbReconstructionReference.DetailLimits(.8,Double.NaN));
        System.out.println("RGB_STATIC_DETAIL: SDR/PQ fixture checks passed");
    }
    /** Separate binary experiment protocol. Truth images never enter this process. */
    private static void collisionBenchmark() throws Exception {
        DataInputStream in=new DataInputStream(System.in);
        DataOutputStream out=new DataOutputStream(System.out);
        int count=in.readInt();
        check(count==78);
        out.writeInt(count);
        EngineRgbReconstructionReference.CollisionLimits limits=
                new EngineRgbReconstructionReference.CollisionLimits(.8,.01,.1,.1,0);
        for(int k=0;k<count;k++) {
            int w=in.readInt(),h=in.readInt(),maximum=in.readInt();
            long area=(long)w*h;
            check(w>0&&h>0&&area<=4096&&(maximum==255||maximum==1023));
            int n=(int)area;
            EngineRgbReconstructionReference.Transfer tr=maximum==255?
                    EngineRgbReconstructionReference.Transfer.SRGB_REC709:EngineRgbReconstructionReference.Transfer.PQ_REC2020;
            double t=in.readDouble();
            check(t>0&&t<1);
            short[] a=new short[3*n],b=new short[3*n];
            for(short[] p:new short[][]{a,b})for(int i=0;i<p.length;i++)p[i]=in.readShort();
            byte[] field=new byte[48*n];in.readFully(field);
            short[] base=EngineRgbReconstructionReference.render(a,b,w,h,tr,t,16_000_000L,false,field);
            EngineRgbReconstructionReference.CollisionResult r=
                    EngineRgbReconstructionReference.renderCollisionGuarded(a,b,w,h,tr,t,16_000_000L,false,field,limits);
            check(r.changedPixels<=r.admittedPixels&&r.admittedPixels<=r.collisionPixels&&r.collisionPixels<=n);
            out.writeInt(r.collisionPixels);out.writeInt(r.admittedPixels);out.writeInt(r.changedPixels);
            for(short[] frame:new short[][]{base,r.pixels})for(short v:frame)out.writeShort(v);
        }
        check(in.read()==-1);out.flush();
    }
    /** Separate static detail protocol; only source images and field enter Java. */
    private static void detailBenchmark() throws Exception {
        DataInputStream in=new DataInputStream(System.in);
        DataOutputStream out=new DataOutputStream(System.out);
        int count=in.readInt();
        check(count==60);out.writeInt(count);
        EngineRgbReconstructionReference.DetailLimits limits=
                new EngineRgbReconstructionReference.DetailLimits(.8,.2);
        for(int k=0;k<count;k++) {
            int w=in.readInt(),h=in.readInt(),maximum=in.readInt();
            long area=(long)w*h;
            check(w>0&&h>0&&area<=4096&&(maximum==255||maximum==1023));
            int n=(int)area;
            EngineRgbReconstructionReference.Transfer tr=maximum==255?
                    EngineRgbReconstructionReference.Transfer.SRGB_REC709:EngineRgbReconstructionReference.Transfer.PQ_REC2020;
            double t=in.readDouble();check(t>0&&t<1);
            short[] a=new short[3*n],b=new short[3*n];
            for(short[] p:new short[][]{a,b})for(int i=0;i<p.length;i++)p[i]=in.readShort();
            byte[] field=new byte[48*n];in.readFully(field);
            short[] base=EngineRgbReconstructionReference.render(a,b,w,h,tr,t,16_000_000L,false,field);
            EngineRgbReconstructionReference.DetailResult r=
                    EngineRgbReconstructionReference.renderStaticDetailGuarded(a,b,w,h,tr,t,16_000_000L,false,field,limits);
            check(r.changedPixels<=r.eligiblePixels&&r.eligiblePixels<=n);
            out.writeInt(r.eligiblePixels);out.writeInt(r.changedPixels);
            for(short[] frame:new short[][]{base,r.pixels})for(short v:frame)out.writeShort(v);
        }
        check(in.read()==-1);out.flush();
    }
    public static void main(String[] args) throws Exception {
        if(args.length==1&&"--detail-benchmark".equals(args[0])) {
            detailBenchmark();return;
        }
        if(args.length==1&&"--collision-benchmark".equals(args[0])) {
            collisionBenchmark();return;
        }
        fixtures();
        collisionFixtures();
        detailFixtures();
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
