package dev.lsiwo.motionfg;

/** Conservative two-frame normalized linear RGB reference, not live or neural SR.
 * Motion is caller-supplied current-to-previous displacement on the HR grid.
 * Only genuine spatial reconstructions enter history; never feed generated frames.
 * A whole LR block is rejected if any HR sample has unreliable correspondence.
 */
final class EngineTemporalSrReference {
    private static final float MIN_CONFIDENCE=0.75f, MAX_RESIDUAL=0.08f;
    private final int w,h,s,ow,oh,n;
    private final EngineSpatialSrReference spatial;
    private final EngineTemporalHistoryPolicy policy=new EngineTemporalHistoryPolicy();
    private final float[] current, previous, candidate;
    private boolean previousValid;
    private int acceptedBlocks;

    EngineTemporalSrReference(int width,int height,int scale) {
        spatial=new EngineSpatialSrReference(width,height,scale);
        w=width;h=height;s=scale;ow=w*s;oh=h*s;n=ow*oh;
        current=new float[spatial.outputLength()];
        previous=new float[current.length];candidate=new float[s*s*3];
    }

    int outputLength(){return current.length;}
    int acceptedBlocks(){return acceptedBlocks;}
    void reset(){policy.reset();previousValid=false;acceptedBlocks=0;}

    /** dx/dy/confidence are HR-pixel arrays. Confidence zero marks occlusion or
     * invalid motion. Invalid metadata/buffers reject before history advances.
     * Caller must supply only genuine observations in matching linear color domain.
     */
    void reconstruct(float[] low,float[] dx,float[] dy,float[] confidence,float[] output,
            long session,int rotation,int color,long timestamp,float peakMotion,float sceneScore) {
        if(low==null||dx==null||dy==null||confidence==null||output==null
                ||dx.length!=n||dy.length!=n||confidence.length!=n||output.length!=current.length
                ||output==low||output==dx||output==dy||output==confidence)
            throw new IllegalArgumentException("Invalid temporal SR buffers");
        for(int i=0;i<n;i++) {
            if(!Float.isFinite(dx[i])||!Float.isFinite(dy[i])||!Float.isFinite(confidence[i])
                    ||confidence[i]<0f||confidence[i]>1f)
                throw new IllegalArgumentException("Invalid motion/confidence");
        }
        spatial.reconstruct(low,current);
        EngineTemporalHistoryPolicy.Decision decision=policy.evaluate(session,ow,oh,rotation,color,
                timestamp,peakMotion,sceneScore);
        System.arraycopy(current,0,output,0,current.length);
        acceptedBlocks=0;
        if(previousValid&&decision.reuseHistory()) {
            for(int y=0;y<h;y++)for(int x=0;x<w;x++) {
                if(prepare(x,y,dx,dy,confidence,decision.maxHistoryWeight())) {
                    project(low,output,x,y);
                    acceptedBlocks++;
                }
            }
        }
        // Never feed the temporally blended result back into history.
        System.arraycopy(current,0,previous,0,current.length);
        previousValid=true;
    }

    private boolean prepare(int lx,int ly,float[] dx,float[] dy,float[] confidence,float weight) {
        for(int y=0;y<s;y++)for(int x=0;x<s;x++) {
            int hx=lx*s+x,hy=ly*s+y,i=hy*ow+hx;
            float px=hx+dx[i],py=hy+dy[i];
            if(confidence[i]<MIN_CONFIDENCE||Math.hypot(dx[i],dy[i])>EngineTemporalHistoryPolicy.MAX_REUSABLE_MOTION_PIXELS
                    ||px<0||py<0||px>ow-1||py>oh-1)return false;
            int x0=(int)Math.floor(px),y0=(int)Math.floor(py);
            int x1=Math.min(ow-1,x0+1),y1=Math.min(oh-1,y0+1);
            double fx=px-x0,fy=py-y0;
            for(int c=0;c<3;c++) {
                double a=previous[(y0*ow+x0)*3+c]*(1-fx)+previous[(y0*ow+x1)*3+c]*fx;
                double b=previous[(y1*ow+x0)*3+c]*(1-fx)+previous[(y1*ow+x1)*3+c]*fx;
                double hist=a*(1-fy)+b*fy,now=current[i*3+c];
                if(Math.abs(hist-now)>MAX_RESIDUAL)return false;
                candidate[(y*s+x)*3+c]=(float)(now+(hist-now)*weight*confidence[i]);
            }
        }
        return true;
    }

    // Preserve current genuine LR box observation and channel-local range.
    private void project(float[] low,float[] output,int lx,int ly) {
        for(int c=0;c<3;c++) {
            double target=low[(ly*w+lx)*3+c],lo=target,hi=target;
            for(int y=Math.max(0,ly-1);y<=Math.min(h-1,ly+1);y++)
                for(int x=Math.max(0,lx-1);x<=Math.min(w-1,lx+1);x++) {
                    double v=low[(y*w+x)*3+c];lo=Math.min(lo,v);hi=Math.max(hi,v);
                }
            double mn=Double.POSITIVE_INFINITY,mx=Double.NEGATIVE_INFINITY;
            for(int i=0;i<s*s;i++){double v=candidate[3*i+c];mn=Math.min(mn,v);mx=Math.max(mx,v);}
            double left=lo-mx,right=hi-mn;
            for(int k=0;k<30;k++) {
                double mid=(left+right)*0.5,sum=0;
                for(int i=0;i<s*s;i++)sum+=clamp(candidate[3*i+c]+mid,lo,hi);
                if(sum<target*s*s)left=mid;else right=mid;
            }
            double shift=(left+right)*0.5;
            for(int y=0;y<s;y++)for(int x=0;x<s;x++) {
                double v=target==lo||target==hi?target:clamp(candidate[(y*s+x)*3+c]+shift,lo,hi);
                output[((ly*s+y)*ow+lx*s+x)*3+c]=(float)v;
            }
        }
    }
    private static double clamp(double x,double lo,double hi){return Math.max(lo,Math.min(hi,x));}
}
