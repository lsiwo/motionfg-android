package dev.lsiwo.motionfg;

import java.util.Arrays;

/** Full-frame, bounded research CPU provider for FG_GRAY8_SRGB_V1.
 * Ports the actual training feature producer (dense integer SAD, reciprocal
 * reliability and endpoint splats) rather than adapting unrelated GLES tiles.
 * Synchronous, grayscale SDR only, no approved deployment model or renderer call.
 */
final class EngineNeuralFgFrameReference {
    private static final int MAX_PIXELS=4096,RADIUS=4;
    private static final long MAX_GAP=100_000_000L;
    private static final double MOTION_NORM=RADIUS*Math.sqrt(2);
    private static final double[] LINEAR=new double[256];
    static {
        for(int i=0;i<256;i++){
            double v=i/255.;
            LINEAR[i]=v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
        }
    }
    private static double clamp(double v){return Math.max(0,Math.min(1,v));}
    private static byte code(double v){
        v=clamp(v);
        double e=v<=.0031308?12.92*v:1.055*Math.pow(v,1/2.4)-.055;
        return (byte)(int)Math.rint(255*clamp(e));
    }
    private static final class Field {
        final int[] dx,dy;
        final double[] confidence,reliability;
        Field(int n){dx=new int[n];dy=new int[n];confidence=new double[n];reliability=new double[n];}
    }
    private static Field match(byte[] a,byte[] b,int w,int h){
        Field f=new Field(a.length);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int xmin=Math.max(-1,-x),xmax=Math.min(1,w-1-x);
            int ymin=Math.max(-1,-y),ymax=Math.min(1,h-1-y);
            int count=(xmax-xmin+1)*(ymax-ymin+1),sum=0;
            for(int j=ymin;j<=ymax;j++)for(int i=xmin;i<=xmax;i++)
                sum+=a[(y+j)*w+x+i]&255;
            double avg=sum/(double)count,var=0;
            for(int j=ymin;j<=ymax;j++)for(int i=xmin;i<=xmax;i++){
                double delta=(a[(y+j)*w+x+i]&255)-avg;var+=delta*delta;
            }
            var/=count;
            int best=Integer.MAX_VALUE,second=Integer.MAX_VALUE,bx=0,by=0,bd=Integer.MAX_VALUE;
            for(int dy=-RADIUS;dy<=RADIUS;dy++)for(int dx=-RADIUS;dx<=RADIUS;dx++){
                if(x+dx+xmin<0||x+dx+xmax>=w||y+dy+ymin<0||y+dy+ymax>=h)continue;
                int sad=0,distance=dx*dx+dy*dy;
                for(int j=ymin;j<=ymax;j++)for(int i=xmin;i<=xmax;i++)
                    sad+=Math.abs((a[(y+j)*w+x+i]&255)-(b[(y+dy+j)*w+x+dx+i]&255));
                // Python key: (mean SAD, squared distance, dx, dy).
                if(sad<best||(sad==best&&(distance<bd||(distance==bd&&(dx<bx||(dx==bx&&dy<by)))))){
                    second=Math.min(second,best);best=sad;bd=distance;bx=dx;by=dy;
                }else second=Math.min(second,sad);
            }
            int k=y*w+x;f.dx[k]=bx;f.dy[k]=by;
            double margin=second==Integer.MAX_VALUE?0:(second-best)/(double)count;
            f.confidence[k]=clamp(var/256)*clamp(margin/12)*clamp(1-best/(48.0*count));
        }
        return f;
    }
    private static void consistency(Field a,Field b,int w,int h){
        for(int i=0;i<a.dx.length;i++){
            int x=i%w+a.dx[i],y=i/w+a.dy[i];
            if(x<0||x>=w||y<0||y>=h)continue;
            int j=y*w+x,dx=a.dx[i]+b.dx[j],dy=a.dy[i]+b.dy[j];
            a.reliability[i]=a.confidence[i]*b.confidence[j]/(1+dx*dx+dy*dy);
        }
    }
    private static final class Splat {
        final double[] color,weight,quality,coverage;
        Splat(int n){color=new double[n];weight=new double[n];quality=new double[n];coverage=new double[n];}
    }
    private static Splat splat(byte[] source,Field f,int w,int h,double t){
        Splat s=new Splat(source.length);
        for(int k=0;k<source.length;k++){
            double u=k%w+t*f.dx[k],v=k/w+t*f.dy[k];
            int x=(int)Math.floor(u),y=(int)Math.floor(v);
            double fx=u-x,fy=v-y,r=f.reliability[k],linear=LINEAR[source[k]&255];
            for(int j=0;j<2;j++)for(int i=0;i<2;i++){
                int xx=x+i,yy=y+j;
                double g=(i==0?1-fx:fx)*(j==0?1-fy:fy);
                if(g<=0||xx<0||xx>=w||yy<0||yy>=h)continue;
                int idx=yy*w+xx;double weight=g*(.05+.95*r);
                s.color[idx]+=weight*linear;s.weight[idx]+=weight;
                s.coverage[idx]+=g;s.quality[idx]+=g*r;
            }
        }
        for(int i=0;i<source.length;i++)if(s.weight[i]>0){
            s.color[i]/=s.weight[i];s.quality[i]=clamp(s.quality[i]/s.coverage[i]);
        }
        return s;
    }

    /** Immutable prepared original pair; no ground truth or scene metadata in inference. */
    static final class Pair {
        private final byte[] a,b;
        private final int w,h;
        private final Field f,r;
        private Pair(byte[] a,byte[] b,int w,int h){
            this.a=a.clone();this.b=b.clone();this.w=w;this.h=h;
            f=match(this.a,this.b,w,h);r=match(this.b,this.a,w,h);
            consistency(f,r,w,h);consistency(r,f,w,h);
        }
        byte[] render(double t,long gapNs,boolean reset,EngineModelCatalog.Approval approval){
            if(!Double.isFinite(t)||t<0||t>1)throw new IllegalArgumentException("Invalid FG phase");
            if(t==0)return a.clone();
            if(t==1||reset||gapNs<=0||gapNs>MAX_GAP)return b.clone();
            if(Arrays.equals(a,b))return a.clone();
            if(approval!=null&&(approval.deployment()||approval.contract!=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1))
                throw new IllegalArgumentException("Research FG model approval required");
            EngineNeuralFusionReference model=approval==null?null:approval.model();
            Splat sa=splat(a,f,w,h,t),sb=splat(b,r,w,h,1-t);
            byte[] out=new byte[a.length],nearest=t<.5?a:b;
            double[] x=new double[EngineNeuralFusionReference.FEATURES];
            for(int i=0;i<a.length;i++){
                double va=sa.color[i],vb=sb.color[i],na=sa.coverage[i],nb=sb.coverage[i];
                if(na==0||nb==0){out[i]=na>0?code(va):nb>0?code(vb):nearest[i];continue;}
                double ca=sa.quality[i],cb=sb.quality[i];
                double wa=(1-t)*(.05+.95*ca),wb=t*(.05+.95*cb),prior=wb/(wa+wb);
                x[0]=clamp(va);x[1]=clamp(vb);x[2]=clamp(Math.abs(va-vb));
                x[3]=ca;x[4]=cb;x[5]=Math.min(na,4)/4;x[6]=Math.min(nb,4)/4;
                x[7]=t;x[8]=prior;x[9]=clamp(Math.hypot(f.dx[i],f.dy[i])/MOTION_NORM);
                x[10]=clamp(Math.hypot(r.dx[i],r.dy[i])/MOTION_NORM);
                x[11]=Math.abs(LINEAR[a[i]&255]-LINEAR[b[i]&255]);
                double weight=model==null||prior<=0||prior>=1?prior:model.predict(x,prior);
                out[i]=code(va+(vb-va)*weight);
            }
            return out;
        }
    }

    static Pair prepare(byte[] a,byte[] b,int w,int h){
        long n=(long)w*h;
        if(w<=0||h<=0||n>MAX_PIXELS||a==null||b==null||a.length!=n||b.length!=n)
            throw new IllegalArgumentException("Invalid research FG geometry");
        return new Pair(a,b,w,h);
    }
}
