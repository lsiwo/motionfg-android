package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Full-frame, bounded research CPU provider for FG_GRAY8_SRGB_V1.
 * Ports the actual training feature producer (dense integer SAD, reciprocal
 * reliability and endpoint splats) rather than adapting unrelated GLES tiles.
 * Synchronous research only; grayscale FG plus explicit RGB reconstruction.
 * No approved deployment model or renderer call.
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
        static LearnedMotion loadResearch(byte[] raw,byte[] expected){
            return new LearnedMotion(raw,expected);
        }
        float[] gpuCoefficients(){
            float[] out=new float[weights.length];
            for(int i=0;i<out.length;i++)out[i]=(float)weights[i];
            return out;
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
            return renderInternal(t,gapNs,reset,approval,null,()->true);
        }

        /** Exact grayscale training contract, batched optional research provider.
         * Run only on a dedicated external worker. Null means cancelled; provider
         * failure is not a valid synthetic frame. Caller owns deadline, identity
         * checks and real-frame fallback. No RGB/HDR adaptation or deployment. */
        byte[] renderWithResearchProvider(double t,long gapNs,boolean reset,
                EngineModelCatalog.Approval approval,EngineInferenceWorker.BatchProvider provider,
                java.util.function.BooleanSupplier current){
            if(approval==null||approval.deployment()
                    ||approval.contract!=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1
                    ||provider==null||current==null)
                throw new IllegalArgumentException("Research FG provider and approval required");
            return renderInternal(t,gapNs,reset,approval,provider,current);
        }

        private byte[] renderInternal(double t,long gapNs,boolean reset,EngineModelCatalog.Approval approval,
                EngineInferenceWorker.BatchProvider provider,java.util.function.BooleanSupplier current){
            if(!Double.isFinite(t)||t<0||t>1)throw new IllegalArgumentException("Invalid FG phase");
            if(!current.getAsBoolean())return null;
            if(t==0)return a.clone();
            if(t==1||reset||gapNs<=0||gapNs>MAX_GAP)return b.clone();
            if(Arrays.equals(a,b))return a.clone();
            if(approval!=null&&(approval.deployment()||approval.contract!=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1))
                throw new IllegalArgumentException("Research FG model approval required");
            EngineNeuralFusionReference model=approval==null?null:approval.model();
            Splat sa=splat(a,f,w,h,t),sb=splat(b,r,w,h,1-t);
            byte[] out=new byte[a.length],nearest=t<.5?a:b;
            double[] x=new double[EngineNeuralFusionReference.FEATURES];
            // Only pixels with two contributing endpoints and a valid open
            // prior enter MFG1. All other pixels keep the existing fallback.
            double[][] rows=provider==null?null:new double[a.length][];
            double[] priors=provider==null?null:new double[a.length];
            int[] indices=provider==null?null:new int[a.length];
            int count=0;
            for(int i=0;i<a.length;i++){
                if(!current.getAsBoolean())return null;
                double va=sa.color[i],vb=sb.color[i],na=sa.coverage[i],nb=sb.coverage[i];
                if(na==0||nb==0){out[i]=na>0?code(va):nb>0?code(vb):nearest[i];continue;}
                double ca=sa.quality[i],cb=sb.quality[i];
                double wa=(1-t)*(.05+.95*ca),wb=t*(.05+.95*cb),prior=wb/(wa+wb);
                x[0]=clamp(va);x[1]=clamp(vb);x[2]=clamp(Math.abs(va-vb));
                x[3]=ca;x[4]=cb;x[5]=Math.min(na,4)/4;x[6]=Math.min(nb,4)/4;
                x[7]=t;x[8]=prior;x[9]=clamp(Math.hypot(f.dx[i],f.dy[i])/MOTION_NORM);
                x[10]=clamp(Math.hypot(r.dx[i],r.dy[i])/MOTION_NORM);
                x[11]=Math.abs(LINEAR[a[i]&255]-LINEAR[b[i]&255]);
                if(provider!=null&&prior>0&&prior<1){
                    rows[count]=x.clone();priors[count]=prior;indices[count]=i;count++;
                    // Stage the analytic result independently of provider output.
                    out[i]=code(va+(vb-va)*prior);
                }else{
                    double weight=model==null||prior<=0||prior>=1?prior:model.predict(x,prior);
                    out[i]=code(va+(vb-va)*weight);
                }
            }
            if(!current.getAsBoolean())return null;
            if(provider!=null&&count>0){
                double[] weights=provider.predict(model,Arrays.copyOf(rows,count),
                        Arrays.copyOf(priors,count),current);
                if(!current.getAsBoolean())return null;
                if(weights==null||weights.length!=count)
                    throw new IllegalStateException("Invalid FG batch length");
                // Validate every value before applying any neural reconstruction.
                weights=weights.clone();
                for(double weight:weights)if(!Double.isFinite(weight)||weight<0||weight>1)
                    throw new IllegalStateException("Invalid FG batch weight");
                for(int j=0;j<count;j++){
                    if(!current.getAsBoolean())return null;
                    int i=indices[j];
                    out[i]=code(sa.color[i]+(sb.color[i]-sa.color[i])*weights[j]);
                }
            }
            return current.getAsBoolean()?out:null;
        }
    }

    /** Explicit full-range RGB contracts; no gamut conversion or tone mapping. */
    enum RgbTransfer {
        SRGB_REC709(255), PQ_REC2020(1023);
        final int max;
        RgbTransfer(int max){this.max=max;}
    }
    private static double rgbDecode(short c,RgbTransfer tr){
        if(tr==RgbTransfer.SRGB_REC709)return LINEAR[c];
        double p=Math.pow(c/1023.,1./78.84375);
        return Math.pow(Math.max(p-.8359375,0)/(18.8515625-18.6875*p),1./.1593017578125);
    }
    private static short rgbEncode(double v,RgbTransfer tr){
        v=clamp(v);
        if(tr==RgbTransfer.SRGB_REC709)return (short)(code(v)&255);
        double p=Math.pow(v,.1593017578125);
        return (short)Math.rint(1023*clamp(Math.pow((.8359375+18.8515625*p)/(1+18.6875*p),78.84375)));
    }

    /** Full-channel matching in encoded code space. The learned SDR scorer
     * is applied to individual textured channels, never to PQ or an invented
     * RGB-trained tensor. Its bounded contribution reranks the RGB residual.
     * Color fusion below remains in the appropriate linear light space.
     */
    private static Field rgbMatch(short[] a,short[] b,int w,int h,RgbTransfer tr,LearnedMotion model){
        Field f=new Field(w*h);
        double[][] src=new double[3][9],dst=new double[3][9];
        double[] ma=new double[3],sa=new double[3],features=new double[6];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int xmin=Math.max(-1,-x),xmax=Math.min(1,w-1-x);
            int ymin=Math.max(-1,-y),ymax=Math.min(1,h-1-y);
            int count=(xmax-xmin+1)*(ymax-ymin+1);
            double texture=0;
            for(int c=0;c<3;c++){
                double sum=0,var=0;
                int k=0;
                for(int j=ymin;j<=ymax;j++)for(int i=xmin;i<=xmax;i++){
                    double v=a[3*((y+j)*w+x+i)+c]/(double)tr.max;
                    src[c][k++]=v;sum+=v;
                }
                ma[c]=sum/count;
                for(k=0;k<count;k++){double d=src[c][k]-ma[c];var+=d*d;}
                sa[c]=Math.sqrt(var/count);texture=Math.max(texture,sa[c]);
            }
            int idx=y*w+x;
            if(texture<.025)continue;
            double best=Double.POSITIVE_INFINITY,second=Double.POSITIVE_INFINITY,bestRaw=1;
            int bx=0,by=0,bd=Integer.MAX_VALUE;
            for(int dy=-RADIUS;dy<=RADIUS;dy++)for(int dx=-RADIUS;dx<=RADIUS;dx++){
                if(x+dx+xmin<0||x+dx+xmax>=w||y+dy+ymin<0||y+dy+ymax>=h)continue;
                double raw=0,learned=0,learnedWeight=0;
                for(int c=0;c<3;c++){
                    int k=0;
                    double mb=0,channelRaw=0;
                    for(int j=ymin;j<=ymax;j++)for(int i=xmin;i<=xmax;i++){
                        double v=b[3*((y+dy+j)*w+x+dx+i)+c]/(double)tr.max;
                        dst[c][k]=v;mb+=v;channelRaw+=Math.abs(src[c][k]-v);k++;
                    }
                    raw+=channelRaw;
                    if(model==null||count!=9||sa[c]<.025)continue;
                    mb/=9;
                    double sb=contrast(dst[c],mb),sum=0,max=0;
                    for(k=0;k<9;k++){
                        double d=Math.abs((src[c][k]-ma[c])/Math.max(sa[c],.04)
                                -(dst[c][k]-mb)/Math.max(sb,.04));
                        sum+=d;max=Math.max(max,d);
                    }
                    features[0]=sum/36;features[1]=max/8;features[2]=channelRaw/9;
                    features[3]=Math.abs(ma[c]-mb);features[4]=Math.abs(sa[c]-sb);
                    features[5]=Math.min(sa[c],sb);
                    double score=Math.max(-30,Math.min(30,model.score(features)));
                    learned+=sa[c]/(1+Math.exp(score));learnedWeight+=sa[c];
                }
                raw/=3*count;
                // Fixed research weight, not a quality-tuned or calibrated model.
                double cost=raw+(learnedWeight>0?.125*learned/learnedWeight:0);
                int distance=dx*dx+dy*dy;
                if(cost<best||(cost==best&&(distance<bd||(distance==bd&&(dx<bx||(dx==bx&&dy<by)))))){
                    second=Math.min(second,best);best=cost;bestRaw=raw;bx=dx;by=dy;bd=distance;
                }else second=Math.min(second,cost);
            }
            double margin=Double.isFinite(second)?Math.max(0,second-best):0;
            f.dx[idx]=bx;f.dy[idx]=by;
            f.confidence[idx]=clamp(texture/.12)*clamp(margin/.04)*clamp(1-bestRaw/.20);
        }
        return f;
    }

    private static final class RgbSplat {
        final double[] rgb,weight,quality,coverage;
        RgbSplat(int n){rgb=new double[3*n];weight=new double[n];quality=new double[n];coverage=new double[n];}
    }
    private static RgbSplat rgbSplat(short[] source,Field f,int w,int h,double t,RgbTransfer tr){
        int n=w*h;
        RgbSplat s=new RgbSplat(n);
        for(int k=0;k<n;k++){
            double u=k%w+t*f.dx[k],v=k/w+t*f.dy[k];
            int x=(int)Math.floor(u),y=(int)Math.floor(v);
            double fx=u-x,fy=v-y,r=f.reliability[k];
            double red=rgbDecode(source[3*k],tr),green=rgbDecode(source[3*k+1],tr),blue=rgbDecode(source[3*k+2],tr);
            for(int j=0;j<2;j++)for(int i=0;i<2;i++){
                int xx=x+i,yy=y+j;
                double g=(i==0?1-fx:fx)*(j==0?1-fy:fy);
                if(g<=0||xx<0||xx>=w||yy<0||yy>=h)continue;
                int q=yy*w+xx;double weight=g*(.05+.95*r);
                s.rgb[3*q]+=weight*red;s.rgb[3*q+1]+=weight*green;s.rgb[3*q+2]+=weight*blue;
                s.weight[q]+=weight;s.coverage[q]+=g;s.quality[q]+=g*r;
            }
        }
        for(int i=0;i<n;i++)if(s.weight[i]>0){
            for(int c=0;c<3;c++)s.rgb[3*i+c]/=s.weight[i];
            s.quality[i]=clamp(s.quality[i]/s.coverage[i]);
        }
        return s;
    }

    private static double linearLuma709(double r,double g,double b){
        return clamp(.2126*r+.7152*g+.0722*b);
    }

    /** Reusable RGB pair. Default fusion is analytic; the explicit research
     * overload adapts the gray SDR fusion model to linear Rec.709 luminance.
     * One scalar weight applies to all channels; this is not an RGB-trained
     * model or a deployment contract. PQ remains entirely analytic.
     */
    static final class RgbPair {
        private final short[] a,b;
        private final int w,h;
        private final RgbTransfer tr;
        private final Field f,r;
        private RgbPair(short[] a,short[] b,int w,int h,RgbTransfer tr,LearnedMotion motion){
            this.a=a.clone();this.b=b.clone();this.w=w;this.h=h;this.tr=tr;
            f=rgbMatch(this.a,this.b,w,h,tr,motion);
            r=rgbMatch(this.b,this.a,w,h,tr,motion);
            consistency(f,r,w,h);consistency(r,f,w,h);
        }
        short[] render(double t,long gapNs,boolean reset){
            return render(t,gapNs,reset,null);
        }
        short[] render(double t,long gapNs,boolean reset,EngineModelCatalog.Approval approval){
            return renderInternal(t,gapNs,reset,approval,null,()->true);
        }

        /** Explicit luminance-adapted RGB SDR research, not an RGB-trained model.
         * Same features and shared channel weight as the scalar RGB reference.
         * No PQ inference, renderer caller, or deployment admission. */
        short[] renderWithLumaResearchProvider(double t,long gapNs,boolean reset,
                EngineModelCatalog.Approval approval,EngineInferenceWorker.BatchProvider provider,
                java.util.function.BooleanSupplier current){
            if(tr!=RgbTransfer.SRGB_REC709||approval==null||approval.deployment()
                    ||approval.contract!=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1
                    ||provider==null||current==null)
                throw new IllegalArgumentException("Research SDR fusion provider required");
            return renderInternal(t,gapNs,reset,approval,provider,current);
        }

        private short[] renderInternal(double t,long gapNs,boolean reset,EngineModelCatalog.Approval approval,
                EngineInferenceWorker.BatchProvider provider,java.util.function.BooleanSupplier current){
            if(!Double.isFinite(t)||t<0||t>1)throw new IllegalArgumentException("Invalid RGB phase");
            if(approval!=null&&(tr!=RgbTransfer.SRGB_REC709||approval.deployment()
                    ||approval.contract!=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1))
                throw new IllegalArgumentException("Research SDR fusion model required");
            EngineNeuralFusionReference model=approval==null?null:approval.model();
            if(!current.getAsBoolean())return null;
            if(t==0)return a.clone();
            if(t==1||reset||gapNs<=0||gapNs>MAX_GAP)return b.clone();
            if(Arrays.equals(a,b))return a.clone();
            RgbSplat sa=rgbSplat(a,f,w,h,t,tr),sb=rgbSplat(b,r,w,h,1-t,tr);
            short[] out=new short[a.length],nearest=t<.5?a:b;
            double[] x=model==null?null:new double[EngineNeuralFusionReference.FEATURES];
            int n=w*h,count=0;
            double[][] rows=provider==null?null:new double[n][];
            double[] priors=provider==null?null:new double[n];
            int[] indices=provider==null?null:new int[n];
            for(int i=0;i<n;i++){
                if(!current.getAsBoolean())return null;
                boolean va=sa.weight[i]>0,vb=sb.weight[i]>0;
                int p=3*i;
                if(!va&&!vb){System.arraycopy(nearest,p,out,p,3);continue;}
                double wa=va?(1-t)*(.05+.95*sa.quality[i]):0;
                double wb=vb?t*(.05+.95*sb.quality[i]):0;
                double alpha=wb/(wa+wb);
                if(model!=null&&va&&vb&&alpha>0&&alpha<1){
                    // Same feature layout as the trained grayscale splat model.
                    // Luminance is derived from already linear RGB; motion,
                    // reciprocal reliability and coverage belong to the RGB pair.
                    double la=linearLuma709(sa.rgb[p],sa.rgb[p+1],sa.rgb[p+2]);
                    double lb=linearLuma709(sb.rgb[p],sb.rgb[p+1],sb.rgb[p+2]);
                    x[0]=la;x[1]=lb;x[2]=Math.abs(la-lb);
                    x[3]=sa.quality[i];x[4]=sb.quality[i];
                    x[5]=Math.min(sa.coverage[i],4)/4;
                    x[6]=Math.min(sb.coverage[i],4)/4;
                    x[7]=t;x[8]=alpha;
                    x[9]=clamp(Math.hypot(f.dx[i],f.dy[i])/MOTION_NORM);
                    x[10]=clamp(Math.hypot(r.dx[i],r.dy[i])/MOTION_NORM);
                    x[11]=Math.abs(linearLuma709(LINEAR[a[p]],LINEAR[a[p+1]],LINEAR[a[p+2]])
                            -linearLuma709(LINEAR[b[p]],LINEAR[b[p+1]],LINEAR[b[p+2]]));
                    if(provider==null)alpha=model.predict(x,alpha);
                    else {
                        rows[count]=x.clone();priors[count]=alpha;indices[count]=i;count++;
                    }
                }
                for(int c=0;c<3;c++)out[p+c]=rgbEncode(
                        sa.rgb[p+c]+(sb.rgb[p+c]-sa.rgb[p+c])*alpha,tr);
            }
            if(!current.getAsBoolean())return null;
            if(provider!=null&&count>0){
                double[] weights=provider.predict(model,Arrays.copyOf(rows,count),
                        Arrays.copyOf(priors,count),current);
                if(!current.getAsBoolean())return null;
                if(weights==null||weights.length!=count)
                    throw new IllegalStateException("Invalid RGB fusion batch length");
                weights=weights.clone();
                for(double weight:weights)if(!Double.isFinite(weight)||weight<0||weight>1)
                    throw new IllegalStateException("Invalid RGB fusion weight");
                for(int j=0;j<count;j++){
                    if(!current.getAsBoolean())return null;
                    int p=3*indices[j];
                    for(int c=0;c<3;c++)out[p+c]=rgbEncode(
                            sa.rgb[p+c]+(sb.rgb[p+c]-sa.rgb[p+c])*weights[j],tr);
                }
            }
            return current.getAsBoolean()?out:null;
        }
    }

    private static RgbPair prepareRgb(short[] a,short[] b,int w,int h,RgbTransfer tr,LearnedMotion motion){
        long n=(long)w*h;
        if(w<=0||h<=0||n>MAX_PIXELS||tr==null||a==null||b==null||a.length!=3*n||b.length!=3*n
                ||(motion!=null&&tr!=RgbTransfer.SRGB_REC709))
            throw new IllegalArgumentException("Invalid research RGB contract");
        for(short[] image:new short[][]{a,b})for(short v:image)
            if(v<0||v>tr.max)throw new IllegalArgumentException("Invalid RGB code");
        return new RgbPair(a,b,w,h,tr,motion);
    }
    static RgbPair prepareRgbAnalyticResearch(short[] a,short[] b,int w,int h,RgbTransfer tr){
        return prepareRgb(a,b,w,h,tr,null);
    }
    static RgbPair prepareRgbLearnedResearch(short[] a,short[] b,int w,int h,byte[] weights,byte[] expectedSha256){
        return prepareRgb(a,b,w,h,RgbTransfer.SRGB_REC709,new LearnedMotion(weights,expectedSha256));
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
