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

    enum SequenceKind { CONTINUE, DISCONTINUITY, FLASH_CANDIDATE, FREEZE_CANDIDATE, GAP }
    static final class SequenceLimits {
        final long maxGapNs, maxFlashSpanNs, minFreezeSpanNs;
        final double returnDelta, returnFraction;
        SequenceLimits(long maxGapNs,long maxFlashSpanNs,long minFreezeSpanNs,
                double returnDelta,double returnFraction) {
            if(maxGapNs<=0||maxFlashSpanNs<=0||minFreezeSpanNs<=0
                    ||!Double.isFinite(returnDelta)||returnDelta<0||returnDelta>1
                    ||!Double.isFinite(returnFraction)||returnFraction<=0||returnFraction>1)
                throw new IllegalArgumentException("Invalid sequence limits");
            this.maxGapNs=maxGapNs;this.maxFlashSpanNs=maxFlashSpanNs;this.minFreezeSpanNs=minFreezeSpanNs;
            this.returnDelta=returnDelta;this.returnFraction=returnFraction;
        }
    }
    static final class SequenceEvidence {
        final SequenceKind kind;
        final Evidence first, second;
        final long spanNs;
        final double returnFraction;
        private SequenceEvidence(SequenceKind kind,Evidence first,Evidence second,long span,double fraction) {
            this.kind=kind;this.first=first;this.second=second;this.spanNs=span;this.returnFraction=fraction;
        }
    }
    /** Three already available, same-transfer frames only. Never wait for a future frame.
     * Caller must reset history on capture generation, resize or transfer changes. */
    static SequenceEvidence evaluateSequence(short[] a,short[] b,short[] c,int w,int h,int maximum,
            long ta,long tb,long tc,Limits limits,SequenceLimits sequence) {
        if(ta<0||tb<=ta||tc<=tb||sequence==null)
            throw new IllegalArgumentException("Invalid sequence timestamps or limits");
        Evidence first=evaluate(a,b,w,h,maximum,limits),second=evaluate(b,c,w,h,maximum,limits);
        long span=tc-ta;
        int n=a.length/3,returned=0;
        for(int i=0;i<n;i++) {
            int delta=0;
            for(int k=0;k<3;k++)delta=Math.max(delta,Math.abs(a[3*i+k]-c[3*i+k]));
            if((double)delta/maximum<=sequence.returnDelta)returned++;
        }
        double fraction=(double)returned/n;
        SequenceKind kind;
        if(tb-ta>sequence.maxGapNs||tc-tb>sequence.maxGapNs)kind=SequenceKind.GAP;
        else if(first.kind==Kind.DUPLICATE&&second.kind==Kind.DUPLICATE&&span>=sequence.minFreezeSpanNs)
            kind=SequenceKind.FREEZE_CANDIDATE;
        else if(first.kind==Kind.EXPOSURE_STEP&&second.kind==Kind.EXPOSURE_STEP
                &&span<=sequence.maxFlashSpanNs&&fraction>=sequence.returnFraction
                &&((first.brighterFraction>=limits.exposureFraction&&second.darkerFraction>=limits.exposureFraction)
                ||(first.darkerFraction>=limits.exposureFraction&&second.brighterFraction>=limits.exposureFraction)))
            kind=SequenceKind.FLASH_CANDIDATE;
        else if(first.kind==Kind.EXPOSURE_STEP||first.kind==Kind.CUT_CANDIDATE
                ||second.kind==Kind.EXPOSURE_STEP||second.kind==Kind.CUT_CANDIDATE)
            kind=SequenceKind.DISCONTINUITY;
        else kind=SequenceKind.CONTINUE;
        return new SequenceEvidence(kind,first,second,span,fraction);
    }
}
