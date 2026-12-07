package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import dev.lsiwo.motionfg.EngineRgbReconstructionReference.Transfer;

/** Research-only baseline render with a finite code-to-linear lookup table. */
final class EngineRgbLutCandidate {
    private EngineRgbLutCandidate() {}
    private static double clamp(double v) { return Math.max(0.,Math.min(1.,v)); }
    private static final double[] SDR=makeTable(Transfer.SRGB_REC709),PQ=makeTable(Transfer.PQ_REC2020);
    private static double[] makeTable(Transfer tr) {
        double[] table=new double[tr.maximum+1];
        for(int i=0;i<table.length;i++)table[i]=decodeFormula((short)i,tr);
        return table;
    }
    private static double decode(short code,Transfer tr) {
        return (tr==Transfer.SRGB_REC709?SDR:PQ)[code];
    }
    private static double decodeFormula(short code,Transfer tr) {
        double v=(double)code/tr.maximum;
        if(tr==Transfer.SRGB_REC709) return v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
        double p=Math.pow(v,1./78.84375);
        return Math.pow(Math.max(p-.8359375,0.)/Math.max(18.8515625-18.6875*p,.0001),1./.1593017578125);
    }
    private static short encode(double linear,Transfer tr) {
        double v=clamp(linear),e;
        if(tr==Transfer.SRGB_REC709) e=v<=.0031308?12.92*v:1.055*Math.pow(v,1./2.4)-.055;
        else { double p=Math.pow(v,.1593017578125); e=Math.pow((.8359375+18.8515625*p)/(1.+18.6875*p),78.84375); }
        return (short)Math.rint(clamp(e)*tr.maximum);
    }
    private static final class Field {
        final int[] dx,dy;
        final double[] confidence,reliability;
        Field(ByteBuffer in,int n) {
            dx=new int[n];dy=new int[n];confidence=new double[n];reliability=new double[n];
            for(int i=0;i<n;i++) {dx[i]=in.getInt();dy[i]=in.getInt();confidence[i]=in.getDouble();reliability[i]=in.getDouble();}
        }
        void validateReciprocal(Field reverse,int w) {
            for(int i=0;i<dx.length;i++) {
                int j=(i/w+dy[i])*w+i%w+dx[i];
                int x=dx[i]+reverse.dx[j],y=dy[i]+reverse.dy[j];
                double expected=confidence[i]*reverse.confidence[j]/(1.+x*x+y*y);
                if(Math.abs(expected-reliability[i])>2e-12) throw new IllegalArgumentException("Inconsistent reciprocal evidence");
            }
        }
    }
    private static final class Splat {
        final double[] rgb,weight,coverage,quality;
        Splat(int n) {rgb=new double[3*n];weight=new double[n];coverage=new double[n];quality=new double[n];}
        void clear() {Arrays.fill(rgb,0.);Arrays.fill(weight,0.);Arrays.fill(coverage,0.);Arrays.fill(quality,0.);}
    }
    private static Splat splat(short[] pixels,Field f,int w,int h,double t,Transfer tr) {
        return splatInto(pixels,f,w,h,t,tr,new Splat(w*h));
    }
    private static Splat splatInto(short[] pixels,Field f,int w,int h,double t,Transfer tr,Splat s) {
        int n=w*h;
        for(int i=0;i<n;i++) {
            double x=i%w+t*f.dx[i],y=i/w+t*f.dy[i];
            int ix=(int)Math.floor(x),iy=(int)Math.floor(y);
            double fx=x-ix,fy=y-iy,r=f.reliability[i];
            for(int j=0;j<2;j++) for(int k=0;k<2;k++) {
                int xx=ix+k,yy=iy+j;
                double g=(k==0?1-fx:fx)*(j==0?1-fy:fy);
                if(g<=0 || xx<0 || xx>=w || yy<0 || yy>=h) continue;
                int q=yy*w+xx; double wt=g*(.05+.95*r);
                for(int c=0;c<3;c++) s.rgb[3*q+c]+=wt*decode(pixels[3*i+c],tr);
                s.weight[q]+=wt;s.coverage[q]+=g;s.quality[q]+=g*r;
            }
        }
        for(int i=0;i<n;i++) if(s.weight[i]>0) {
            for(int c=0;c<3;c++) s.rgb[3*i+c]/=s.weight[i];
            s.quality[i]=clamp(s.quality[i]/s.coverage[i]);
        }
        return s;
    }
    /** Caller owns stable input arrays during this synchronous call. No GL calls.
     * Explicit same-transfer endpoints only; PQ is normalized to 10000 nits.
     * This is a reference, not a deadline-bounded production renderer. */
    static short[] render(short[] a,short[] b,int w,int h,Transfer tr,double t,long gapNs,boolean reset,byte[] field) {
        long n=(long)w*h;
        if(w<=0 || h<=0 || n>EngineNativeMotionReference.MAX_PIXELS || tr==null || a==null || b==null
                || a.length!=3*n || b.length!=3*n || !Double.isFinite(t) || t<0 || t>1)
            throw new IllegalArgumentException("Invalid RGB reconstruction request");
        for(short[] pixels:new short[][]{a,b}) for(short v:pixels)
            if(v<0 || v>tr.maximum) throw new IllegalArgumentException("Invalid RGB code");
        if(t==0) return a.clone();
        if(t==1 || reset || gapNs<=0 || gapNs>100_000_000L) return b.clone();
        if(Arrays.equals(a,b)) return a.clone();
        if(!EngineNativeMotionReference.valid(field,w,h)) throw new IllegalArgumentException("Invalid motion field");
        ByteBuffer in=ByteBuffer.wrap(field);
        Field f=new Field(in,(int)n),r=new Field(in,(int)n);
        f.validateReciprocal(r,w);r.validateReciprocal(f,w);
        Splat sa=splat(a,f,w,h,t,tr),sb=splat(b,r,w,h,1-t,tr);
        return composite(a,b,w,h,tr,t,sa,sb);
    }
    private static short[] composite(short[] a,short[] b,int w,int h,Transfer tr,double t,Splat sa,Splat sb) {
        int n=w*h;
        short[] out=(t<.5?a:b).clone();
        for(int i=0;i<n;i++) {
            boolean hasA=sa.coverage[i]>0,hasB=sb.coverage[i]>0;
            if(!hasA&&!hasB) continue;
            double wa=(1-t)*(.05+.95*sa.quality[i]),wb=t*(.05+.95*sb.quality[i]);
            for(int c=0;c<3;c++) {
                int q=3*i+c;
                double va=sa.rgb[q],vb=sb.rgb[q];
                double v=!hasB?va:!hasA?vb:va+(vb-va)*(wb/(wa+wb));
                out[q]=encode(v,tr);
            }
        }
        return out;
    }

    /** One immutable input pair, one field decode and two reusable scratch splats.
     * Synchronous research path: caller owns stable input arrays during the call.
     * Supports only ordered interior phases, 1..3. No change to admission/deadlines. */
    static short[][] renderBatch(short[] a,short[] b,int w,int h,Transfer tr,double[] phases,
            long gapNs,boolean reset,byte[] field) {
        return renderBatchGuarded(a,b,w,h,tr,phases,gapNs,reset,field,()->true);
    }

    /** Cooperative cancellation at bounded stage boundaries. A false gate discards
     * the entire batch, never publishes partial output. Caller still must recheck
     * freshness atomically at delivery; this does not interrupt an executing stage. */
    static short[][] renderBatchGuarded(short[] a,short[] b,int w,int h,Transfer tr,double[] phases,
            long gapNs,boolean reset,byte[] field,BooleanSupplier gate) {
        if(gate==null)throw new IllegalArgumentException("Missing batch gate");
        long n=(long)w*h;
        if(w<=0||h<=0||n>EngineNativeMotionReference.MAX_PIXELS||tr==null||a==null||b==null
                ||a.length!=3*n||b.length!=3*n||phases==null||phases.length<1||phases.length>3)
            throw new IllegalArgumentException("Invalid prepared batch");
        double last=0;
        for(double t:phases) {
            if(!Double.isFinite(t)||t<=last||t>=1)throw new IllegalArgumentException("Invalid phase order");
            last=t;
        }
        for(short[] pixels:new short[][]{a,b})for(short v:pixels)
            if(v<0||v>tr.maximum)throw new IllegalArgumentException("Invalid RGB code");
        if(!gate.getAsBoolean())return null;
        short[][] frames=new short[phases.length][];
        if(reset||gapNs<=0||gapNs>100_000_000L||Arrays.equals(a,b)) {
            for(int i=0;i<frames.length;i++)frames[i]=b.clone();
            return gate.getAsBoolean()?frames:null;
        }
        if(!EngineNativeMotionReference.valid(field,w,h))throw new IllegalArgumentException("Invalid motion field");
        ByteBuffer in=ByteBuffer.wrap(field);
        Field f=new Field(in,(int)n),r=new Field(in,(int)n);
        f.validateReciprocal(r,w);r.validateReciprocal(f,w);
        Splat sa=new Splat((int)n),sb=new Splat((int)n);
        for(int i=0;i<phases.length;i++) {
            if(!gate.getAsBoolean())return null;
            double t=phases[i];
            // New arrays are zero-initialized; clear only previously used scratch.
            if(i>0) {sa.clear();sb.clear();}
            splatInto(a,f,w,h,t,tr,sa);
            if(!gate.getAsBoolean())return null;
            splatInto(b,r,w,h,1-t,tr,sb);
            if(!gate.getAsBoolean())return null;
            frames[i]=composite(a,b,w,h,tr,t,sa,sb);
            if(!gate.getAsBoolean())return null;
        }
        return frames;
    }
}
