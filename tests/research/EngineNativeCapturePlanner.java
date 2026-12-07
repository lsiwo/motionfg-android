package dev.lsiwo.motionfg;

/** Test-only planner over an accepted SDR capture pair. No display scheduling or GL. */
final class EngineNativeCapturePlanner {
    enum Status { READY, NO_PAIR, INVALID, STALE, POLICY_FALLBACK, OLDEST_DEADLINE }
    static final class Decision {
        final Status status;
        final EngineNativeMfgPolicy.Plan plan;
        final EngineNativeFrameBatch.Request request;
        private Decision(Status status,EngineNativeMfgPolicy.Plan plan,EngineNativeFrameBatch.Request request) {
            this.status=status;this.plan=plan;this.request=request;
        }
    }
    private EngineNativeCapturePlanner() {}
    static Decision choose(EngineNativeCapturePair.Offer pair,int requested,int previous,int cap,
            long now,long presentationBase,long displayPeriod,long maxAge,long pre,long flow,long perPhase,long reserve,
            double confidence,double[] minimum) {
        if(pair==null||pair.status!=EngineNativeCapturePair.Status.PAIRED)
            return new Decision(Status.NO_PAIR,null,null);
        EngineNativeCapturePair.Frame a=pair.older,b=pair.newer;
        if(now<b.time||maxAge<=0||cap<1||cap>4)
            return new Decision(Status.INVALID,null,null);
        if(now-a.time>maxAge)return new Decision(Status.STALE,null,null);
        boolean reduced=false;
        for(int limit=cap;limit>=1;) {
            EngineNativeMfgPolicy.Plan plan=EngineNativeMfgPolicy.choose(requested,previous,limit,false,
                    a.time,b.time,now,presentationBase,displayPeriod,maxAge,pre,flow,perPhase,reserve,confidence,minimum);
            if(plan.multiplier==1)return new Decision(reduced?Status.OLDEST_DEADLINE:Status.POLICY_FALLBACK,plan,null);
            long[] deadlines=plan.deadlines();
            // Every planned phase must still fit the oldest-source age bound at its deadline.
            if(deadlines[deadlines.length-1]-a.time>maxAge) {
                reduced=true;limit=plan.multiplier-1;continue;
            }
            EngineNativeFrameBatch.Identity id=new EngineNativeFrameBatch.Identity(b.generation,b.index);
            return new Decision(Status.READY,plan,plan.request(id,b.width,b.height,
                    EngineRgbReconstructionReference.Transfer.SRGB_REC709,a.pixels(),b.pixels()));
        }
        throw new AssertionError("Unreachable multiplier reduction");
    }
}
