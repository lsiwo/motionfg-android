package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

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
    /** Research-only MFM1: big-endian 97 doubles, separate from fusion weights.
     * Hash identifies the expected research artifact, not deployment approval.
     */
    static final class LearnedMotion {
        static final int BYTES=4+97*8;
        private final double[] weights=new double[97];
        private LearnedMotion(byte[] raw,byte[] expected){
            if(raw==null||raw.length!=BYTES||expected==null||expected.length!=32)
                throw new IllegalArgumentException("Invalid motion checkpoint size");
            byte[] own=raw.clone();
            try {
                if(!MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(own),expected))
                    throw new IllegalArgumentException("Motion checkpoint digest mismatch");
            } catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
            ByteBuffer b=ByteBuffer.wrap(own);
            if(b.getInt()!=0x4d464d31)throw new IllegalArgumentException("Invalid motion schema");
            for(int i=0;i<weights.length;i++){
                double v=b.getDouble();
                if(!Double.isFinite(v)||Math.abs(v)>100)throw new IllegalArgumentException("Invalid motion coefficient");
                weights[i]=v;
            }
        }
        private double score(double[] x){
            double z=0;
            for(int j=0;j<12;j++){
                double v=0;
                for(int k=0;k<6;k++)v+=weights[j*6+k]*x[k];
                z+=weights[84+j]*Math.tanh(v+weights[72+j]);
            }
            return z+weights[96];
        }
    }

    private static double patchStats(byte[] image,int w,int x,int y,double[] values){
        double avg=0;
        int k=0;
        for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){
            values[k]=(image[(y+j)*w+x+i]&255)/255.;avg+=values[k++];
        }
        return avg/9;
    }
    private static double contrast(double[] p,double mean){
        double v=0;
        for(double x:p){double d=x-mean;v+=d*d;}
        return Math.sqrt(v/9);
    }
    private static Field learnedMatch(byte[] a,byte[] b,int w,int h,LearnedMotion model){
        Field f=match(a,b,w,h);
        double[] src=new double[9],dst=new double[9],x=new double[6];
        for(int y=1;y<h-1;y++)for(int px=1;px<w-1;px++){
            int idx=y*w+px;
            double ma=patchStats(a,w,px,y,src),sa=contrast(src,ma);
            if(sa<.025){f.dx[idx]=0;f.dy[idx]=0;f.confidence[idx]=0;continue;}
            double best=Double.NEGATIVE_INFINITY,second=Double.NEGATIVE_INFINITY;
            int bx=0,by=0,bd=Integer.MAX_VALUE;
            for(int dy=-RADIUS;dy<=RADIUS;dy++)for(int dx=-RADIUS;dx<=RADIUS;dx++){
                int tx=px+dx,ty=y+dy;
                if(tx<1||tx>=w-1||ty<1||ty>=h-1)continue;
                double mb=patchStats(b,w,tx,ty,dst),sb=contrast(dst,mb);
                double sum=0,max=0,raw=0;
                for(int k=0;k<9;k++){
                    double d=Math.abs((src[k]-ma)/Math.max(sa,.04)-(dst[k]-mb)/Math.max(sb,.04));
                    sum+=d;max=Math.max(max,d);raw+=Math.abs(src[k]-dst[k]);
                }
                x[0]=sum/36;x[1]=max/8;x[2]=raw/9;x[3]=Math.abs(ma-mb);
                x[4]=Math.abs(sa-sb);x[5]=Math.min(sa,sb);
                double score=model.score(x);
                int distance=dx*dx+dy*dy;
                if(score>best||(score==best&&(distance<bd||(distance==bd&&(dx<bx||(dx==bx&&dy<by)))))){
                    second=Math.max(second,best);best=score;bx=dx;by=dy;bd=distance;
                }else second=Math.max(second,score);
            }
            double margin=Double.isFinite(second)?best-second:0;
            f.dx[idx]=bx;f.dy[idx]=by;
            f.confidence[idx]=clamp(sa/.12)*clamp(margin/2)/(1+Math.exp(-Math.max(-30,Math.min(30,best))));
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
        private Pair(byte[] a,byte[] b,int w,int h,LearnedMotion motion){
            this.a=a.clone();this.b=b.clone();this.w=w;this.h=h;
            f=motion==null?match(this.a,this.b,w,h):learnedMatch(this.a,this.b,w,h,motion);
            r=motion==null?match(this.b,this.a,w,h):learnedMatch(this.b,this.a,w,h,motion);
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
        return prepare(a,b,w,h,null);
    }

    static Pair prepareLearnedResearch(byte[] a,byte[] b,int w,int h,byte[] weights,byte[] expectedSha256){
        return prepare(a,b,w,h,new LearnedMotion(weights,expectedSha256));
    }

    private static Pair prepare(byte[] a,byte[] b,int w,int h,LearnedMotion motion){
        long n=(long)w*h;
        if(w<=0||h<=0||n>MAX_PIXELS||a==null||b==null||a.length!=n||b.length!=n)
            throw new IllegalArgumentException("Invalid research FG geometry");
        return new Pair(a,b,w,h,motion);
    }
}
