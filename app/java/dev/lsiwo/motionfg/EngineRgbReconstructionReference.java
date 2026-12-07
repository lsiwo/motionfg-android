package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** Bounded CPU reference consuming the integer RGB trajectory JNI protocol. */
final class EngineRgbReconstructionReference {
    enum Transfer {
        SRGB_REC709(255), PQ_REC2020(1023);
        final int maximum;
        Transfer(int maximum) { this.maximum=maximum; }
    }
    private EngineRgbReconstructionReference() {}
    private static double clamp(double v) { return Math.max(0.,Math.min(1.,v)); }
    private static double decode(short code,Transfer tr) {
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
    }
    private static Splat splat(short[] pixels,Field f,int w,int h,double t,Transfer tr) {
        int n=w*h; Splat s=new Splat(n);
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

    /** Independent paired-visibility candidate, same inputs as the analytic baseline.
     * control is the global-hybrid field for the same endpoints, not a second frame pair.
     * On rejected support keep the exact analytic baseline. No depth is inferred. */
    static short[] renderPaired(short[] a,short[] b,int w,int h,Transfer tr,double t,long gapNs,
            boolean reset,byte[] field,byte[] control) {
        short[] out=render(a,b,w,h,tr,t,gapNs,reset,field);
        if(t==0 || t==1 || reset || gapNs<=0 || gapNs>100_000_000L || Arrays.equals(a,b)) return out;
        int n=w*h;
        if(!EngineNativeMotionReference.valid(control,w,h)) throw new IllegalArgumentException("Invalid control field");
        ByteBuffer old=ByteBuffer.wrap(control),current=ByteBuffer.wrap(field);
        Field cf=new Field(old,n),cr=new Field(old,n),f=new Field(current,n),r=new Field(current,n);
        cf.validateReciprocal(cr,w);cr.validateReciprocal(cf,w);
        if(Arrays.equals(field,control)) return out;
        double[] rgb=new double[3*n],coverage=new double[n];
        int[] minX=new int[n],maxX=new int[n],minY=new int[n],maxY=new int[n];
        for(int i=0;i<n;i++) {
            int dx=f.dx[i],dy=f.dy[i];
            if((dx==cf.dx[i] && dy==cf.dy[i]) || Math.max(Math.abs(dx),Math.abs(dy))<6) continue;
            int j=(i/w+dy)*w+i%w+dx;
            if(r.dx[j]!=-dx || r.dy[j]!=-dy || (r.dx[j]==cr.dx[j] && r.dy[j]==cr.dy[j])
                    || Math.min(f.reliability[i],r.reliability[j])<.05) continue;
            int diff=0;
            for(int c=0;c<3;c++) diff=Math.max(diff,Math.abs(a[3*i+c]-b[3*j+c]));
            if(diff*255>8*tr.maximum) continue;
            double x=i%w+t*dx,y=i/w+t*dy;
            int ix=(int)Math.floor(x),iy=(int)Math.floor(y);
            double fx=x-ix,fy=y-iy;
            for(int yy=0;yy<2;yy++) for(int xx=0;xx<2;xx++) {
                int px=ix+xx,py=iy+yy;
                double g=(xx==0?1-fx:fx)*(yy==0?1-fy:fy);
                if(g<=0 || px<0 || px>=w || py<0 || py>=h) continue;
                int k=py*w+px;
                if(coverage[k]==0) { minX[k]=maxX[k]=dx;minY[k]=maxY[k]=dy; }
                else { minX[k]=Math.min(minX[k],dx);maxX[k]=Math.max(maxX[k],dx);
                       minY[k]=Math.min(minY[k],dy);maxY[k]=Math.max(maxY[k],dy); }
                coverage[k]+=g;
                for(int c=0;c<3;c++) {
                    double v=decode(a[3*i+c],tr),u=decode(b[3*j+c],tr);
                    rgb[3*k+c]+=g*clamp(v+(u-v)*t);
                }
            }
        }
        for(int k=0;k<n;k++) {
            double cover=coverage[k];
            if(cover<.75 || cover>1.25 || maxX[k]-minX[k]>1 || maxY[k]-minY[k]>1) continue;
            for(int c=0;c<3;c++) out[3*k+c]=encode(rgb[3*k+c]/cover,tr);
        }
        return out;
    }

    /** Explicit experiment settings, not production thresholds. */
    static final class CollisionLimits {
        final double minReliability,maxCodeResidual,coverageTolerance,collisionExcess;
        final int maxVectorSpread;
        CollisionLimits(double minReliability,double maxCodeResidual,double coverageTolerance,
                double collisionExcess,int maxVectorSpread) {
            if(!Double.isFinite(minReliability)||minReliability<=0||minReliability>1
                    ||!Double.isFinite(maxCodeResidual)||maxCodeResidual<0||maxCodeResidual>1
                    ||!Double.isFinite(coverageTolerance)||coverageTolerance<0||coverageTolerance>=.5
                    ||!Double.isFinite(collisionExcess)||collisionExcess<=0||collisionExcess>1
                    ||maxVectorSpread<0||maxVectorSpread>32)
                throw new IllegalArgumentException("Invalid collision limits");
            this.minReliability=minReliability;this.maxCodeResidual=maxCodeResidual;
            this.coverageTolerance=coverageTolerance;this.collisionExcess=collisionExcess;
            this.maxVectorSpread=maxVectorSpread;
        }
    }
    static final class CollisionResult {
        final short[] pixels;
        final int collisionPixels,admittedPixels,changedPixels;
        private CollisionResult(short[] pixels,int collisionPixels,int admittedPixels,int changedPixels) {
            this.pixels=pixels;this.collisionPixels=collisionPixels;
            this.admittedPixels=admittedPixels;this.changedPixels=changedPixels;
        }
    }
    /** Separate offline candidate: at collided pixels, replace analytic blending
     * only with a near-unit, motion-consistent set of reciprocal trajectories.
     * No depth inference. Ambiguity retains the exact analytic output. */
    static CollisionResult renderCollisionGuarded(short[] a,short[] b,int w,int h,Transfer tr,
            double t,long gapNs,boolean reset,byte[] field,CollisionLimits limits) {
        if(limits==null)throw new IllegalArgumentException("Missing collision limits");
        short[] out=render(a,b,w,h,tr,t,gapNs,reset,field);
        if(t==0||t==1||reset||gapNs<=0||gapNs>100_000_000L||Arrays.equals(a,b))
            return new CollisionResult(out,0,0,0);
        int n=w*h;
        ByteBuffer in=ByteBuffer.wrap(field);
        Field f=new Field(in,n),r=new Field(in,n);
        // The baseline already validated both reciprocal fields.
        Splat sa=splat(a,f,w,h,t,tr),sb=splat(b,r,w,h,1-t,tr);
        double[] rgb=new double[3*n],coverage=new double[n];
        int[] minX=new int[n],maxX=new int[n],minY=new int[n],maxY=new int[n];
        for(int i=0;i<n;i++) {
            int dx=f.dx[i],dy=f.dy[i],j=(i/w+dy)*w+i%w+dx;
            if(r.dx[j]!=-dx||r.dy[j]!=-dy
                    ||Math.min(f.reliability[i],r.reliability[j])<limits.minReliability)continue;
            int diff=0;
            for(int c=0;c<3;c++)diff=Math.max(diff,Math.abs(a[3*i+c]-b[3*j+c]));
            if((double)diff/tr.maximum>limits.maxCodeResidual)continue;
            double x=i%w+t*dx,y=i/w+t*dy;
            int ix=(int)Math.floor(x),iy=(int)Math.floor(y);
            double fx=x-ix,fy=y-iy;
            for(int yy=0;yy<2;yy++)for(int xx=0;xx<2;xx++) {
                int px=ix+xx,py=iy+yy;
                double g=(xx==0?1-fx:fx)*(yy==0?1-fy:fy);
                if(g<=0||px<0||px>=w||py<0||py>=h)continue;
                int k=py*w+px;
                if(Math.max(sa.coverage[k],sb.coverage[k])<1+limits.collisionExcess)continue;
                if(coverage[k]==0) {minX[k]=maxX[k]=dx;minY[k]=maxY[k]=dy;}
                else {minX[k]=Math.min(minX[k],dx);maxX[k]=Math.max(maxX[k],dx);
                      minY[k]=Math.min(minY[k],dy);maxY[k]=Math.max(maxY[k],dy);}
                coverage[k]+=g;
                for(int c=0;c<3;c++) {
                    double v=decode(a[3*i+c],tr),u=decode(b[3*j+c],tr);
                    rgb[3*k+c]+=g*clamp(v+(u-v)*t);
                }
            }
        }
        int collisions=0,admitted=0,changed=0;
        for(int k=0;k<n;k++) {
            if(Math.max(sa.coverage[k],sb.coverage[k])<1+limits.collisionExcess)continue;
            collisions++;
            if(Math.abs(coverage[k]-1)>limits.coverageTolerance
                    ||maxX[k]-minX[k]>limits.maxVectorSpread||maxY[k]-minY[k]>limits.maxVectorSpread)continue;
            admitted++;boolean different=false;
            for(int c=0;c<3;c++) {
                int q=3*k+c;short v=encode(rgb[q]/coverage[k],tr);
                different|=out[q]!=v;out[q]=v;
            }
            if(different)changed++;
        }
        return new CollisionResult(out,collisions,admitted,changed);
    }

    static final class DetailLimits {
        final double minReliability,minContrast;
        DetailLimits(double minReliability,double minContrast) {
            if(!Double.isFinite(minReliability)||minReliability<=0||minReliability>1
                    ||!Double.isFinite(minContrast)||minContrast<=0||minContrast>1)
                throw new IllegalArgumentException("Invalid detail limits");
            this.minReliability=minReliability;this.minContrast=minContrast;
        }
    }
    static final class DetailResult {
        final short[] pixels;
        final int eligiblePixels,changedPixels;
        private DetailResult(short[] pixels,int eligible,int changed) {
            this.pixels=pixels;this.eligiblePixels=eligible;this.changedPixels=changed;
        }
    }
    private static void movingSupport(Field f,int w,int h,double t,double floor,boolean[] veto) {
        for(int i=0;i<f.dx.length;i++) {
            if((f.dx[i]==0&&f.dy[i]==0)||f.reliability[i]<floor)continue;
            double x=i%w+t*f.dx[i],y=i/w+t*f.dy[i];
            int ix=(int)Math.floor(x),iy=(int)Math.floor(y);
            double fx=x-ix,fy=y-iy;
            for(int j=0;j<2;j++)for(int k=0;k<2;k++) {
                int xx=ix+k,yy=iy+j;
                double g=(k==0?1-fx:fx)*(j==0?1-fy:fy);
                if(g>0&&xx>=0&&xx<w&&yy>=0&&yy<h)veto[yy*w+xx]=true;
            }
        }
    }
    /** Separate conservative static detail experiment, not semantic HUD detection.
     * Full 3x3 exact endpoint agreement, trusted zero vectors and local contrast
     * are required; reliable projected moving support vetoes replacement. */
    static DetailResult renderStaticDetailGuarded(short[] a,short[] b,int w,int h,Transfer tr,
            double t,long gapNs,boolean reset,byte[] field,DetailLimits limits) {
        if(limits==null)throw new IllegalArgumentException("Missing detail limits");
        short[] out=render(a,b,w,h,tr,t,gapNs,reset,field);
        if(t==0||t==1||reset||gapNs<=0||gapNs>100_000_000L||Arrays.equals(a,b)||w<3||h<3)
            return new DetailResult(out,0,0);
        int n=w*h;
        ByteBuffer in=ByteBuffer.wrap(field);
        Field f=new Field(in,n),r=new Field(in,n);
        boolean[] veto=new boolean[n],stable=new boolean[n];
        movingSupport(f,w,h,t,limits.minReliability,veto);
        movingSupport(r,w,h,1-t,limits.minReliability,veto);
        for(int i=0;i<n;i++) {
            stable[i]=f.dx[i]==0&&f.dy[i]==0&&r.dx[i]==0&&r.dy[i]==0
                    &&Math.min(f.reliability[i],r.reliability[i])>=limits.minReliability;
            for(int c=0;c<3;c++)stable[i]&=a[3*i+c]==b[3*i+c];
        }
        int eligible=0,changed=0;
        for(int y=1;y<h-1;y++)for(int x=1;x<w-1;x++) {
            int i=y*w+x;
            boolean ok=true;int contrast=0;
            for(int yy=y-1;yy<=y+1;yy++)for(int xx=x-1;xx<=x+1;xx++) {
                int j=yy*w+xx;
                ok&=stable[j]&&!veto[j];
                for(int c=0;c<3;c++)contrast=Math.max(contrast,Math.abs(a[3*i+c]-a[3*j+c]));
            }
            if(!ok||(double)contrast/tr.maximum<limits.minContrast)continue;
            eligible++;boolean different=false;
            for(int c=0;c<3;c++) {
                int q=3*i+c;different|=out[q]!=a[q];out[q]=a[q];
            }
            if(different)changed++;
        }
        return new DetailResult(out,eligible,changed);
    }
}
