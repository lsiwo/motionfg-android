package dev.lsiwo.motionfg;

/** Research-only multiplier planning for the bounded native batch. All times are ns. */
final class EngineNativeMfgPolicy {
    enum Reason { SELECTED, INVALID, RESET, STALE, CAPACITY, CONFIDENCE, BUDGET }
    private EngineNativeMfgPolicy() {}

    static final class Plan {
        final int multiplier;
        final Reason reason;
        final long older, newer, now, maxAge, pre, flow, perPhase, reserve;
        private final long[] targets, deadlines;
        private Plan(int m, Reason reason, long older, long newer, long now, long maxAge,
                long pre, long flow, long perPhase, long reserve, long[] targets, long[] deadlines) {
            this.multiplier=m; this.reason=reason; this.older=older; this.newer=newer; this.now=now;
            this.maxAge=maxAge; this.pre=pre; this.flow=flow; this.perPhase=perPhase; this.reserve=reserve;
            this.targets=targets; this.deadlines=deadlines;
        }
        long[] targets() { return targets.clone(); }
        long[] deadlines() { return deadlines.clone(); }
        EngineNativeFrameBatch.Request request(EngineNativeFrameBatch.Identity id, int w, int h,
                EngineRgbReconstructionReference.Transfer tr, short[] a, short[] b) {
            if(multiplier==1) throw new IllegalStateException("No synthetic phases");
            return new EngineNativeFrameBatch.Request(id,w,h,tr,a,b,older,newer,targets,deadlines,
                    false,maxAge,pre,flow,perPhase*(multiplier-1),reserve);
        }
    }

    /** Caller supplies measured historical confidence, calibrated minimums for 2x/3x/4x,
     * thermal/quality cap, active display period and presentation time of the older endpoint.
     * This plans content phases, not guaranteed display-vsync slots. Never defer a real frame.
     * Costs include overhead and are conservative estimates, not measured here. */
    static Plan choose(int requested,int previous,int cap,boolean reset,long older,long newer,long now,
            long presentationBase,long displayPeriod,long maxAge,long pre,long flow,long perPhase,long reserve,
            double confidence,double[] minimum) {
        Reason reason=Reason.INVALID;
        if(requested>=1 && requested<=4 && previous>=1 && previous<=4 && cap>=1 && cap<=4
                && older>=0 && newer>older && now>=newer && presentationBase>=older && displayPeriod>0
                && maxAge>0 && pre>0 && flow>0 && perPhase>0 && reserve>0
                && Double.isFinite(confidence) && confidence>=0 && confidence<=1 && validMinimum(minimum)) {
            long gap=newer-older;
            if(reset || gap>100_000_000L) reason=Reason.RESET;
            else if(now-newer>maxAge) reason=Reason.STALE;
            else if(presentationBase>Long.MAX_VALUE-gap) reason=Reason.INVALID;
            else {
                reason=Reason.CAPACITY;
                int limit=Math.min(Math.min(requested,cap),Math.min(4,previous+1));
                for(int m=limit;m>=2;m--) {
                    if(gap/m<displayPeriod) continue;
                    if(confidence<minimum[m-2]) { if(reason==Reason.CAPACITY) reason=Reason.CONFIDENCE; continue; }
                    long[] targets=new long[m-1],deadlines=new long[m-1];
                    for(int i=1;i<m;i++) {
                        long offset=gap*i/m; // gap <= 100 ms; no overflow
                        targets[i-1]=older+offset; deadlines[i-1]=presentationBase+offset;
                    }
                    long earliest=deadlines[0];
                    if(perPhase>Long.MAX_VALUE/(m-1) || earliest<=now || deadlines[deadlines.length-1]-newer>maxAge
                            || !fits(earliest-now,pre,flow,perPhase*(m-1),reserve)) {
                        reason=Reason.BUDGET; continue;
                    }
                    return new Plan(m,Reason.SELECTED,older,newer,now,maxAge,pre,flow,perPhase,reserve,targets,deadlines);
                }
            }
        }
        return new Plan(1,reason,older,newer,now,maxAge,pre,flow,perPhase,reserve,new long[0],new long[0]);
    }
    private static boolean validMinimum(double[] min) {
        if(min==null || min.length!=3) return false;
        double last=0;
        for(double v:min) { if(!Double.isFinite(v) || v<last || v>1) return false; last=v; }
        return true;
    }
    private static boolean fits(long left,long... costs) {
        for(long cost:costs) { if(cost>left) return false; left-=cost; }
        return true;
    }
}
