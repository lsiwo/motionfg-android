package dev.lsiwo.motionfg;

/** Test-only oracle for the production SDR temporal shader, with quantized inputs. */
final class EngineProductionSrContractOracle {
    private EngineProductionSrContractOracle() {}
    static double decode(int code) {
        double v=code/255.0;
        return v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
    }
    private static int encode(double v) {
        v=Math.max(0,Math.min(1,v));
        return (int)Math.round(255*(v<=.0031308?12.92*v:1.055*Math.pow(v,1/2.4)-.055));
    }
    private static double rgb(byte[] a,int i,int c){return decode(a[4*i+c]&255);}
    private static double clamp(double v,double lo,double hi){return Math.max(lo,Math.min(hi,v));}
    private static double prior(byte[] history,int ow,int oh,double x,double y,int c){
        int x0=(int)Math.floor(x),y0=(int)Math.floor(y),x1=Math.min(x0+1,ow-1),y1=Math.min(y0+1,oh-1);
        double fx=x-x0,fy=y-y0;
        return (rgb(history,y0*ow+x0,c)*(1-fx)+rgb(history,y0*ow+x1,c)*fx)*(1-fy)
                +(rgb(history,y1*ow+x0,c)*(1-fx)+rgb(history,y1*ow+x1,c)*fx)*fy;
    }
    static boolean sceneCut(byte[] oldLow,byte[] low,int w,int h){
        int changed=0;
        for(int y=0;y<4;y++)for(int x=0;x<8;x++){
            int i=Math.min(h-1,(int)((y+.5)*h/4))*w+Math.min(w-1,(int)((x+.5)*w/8));
            double delta=0;
            for(int c=0;c<3;c++)delta=Math.max(delta,Math.abs(rgb(oldLow,i,c)-rgb(low,i,c)));
            if(delta>.25)changed++;
        }
        return changed>=12;
    }
    static final class Result {
        final byte[] rgba;
        final boolean[] accepted;
        final int acceptedBlocks,changedChannels;
        Result(byte[] rgba,boolean[] accepted,int blocks,int changed){
            this.rgba=rgba;this.accepted=accepted;acceptedBlocks=blocks;changedChannels=changed;
        }
    }
    static Result evaluate(int w,int h,byte[] low,byte[] current,byte[] history,
            float[] dx,float[] dy,float[] confidence,boolean sceneCut,double weight){
        int ow=w*2,oh=h*2,n=ow*oh;
        if(w<=0||h<=0||low.length!=4*w*h||current.length!=4*n||history.length!=4*n
                ||dx.length!=n||dy.length!=n||confidence.length!=n||!Double.isFinite(weight)||weight<0||weight>.12)
            throw new IllegalArgumentException("Invalid production SR oracle input");
        byte[] out=current.clone();boolean[] accepted=new boolean[w*h];int blocks=0,changed=0;
        for(int i=0;i<n;i++)out[4*i+3]=(byte)255;
        if(sceneCut||weight==0)return new Result(out,accepted,0,0);
        double[][] candidate=new double[4][3];
        for(int by=0;by<h;by++)for(int bx=0;bx<w;bx++){
            boolean valid=true;
            for(int k=0;k<4&&valid;k++){
                int x=bx*2+k%2,y=by*2+k/2,i=y*ow+x;
                double px=x+dx[i],py=y+dy[i],conf=confidence[i];
                if(!Double.isFinite(px)||!Double.isFinite(py)||!(conf>=.75&&conf<=1)
                        ||Math.hypot(dx[i],dy[i])>32||px<0||px>ow-1||py<0||py>oh-1){valid=false;break;}
                for(int c=0;c<3;c++){
                    double now=rgb(current,i,c),hist=prior(history,ow,oh,px,py,c);
                    if(Math.abs(hist-now)>.08){valid=false;break;}
                    candidate[k][c]=now+(hist-now)*weight*conf;
                }
            }
            if(!valid)continue;
            accepted[by*w+bx]=true;blocks++;
            for(int c=0;c<3;c++){
                double target=rgb(low,by*w+bx,c),lo=target,hi=target;
                for(int y=Math.max(0,by-1);y<=Math.min(h-1,by+1);y++)
                    for(int x=Math.max(0,bx-1);x<=Math.min(w-1,bx+1);x++){
                        double v=rgb(low,y*w+x,c);lo=Math.min(lo,v);hi=Math.max(hi,v);
                    }
                double mn=Double.POSITIVE_INFINITY,mx=Double.NEGATIVE_INFINITY;
                for(int k=0;k<4;k++){mn=Math.min(mn,candidate[k][c]);mx=Math.max(mx,candidate[k][c]);}
                double left=lo-mx,right=hi-mn;
                for(int k=0;k<48;k++){
                    double mid=(left+right)*.5,sum=0;
                    for(int q=0;q<4;q++)sum+=clamp(candidate[q][c]+mid,lo,hi);
                    if(sum<target*4)left=mid;else right=mid;
                }
                for(int k=0;k<4;k++){
                    int i=(by*2+k/2)*ow+bx*2+k%2;
                    int code=encode(target==lo||target==hi?target:clamp(candidate[k][c]+(left+right)*.5,lo,hi));
                    out[4*i+c]=(byte)code;if(out[4*i+c]!=current[4*i+c])changed++;
                }
            }
        }
        return new Result(out,accepted,blocks,changed);
    }
    static int verify(Result expected,byte[] current,byte[] actual,int w,int h){
        int ow=w*2,n=ow*h*2,max=0;
        if(actual.length!=n*4||current.length!=n*4||expected.rgba.length!=n*4)throw new IllegalArgumentException("Output length");
        for(int i=0;i<n;i++){
            if((actual[i*4+3]&255)!=255)throw new AssertionError("Production SR alpha");
            boolean accepted=expected.accepted[(i/ow/2)*w+(i%ow/2)];
            for(int c=0;c<3;c++){
                int j=4*i+c,error=Math.abs((actual[j]&255)-(expected.rgba[j]&255));
                if(!accepted&&actual[j]!=current[j])throw new AssertionError("Non-exact rejected block");
                if(error>1)throw new AssertionError("Production SR oracle mismatch at byte "+j);
                max=Math.max(max,error);
            }
        }
        return max;
    }
}
