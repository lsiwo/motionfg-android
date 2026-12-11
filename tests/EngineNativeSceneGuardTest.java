package dev.lsiwo.motionfg;

import java.util.Arrays;

final class EngineNativeSceneGuardTest {
    private static int checks;
    private static final EngineNativeSceneGuard.Limits L=new EngineNativeSceneGuard.Limits(.2,.7,.5,.2,.8);
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException e){checks++;return;}throw new AssertionError("Invalid scene input accepted");}
    private static EngineNativeSceneGuard.Evidence eval(short[] a,short[] b,int max){return EngineNativeSceneGuard.evaluate(a,b,a.length/3,1,max,L);}

    private static EngineNativeSceneGuard.SequenceEvidence seq(short[] a,short[] b,short[] c,int max,
            long ta,long tb,long tc,EngineNativeSceneGuard.SequenceLimits s) {
        return EngineNativeSceneGuard.evaluateSequence(a,b,c,a.length/3,1,max,ta,tb,tc,L,s);
    }
    private static void sequenceTests() {
        EngineNativeSceneGuard.SequenceLimits s=new EngineNativeSceneGuard.SequenceLimits(50,60,40,.01,.75);
        for(int max:new int[]{255,1023}) {
            short[] dark=new short[12],bright=new short[12];
            Arrays.fill(bright,(short)max);
            EngineNativeSceneGuard.SequenceEvidence flash=seq(dark,bright,dark,max,0,20,40,s);
            check(flash.kind==EngineNativeSceneGuard.SequenceKind.FLASH_CANDIDATE&&flash.returnFraction==1&&flash.spanNs==40);
            check(seq(bright,dark,bright,max,0,20,40,s).kind==EngineNativeSceneGuard.SequenceKind.FLASH_CANDIDATE);
            check(seq(dark,bright,bright,max,0,20,40,s).kind==EngineNativeSceneGuard.SequenceKind.DISCONTINUITY);
            check(seq(dark,bright,dark,max,0,40,80,s).kind==EngineNativeSceneGuard.SequenceKind.DISCONTINUITY);
            check(seq(dark,bright,dark,max,0,20,71,s).kind==EngineNativeSceneGuard.SequenceKind.GAP);
            check(seq(dark,dark,dark,max,0,20,40,s).kind==EngineNativeSceneGuard.SequenceKind.FREEZE_CANDIDATE);
            check(seq(dark,dark,dark,max,0,10,20,s).kind==EngineNativeSceneGuard.SequenceKind.CONTINUE);
            check(seq(dark,dark,dark,max,0,20,71,s).kind==EngineNativeSceneGuard.SequenceKind.GAP);
            short[] endpoint=dark.clone();endpoint[0]=(short)(max/8);
            check(seq(dark,bright,endpoint,max,0,20,40,s).kind==EngineNativeSceneGuard.SequenceKind.FLASH_CANDIDATE);
            endpoint[3]=(short)(max/8);
            check(seq(dark,bright,endpoint,max,0,20,40,s).kind==EngineNativeSceneGuard.SequenceKind.DISCONTINUITY);
            short[] dim=dark.clone();dim[0]=1;
            check(seq(dark,dim,dark,max,0,20,40,s).kind==EngineNativeSceneGuard.SequenceKind.CONTINUE);
            check(seq(dark,bright,dark,max,Long.MAX_VALUE-40,Long.MAX_VALUE-20,Long.MAX_VALUE,s).spanNs==40);
            reject(()->seq(dark,bright,dark,max,0,20,20,s));
            reject(()->seq(dark,bright,dark,max,-1,20,40,s));
            reject(()->seq(dark,bright,new short[3],max,0,20,40,s));
            short[] invalid=dark.clone();invalid[0]=(short)(max+1);
            reject(()->seq(dark,bright,invalid,max,0,20,40,s));
        }
        reject(()->new EngineNativeSceneGuard.SequenceLimits(0,60,40,.01,.75));
        reject(()->new EngineNativeSceneGuard.SequenceLimits(50,60,40,Double.NaN,.75));
        reject(()->new EngineNativeSceneGuard.SequenceLimits(50,60,40,.01,0));
    }
    public static void main(String[] args){
        sequenceTests();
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
