package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

final class EngineNativeSpatialConfidenceTest {
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException e){checks++;return;}throw new AssertionError("accepted invalid tile limits");}
    private static byte[] field(int w,int h,int[] map,boolean[] trusted){
        int n=w*h;int[] inv=new int[n];for(int i=0;i<n;i++)inv[map[i]]=i;
        ByteBuffer b=ByteBuffer.allocate(48*n);
        for(int d=0;d<2;d++)for(int i=0;i<n;i++){
            int j=d==0?map[i]:inv[i];double c=trusted[d==0?i:j]?1:0;
            b.putInt(j%w-i%w).putInt(j/w-i/w).putDouble(c).putDouble(c);
        }
        return b.array();
    }
    private static byte[] swap(byte[] f){byte[] b=f.clone();int n=f.length/2;System.arraycopy(f,n,b,0,n);System.arraycopy(f,0,b,n,n);return b;}
    private static EngineNativeMotionConfidence.Evidence eval(int w,int h,int max,byte[] f,EngineNativeMotionConfidence.Limits l){
        return EngineNativeMotionConfidence.evaluate(new short[3*w*h],new short[3*w*h],w,h,max,f,l);
    }
    public static void main(String[] args){
        EngineNativeMotionConfidence.Limits base=new EngineNativeMotionConfidence.Limits(.5,0,.5);
        EngineNativeMotionConfidence.Limits tiled=new EngineNativeMotionConfidence.Limits(.5,0,.5,2,.5);
        for(int max:new int[]{255,1023}){
            byte[] f=field(4,1,new int[]{0,2,1,3},new boolean[]{true,false,true,false});
            EngineNativeMotionConfidence.Evidence e=eval(4,1,max,f,base);
            check(e.admitted&&!e.spatialChecked&&Double.isNaN(e.minForwardTileTrustedFraction));
            e=eval(4,1,max,f,tiled);
            check(!e.admitted&&e.spatialChecked&&!e.spatialAdmitted&&e.trustedFraction==.5);
            check(e.minForwardTileTrustedFraction==.5&&e.minReverseTileTrustedFraction==0);
            EngineNativeMotionConfidence.Evidence r=eval(4,1,max,swap(f),tiled);
            check(r.minForwardTileTrustedFraction==0&&r.minReverseTileTrustedFraction==.5&&!r.admitted);
            int[] map=new int[15];boolean[] good=new boolean[15];for(int i=0;i<15;i++){map[i]=i;good[i]=true;}
            e=eval(5,3,max,field(5,3,map,good),tiled);
            check(e.admitted&&e.spatialAdmitted&&e.minForwardTileTrustedFraction==1&&e.minReverseTileTrustedFraction==1);
            good[14]=false;
            e=eval(5,3,max,field(5,3,map,good),tiled);
            check(!e.admitted&&e.trustedPairs==14&&e.minForwardTileTrustedFraction==0&&e.minReverseTileTrustedFraction==0);
            e=eval(5,3,max,field(5,3,map,good),new EngineNativeMotionConfidence.Limits(.5,0,.5,64,.9));
            check(e.admitted&&e.minForwardTileTrustedFraction==14./15);
        }
        reject(()->new EngineNativeMotionConfidence.Limits(.5,0,.5,0,.5));
        reject(()->new EngineNativeMotionConfidence.Limits(.5,0,.5,2,0));
        reject(()->new EngineNativeMotionConfidence.Limits(.5,0,.5,65,.5));
        reject(()->new EngineNativeMotionConfidence.Limits(.5,0,.5,2,Double.NaN));
        System.out.println("NATIVE_SPATIAL_CONFIDENCE: "+checks+" checks passed");
    }
}
