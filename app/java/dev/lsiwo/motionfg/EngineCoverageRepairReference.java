package dev.lsiwo.motionfg;

import java.util.Arrays;

/**
 * Bounded grayscale SDR frame reference for the independently trained
 * coverage repair model. Dense integer endpoint fields and reciprocal
 * reliability are caller-supplied (not the tile-grid GLES feature contract).
 * Not called by the renderer. No model is bundled or activated.
 */
final class EngineCoverageRepairReference {
    static final int MAX_PIXELS=4096, RADIUS=4, CONTEXT_RADIUS=3;
    static final long MAX_GAP_NS=100_000_000L;
    enum Mode { BASELINE, CONTEXT, LEARNED }
    private static final double[] LINEAR=new double[256];
    static {
        for(int i=0;i<256;i++) {
            double v=i/255.;
            LINEAR[i]=v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
        }
    }
    private EngineCoverageRepairReference() {}

    private static double clamp(double v) { return Math.max(0,Math.min(1,v)); }
    private static byte code(double v) {
        v=clamp(v);
        double e=v<=.0031308?12.92*v:1.055*Math.pow(v,1/2.4)-.055;
        return (byte)(int)Math.rint(255*clamp(e));
    }

    private static void validateField(int n,int[] dx,int[] dy,double[] reliability) {
        if(dx==null || dy==null || reliability==null || dx.length!=n
                || dy.length!=n || reliability.length!=n)
            throw new IllegalArgumentException("Invalid dense field geometry");
        for(int i=0;i<n;i++) {
            if(dx[i]<-RADIUS || dx[i]>RADIUS || dy[i]<-RADIUS || dy[i]>RADIUS
                    || !Double.isFinite(reliability[i]) || reliability[i]<0 || reliability[i]>1)
                throw new IllegalArgumentException("Invalid dense field sample");
        }
    }
    private static final class Splat {
        final double[] color,weight,quality,coverage;
        Splat(int n) {
            color=new double[n]; weight=new double[n];
            quality=new double[n]; coverage=new double[n];
        }
        void add(int i,double geometric,double reliability,double linear) {
            double weighted=geometric*(.05+.95*reliability);
            color[i]+=weighted*linear; weight[i]+=weighted;
            coverage[i]+=geometric; quality[i]+=geometric*reliability;
        }
    }
    private static Splat splat(byte[] source,int w,int h,double t,
            int[] dx,int[] dy,double[] reliability) {
        Splat s=new Splat(source.length);
        for(int i=0;i<source.length;i++) {
            double u=i%w+t*dx[i],v=i/w+t*dy[i];
            int x=(int)Math.floor(u),y=(int)Math.floor(v);
            double fx=u-x,fy=v-y;
            for(int j=0;j<2;j++) for(int k=0;k<2;k++) {
                int xx=x+k,yy=y+j;
                double g=(k==0?1-fx:fx)*(j==0?1-fy:fy);
                if(g>0 && xx>=0 && xx<w && yy>=0 && yy<h)
                    s.add(yy*w+xx,g,reliability[i],LINEAR[source[i]&255]);
            }
        }
        for(int i=0;i<source.length;i++) if(s.weight[i]>0) {
            s.color[i]/=s.weight[i];
            s.quality[i]=clamp(s.quality[i]/s.coverage[i]);
        }
        return s;
    }

    /** Caller owns arrays and must keep them unchanged for this synchronous
     * call. Endpoints/duplicate/reset/gap return owned copies; no model
     * prediction or flow access on those paths. No inference deadline claim.
     */
    static byte[] render(byte[] a,byte[] b,int w,int h,double t,long gapNs,boolean reset,
            int[] fx,int[] fy,double[] fc,int[] bx,int[] by,double[] bc,
            EngineNeuralFusionReference model,Mode mode) {
        long count=(long)w*h;
        if(w<=0 || h<=0 || count>MAX_PIXELS || a==null || b==null
                || a.length!=count || b.length!=count || mode==null
                || !Double.isFinite(t) || t<0 || t>1)
            throw new IllegalArgumentException("Invalid coverage frame request");
        if(t==0) return a.clone();
        if(t==1 || reset || gapNs<=0 || gapNs>MAX_GAP_NS) return b.clone();
        if(Arrays.equals(a,b)) return a.clone();
        int n=(int)count;
        validateField(n,fx,fy,fc); validateField(n,bx,by,bc);
        if(mode==Mode.LEARNED && (model==null
                || model.kind()!=EngineNeuralFusionReference.Kind.COVERAGE_REPAIR))
            throw new IllegalArgumentException("Coverage model required");
        Splat sa=splat(a,w,h,t,fx,fy,fc),sb=splat(b,w,h,1-t,bx,by,bc);
        byte[] base=new byte[n];
        double[] quality=new double[n], guide=new double[n];
        boolean[] trusted=new boolean[n];
        byte[] nearest=t<.5?a:b;
        for(int i=0;i<n;i++) {
            double va=sa.color[i],vb=sb.color[i],na=sa.coverage[i],nb=sb.coverage[i];
            double ca=sa.quality[i],cb=sb.quality[i];
            if(na==0 || nb==0) {
                base[i]=na>0?code(va):nb>0?code(vb):nearest[i];
            } else {
                double wa=(1-t)*(.05+.95*ca),wb=t*(.05+.95*cb);
                base[i]=code(va+(vb-va)*(wb/(wa+wb)));
            }
            quality[i]=Math.max(ca*Math.min(1,na),cb*Math.min(1,nb));
            trusted[i]=quality[i]>=.08 && Math.max(na,nb)>=.5;
            guide[i]=LINEAR[nearest[i]&255];
        }
        if(mode==Mode.BASELINE) return base;
        byte[] out=base.clone();
        double[] x=new double[EngineNeuralFusionReference.FEATURES];
        for(int i=0;i<n;i++) {
            if(trusted[i]) continue;
            int cx=i%w,cy=i/w,neighbors=0;
            double total=0,value=0,spread=0;
            for(int yy=Math.max(0,cy-CONTEXT_RADIUS);yy<Math.min(h,cy+CONTEXT_RADIUS+1);yy++)
                for(int xx=Math.max(0,cx-CONTEXT_RADIUS);xx<Math.min(w,cx+CONTEXT_RADIUS+1);xx++) {
                    int j=yy*w+xx;
                    if(!trusted[j]) continue;
                    double diff=Math.abs(guide[i]-guide[j]);
                    if(diff>.18) continue;
                    int distance=(xx-cx)*(xx-cx)+(yy-cy)*(yy-cy);
                    double weight=quality[j]/((1+distance)*(1+40*diff*diff));
                    double v=LINEAR[base[j]&255];
                    total+=weight; value+=weight*v;
                    spread+=weight*Math.abs(v-guide[i]); neighbors++;
                }
            if(total<=1e-12) continue;
            double old=LINEAR[base[i]&255],context=value/total;
            x[0]=old;x[1]=context;x[2]=Math.abs(old-context);x[3]=guide[i];
            x[4]=Math.abs(LINEAR[a[i]&255]-LINEAR[b[i]&255]);
            x[5]=sa.quality[i];x[6]=sb.quality[i];
            x[7]=Math.min(1,sa.coverage[i]);x[8]=Math.min(1,sb.coverage[i]);
            x[9]=t;x[10]=Math.min(1,neighbors/16.);x[11]=spread/total;
            double alpha=mode==Mode.CONTEXT?.5:model.predict(x,.5);
            out[i]=code(old+(context-old)*alpha);
        }
        return out;
    }
}
