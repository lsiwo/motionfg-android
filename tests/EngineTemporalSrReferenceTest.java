package dev.lsiwo.motionfg;

import java.util.Arrays;

final class EngineTemporalSrReferenceTest {
    public static void main(String[] args) {
        int checks=0;
        for(int s=2;s<=4;s++) {
            int w=7,h=5,n=w*h*s*s;
            EngineTemporalSrReference temporal=new EngineTemporalSrReference(w,h,s);
            EngineSpatialSrReference spatial=new EngineSpatialSrReference(w,h,s);
            float[] low=new float[w*h*3],base=new float[n*3],out=new float[n*3];
            float[] dx=new float[n],dy=new float[n],confidence=new float[n];
            Arrays.fill(confidence,1f);
            for(int i=0;i<low.length;i++)low[i]=0.2f+(i%17)*0.02f;
            spatial.reconstruct(low,base);
            long now=1_000_000_000L;
            temporal.reconstruct(low,dx,dy,confidence,out,1,0,0,now,0,0);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"first frame");
            temporal.reconstruct(low,dx,dy,confidence,out,1,0,0,now+=16_000_000L,0,0);
            check(temporal.acceptedBlocks()==w*h,"identical stable history");
            for(int i=0;i<out.length;i++)check(Math.abs(base[i]-out[i])<=1e-6f,"stable parity");
            Arrays.fill(confidence,0f);
            temporal.reconstruct(low,dx,dy,confidence,out,1,0,0,now+=16_000_000L,0,0);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"occlusion fallback");
            Arrays.fill(confidence,1f);Arrays.fill(dx,100f);
            temporal.reconstruct(low,dx,dy,confidence,out,1,0,0,now+=16_000_000L,0,0);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"out-of-range motion");
            Arrays.fill(dx,0f);Arrays.fill(low,0.95f);spatial.reconstruct(low,base);
            temporal.reconstruct(low,dx,dy,confidence,out,1,0,0,now+=16_000_000L,0,0);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"photometric rejection");
            for(int i=0;i<low.length;i++)low[i]=0.2f+(i%17)*0.02f;
            spatial.reconstruct(low,base);
            temporal.reconstruct(low,dx,dy,confidence,out,2,0,0,now+=16_000_000L,0,0);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"session reset");
            Arrays.fill(dx,0.125f);
            temporal.reconstruct(low,dx,dy,confidence,out,2,0,0,now+=16_000_000L,0.125f,0);
            check(temporal.acceptedBlocks()>0&&temporal.acceptedBlocks()<w*h,"fractional correspondence and border rejection");
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)for(int c=0;c<3;c++) {
                double sum=0;float lo=1,hi=0;
                for(int yy=Math.max(0,y-1);yy<=Math.min(h-1,y+1);yy++)
                    for(int xx=Math.max(0,x-1);xx<=Math.min(w-1,x+1);xx++){
                        float v=low[(yy*w+xx)*3+c];lo=Math.min(lo,v);hi=Math.max(hi,v);
                    }
                for(int dy0=0;dy0<s;dy0++)for(int dx0=0;dx0<s;dx0++){
                    float v=out[((y*s+dy0)*w*s+x*s+dx0)*3+c];
                    check(Float.isFinite(v)&&v>=lo&&v<=hi,"local range");sum+=v;
                }
                check(Math.abs(sum/(s*s)-low[(y*w+x)*3+c])<1e-6,"genuine box mean");checks++;
            }
            temporal.reconstruct(low,dx,dy,confidence,out,2,0,0,now+=16_000_000L,0,0.8f);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"scene cut");
            temporal.reconstruct(low,dx,dy,confidence,out,2,0,0,now+=200_000_000L,0,0);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"stale history");
            temporal.reset();
            temporal.reconstruct(low,dx,dy,confidence,out,2,0,0,now+=16_000_000L,0,0);
            check(Arrays.equals(base,out)&&temporal.acceptedBlocks()==0,"explicit reset");
        }
        System.out.println("TEMPORAL_SR_REFERENCE: "+checks+" block-channel checks and reset/rejection fixtures passed");
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
