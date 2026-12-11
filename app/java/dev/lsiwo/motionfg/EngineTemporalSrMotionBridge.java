package dev.lsiwo.motionfg;

/** Bounded CPU research bridge. Never execute the motion solver on the GL thread.
 * Converts genuine LR linear RGB to luma, solves current-to-previous and
 * previous-to-current motion, then expands only consistent LR tiles to HR.
 * Confidence is conservative evidence, not a calibrated occlusion probability.
 */
final class EngineTemporalSrMotionBridge {
    private static final float MIN_CONFIDENCE=0.75f, MAX_COST=0.08f;
    private static final float MAX_RECIPROCAL_ERROR=0.5f;
    private final int w,h,s,ow,oh;
    private final byte[] previousLuma,currentLuma;
    private final float[] dx,dy,confidence;
    private final EngineTemporalSrReference temporal;
    private boolean anchored;
    private long session,timestamp;
    private int rotation,color;

    EngineTemporalSrMotionBridge(int w,int h,int scale) {
        if(w<8||h<8||(long)w*h>4096)throw new IllegalArgumentException("Research geometry");
        temporal=new EngineTemporalSrReference(w,h,scale);
        this.w=w;this.h=h;s=scale;ow=w*s;oh=h*s;
        previousLuma=new byte[w*h];currentLuma=new byte[w*h];
        dx=new float[ow*oh];dy=new float[dx.length];confidence=new float[dx.length];
    }
    int outputLength(){return temporal.outputLength();}
    int acceptedBlocks(){return temporal.acceptedBlocks();}
    void reset(){anchored=false;temporal.reset();}

    /** Only genuine consecutive observations. All buffers are caller-owned;
     * sceneScore is external evidence, not inferred from motion confidence.
     */
    void reconstruct(float[] low,float[] out,long newSession,int newRotation,int newColor,
            long now,float sceneScore) {
        if(low==null||low.length!=w*h*3||out==null||out.length!=outputLength()
                ||now<=0||newColor<0||!Float.isFinite(sceneScore)||sceneScore<0||sceneScore>1
                ||(newRotation!=0&&newRotation!=90&&newRotation!=180&&newRotation!=270))
            throw new IllegalArgumentException("Invalid temporal bridge input");
        for(float v:low)if(!Float.isFinite(v)||v<0||v>1)throw new IllegalArgumentException("Invalid RGB");
        for(int i=0;i<w*h;i++)currentLuma[i]=(byte)Math.round(255f*(0.2126f*low[i*3]+0.7152f*low[i*3+1]+0.0722f*low[i*3+2]));
        java.util.Arrays.fill(dx,0);java.util.Arrays.fill(dy,0);java.util.Arrays.fill(confidence,0);
        float peak=0;
        if(anchored&&session==newSession&&rotation==newRotation&&color==newColor
                &&now>timestamp&&now-timestamp<=EngineTemporalHistoryPolicy.MAX_HISTORY_GAP_NANOS
                &&sceneScore<EngineTemporalHistoryPolicy.SCENE_CUT_THRESHOLD) {
            // Solver direction is first image -> second image. Never negate the
            // forward flow as a substitute for a solved reverse correspondence.
            ReferenceMotionSolver.FlowField back=ReferenceMotionSolver.solve(currentLuma,previousLuma,w,h,w,4,2,4);
            ReferenceMotionSolver.FlowField forward=ReferenceMotionSolver.solve(previousLuma,currentLuma,w,h,w,4,2,4);
            peak=expand(back,forward,w,h,s,dx,dy,confidence);
        }
        temporal.reconstruct(low,dx,dy,confidence,out,newSession,newRotation,newColor,now,peak,sceneScore);
        System.arraycopy(currentLuma,0,previousLuma,0,currentLuma.length);
        session=newSession;rotation=newRotation;color=newColor;timestamp=now;anchored=true;
    }

    /** Package-private deterministic mapping; output arrays must be pre-zeroed.
     * Each HR location is checked separately, including its mapped endpoint.
     */
    static float expand(ReferenceMotionSolver.FlowField back,ReferenceMotionSolver.FlowField forward,
            int w,int h,int scale,float[] dx,float[] dy,float[] confidence) {
        int ow=w*scale,oh=h*scale;
        float peak=0;
        for(int y=0;y<oh;y++)for(int x=0;x<ow;x++){
            int i=y*ow+x,c=x/scale/back.tileSize,r=y/scale/back.tileSize;
            float bx=back.dxAt(c,r),by=back.dyAt(c,r);
            float conf=back.confidenceAt(c,r);
            if(!Float.isFinite(bx)||!Float.isFinite(by)||!(conf>=MIN_CONFIDENCE)
                    ||!(back.bestCostAt(c,r)<=MAX_COST))continue;
            float hx=bx*scale,hy=by*scale,px=x+hx,py=y+hy;
            if(px<0||py<0||px>ow-1||py>oh-1)continue;
            float mag=(float)Math.hypot(hx,hy);
            if(mag>EngineTemporalHistoryPolicy.MAX_REUSABLE_MOTION_PIXELS)continue;
            int fc=(int)(px/scale)/forward.tileSize,fr=(int)(py/scale)/forward.tileSize;
            float fx=forward.dxAt(fc,fr),fy=forward.dyAt(fc,fr);
            float combined=Math.min(conf,forward.confidenceAt(fc,fr));
            if(!(combined>=MIN_CONFIDENCE)||!(forward.bestCostAt(fc,fr)<=MAX_COST)
                    ||!(Math.hypot(bx+fx,by+fy)<=MAX_RECIPROCAL_ERROR))continue;
            dx[i]=hx;dy[i]=hy;confidence[i]=Math.min(1f,combined);
            peak=Math.max(peak,mag);
        }
        return peak;
    }
}
