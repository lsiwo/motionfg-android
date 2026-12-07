package dev.lsiwo.motionfg;

import java.util.Arrays;

final class EngineNativeSceneGuardTest {
    private static int checks;
    private static final EngineNativeSceneGuard.Limits L=new EngineNativeSceneGuard.Limits(.2,.7,.5,.2,.8);
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException e){checks++;return;}throw new AssertionError("Invalid scene input accepted");}
    private static EngineNativeSceneGuard.Evidence eval(short[] a,short[] b,int max){return EngineNativeSceneGuard.evaluate(a,b,a.length/3,1,max,L);}
    public static void main(String[] args){
        for(int max:new int[]{255,1023}){
            short[] a=new short[12],b=new short[12];Arrays.fill(b,(short)max);
            check(eval(a,a,max).kind==EngineNativeSceneGuard.Kind.DUPLICATE);
            EngineNativeSceneGuard.Evidence up=eval(a,b,max),down=eval(b,a,max);
            check(up.kind==EngineNativeSceneGuard.Kind.EXPOSURE_STEP&&up.brighterFraction==1&&up.histogramDistance==1);
            check(down.kind==up.kind&&down.darkerFraction==1&&down.changedFraction==1);
            Arrays.fill(a,(short)0);Arrays.fill(b,(short)0);
            for(int i=0;i<4;i++){a[3*i]=(short)max;b[3*i+2]=(short)max;}
            EngineNativeSceneGuard.Evidence cut=eval(a,b,max);
            check(cut.kind==EngineNativeSceneGuard.Kind.CUT_CANDIDATE&&cut.histogramDistance==2./3);
            check(eval(b,a,max).kind==cut.kind);
            b=a.clone();b[0]=0;b[2]=(short)max;
            check(eval(a,b,max).kind==EngineNativeSceneGuard.Kind.CONTINUE);
            b=a.clone();b[1]=1;check(eval(a,b,max).kind==EngineNativeSceneGuard.Kind.CONTINUE);
            short[] invalid=a.clone();invalid[0]=(short)(max+1);reject(()->eval(a,invalid,max));
            // Same histogram spatial permutation: explicitly not a reliable cut signal.
            short[] x={0,0,0,(short)max,0,0},y={(short)max,0,0,0,0,0};
            check(eval(x,y,max).kind==EngineNativeSceneGuard.Kind.CONTINUE);
        }
        reject(()->new EngineNativeSceneGuard.Limits(0,.7,.5,.2,.8));
        reject(()->new EngineNativeSceneGuard.Limits(.2,Double.NaN,.5,.2,.8));
        reject(()->EngineNativeSceneGuard.evaluate(new short[3],new short[3],0,1,255,L));
        reject(()->EngineNativeSceneGuard.evaluate(new short[3],new short[3],4097,1,255,L));
        System.out.println("NATIVE_SCENE_GUARD: "+checks+" checks passed");
    }
}
