package dev.lsiwo.motionfg;

import java.util.Arrays;

final class EngineTemporalSrMotionBridgeTest {
    private static ReferenceMotionSolver.FlowField field(float dx,float dy,float conf,float cost) {
        float[] x=new float[4],y=new float[4],c=new float[4],b=new float[4],s=new float[4];
        Arrays.fill(x,dx);Arrays.fill(y,dy);Arrays.fill(c,conf);Arrays.fill(b,cost);Arrays.fill(s,1);
        return new ReferenceMotionSolver.FlowField(2,2,4,x,y,c,b,s,conf,cost,4);
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    public static void main(String[] args) {
        int checks=0;
        for(int scale=2;scale<=4;scale++) {
            int side=8*scale,n=side*side;
            float[] x=new float[n],y=new float[n],c=new float[n];
            float peak=EngineTemporalSrMotionBridge.expand(field(-1,0,1,0),field(1,0,1,0),8,8,scale,x,y,c);
            check(peak==scale,"HR units");
            for(int i=0;i<n;i++){
                boolean inside=i%side>=scale;
                check(c[i]==(inside?1:0)&&x[i]==(inside?-scale:0)&&y[i]==0,"direction and border");
                checks++;
            }
            for(ReferenceMotionSolver.FlowField bad:new ReferenceMotionSolver.FlowField[]{
                    field(-1,0,1,0),field(1,0,.2f,0),field(1,0,1,.2f),field(Float.NaN,0,1,0)}){
                Arrays.fill(x,0);Arrays.fill(y,0);Arrays.fill(c,0);
                check(EngineTemporalSrMotionBridge.expand(field(-1,0,1,0),bad,8,8,scale,x,y,c)==0,"reciprocity rejection");
                for(float v:c)check(v==0,"confidence rejection");
            }
            EngineTemporalSrMotionBridge bridge=new EngineTemporalSrMotionBridge(8,8,scale);
            EngineSpatialSrReference spatial=new EngineSpatialSrReference(8,8,scale);
            float[] low=new float[192],out=new float[bridge.outputLength()],base=new float[out.length];
            Arrays.fill(low,.5f);spatial.reconstruct(low,base);
            bridge.reconstruct(low,out,1,0,0,1_000_000_000L,0);
            check(Arrays.equals(out,base)&&bridge.acceptedBlocks()==0,"first frame");
            bridge.reconstruct(low,out,1,0,0,1_016_000_000L,0);
            check(Arrays.equals(out,base)&&bridge.acceptedBlocks()==0,"flat ambiguous solver");
            // Exercise the real two-direction solver on a textured translated pair.
            for(int i=0;i<64;i++)for(int k=0;k<3;k++)low[3*i+k]=((i*73+i*i*19)%251)/250f;
            bridge.reconstruct(low,out,2,0,0,1_032_000_000L,0);
            float[] prior=low.clone();
            for(int i=0;i<64;i++)System.arraycopy(prior,3*(i/8*8+Math.max(0,i%8-1)),low,3*i,3);
            bridge.reconstruct(low,out,2,0,0,1_048_000_000L,0);
            for(int ly=0;ly<8;ly++)for(int lx=0;lx<8;lx++)for(int k=0;k<3;k++){
                double sum=0;
                for(int yy=0;yy<scale;yy++)for(int xx=0;xx<scale;xx++)
                    sum+=out[((ly*scale+yy)*side+lx*scale+xx)*3+k];
                check(Math.abs(sum/(scale*scale)-low[(ly*8+lx)*3+k])<1e-6,"genuine mean");
                checks++;
            }
            spatial.reconstruct(low,base);
            bridge.reconstruct(low,out,2,0,0,1_248_000_000L,0);
            check(Arrays.equals(out,base)&&bridge.acceptedBlocks()==0,"gap fallback");
            bridge.reset();
            bridge.reconstruct(low,out,2,0,0,1_264_000_000L,0);
            check(Arrays.equals(out,base)&&bridge.acceptedBlocks()==0,"reset fallback");
        }
        System.out.println("TEMPORAL_SR_MOTION_BRIDGE: "+checks+" mapping/observation checks and rejection fixtures passed");
    }
}
