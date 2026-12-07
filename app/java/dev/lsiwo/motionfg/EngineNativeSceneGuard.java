package dev.lsiwo.motionfg;

/** Bounded two-frame RGB code-domain discontinuity evidence; not a flash detector. */
final class EngineNativeSceneGuard {
    enum Kind { CONTINUE, DUPLICATE, EXPOSURE_STEP, CUT_CANDIDATE }
    private EngineNativeSceneGuard() {}
    static final class Limits {
        final double codeDelta, changedFraction, histogramDistance, exposureDelta, exposureFraction;
        Limits(double codeDelta,double changedFraction,double histogramDistance,double exposureDelta,double exposureFraction) {
            for(double v:new double[]{codeDelta,changedFraction,histogramDistance,exposureDelta,exposureFraction})
                if(!Double.isFinite(v)||v<=0||v>1) throw new IllegalArgumentException("Invalid scene limits");
            this.codeDelta=codeDelta;this.changedFraction=changedFraction;this.histogramDistance=histogramDistance;
            this.exposureDelta=exposureDelta;this.exposureFraction=exposureFraction;
        }
    }
    static final class Evidence {
        final Kind kind;
        final double changedFraction,histogramDistance,brighterFraction,darkerFraction;
        private Evidence(Kind kind,double changed,double hist,double brighter,double darker) {
            this.kind=kind;this.changedFraction=changed;this.histogramDistance=hist;
            this.brighterFraction=brighter;this.darkerFraction=darker;
        }
    }
    /** Caller owns stable same-transfer buffers. Histograms use 16 bins per channel. */
    static Evidence evaluate(short[] a,short[] b,int w,int h,int maximum,Limits limits) {
        long count=(long)w*h;
        if(w<=0||h<=0||count>4096||(maximum!=255&&maximum!=1023)||limits==null
                ||a==null||b==null||a.length!=3*count||b.length!=3*count)
            throw new IllegalArgumentException("Invalid scene input");
        int n=(int)count,changed=0,brighter=0,darker=0;
        int[] hist=new int[48];boolean equal=true;
        for(int i=0;i<n;i++) {
            int max=0,minDelta=maximum,maxDelta=-maximum;
            for(int c=0;c<3;c++) {
                int p=a[3*i+c],q=b[3*i+c];
                if(p<0||p>maximum||q<0||q>maximum)throw new IllegalArgumentException("Invalid RGB code");
                int d=q-p;equal&=d==0;max=Math.max(max,Math.abs(d));
                minDelta=Math.min(minDelta,d);maxDelta=Math.max(maxDelta,d);
                hist[16*c+p*16/(maximum+1)]++;hist[16*c+q*16/(maximum+1)]--;
            }
            if((double)max/maximum>=limits.codeDelta)changed++;
            if((double)minDelta/maximum>=limits.exposureDelta)brighter++;
            if((double)-maxDelta/maximum>=limits.exposureDelta)darker++;
        }
        int l1=0;for(int v:hist)l1+=Math.abs(v);
        double change=(double)changed/n,distance=l1/(6.*n),up=(double)brighter/n,down=(double)darker/n;
        Kind kind=equal?Kind.DUPLICATE:Math.max(up,down)>=limits.exposureFraction?Kind.EXPOSURE_STEP:
                change>=limits.changedFraction&&distance>=limits.histogramDistance?Kind.CUT_CANDIDATE:Kind.CONTINUE;
        return new Evidence(kind,change,distance,up,down);
    }
}
