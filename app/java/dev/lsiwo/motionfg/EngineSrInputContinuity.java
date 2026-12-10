package dev.lsiwo.motionfg;

/** Render-thread-confined identity of the actual source interpretation.
 * Compare values, not ColorSignal object identity. No per-frame allocation.
 */
final class EngineSrInputContinuity {
    private static final int SCREEN=0, DECODER_RGB=1, DECODER_YUV=2, DEMO=3;
    private int kind=-1, transfer, gamut;
    private boolean limited;
    private long sourceTimestampNs;

    boolean observeCapture(boolean decoder, boolean usesYuv, int nextTransfer,
            int nextGamut, boolean nextLimited) {
        if(usesYuv&&!decoder)throw new IllegalArgumentException("YUV requires decoder");
        return observe(decoder?(usesYuv?DECODER_YUV:DECODER_RGB):SCREEN,
                nextTransfer,nextGamut,nextLimited);
    }

    boolean observeDemo() { return observe(DEMO,0,0,false); }

    /** Raw producer timestamps are compared only within their own clock domain.
     * Invalid or non-increasing samples cannot seed the next temporal pair.
     * A valid sample after a long gap may become the new anchor.
     */
    boolean observeSourceTimestamp(long timestampNs,long maxGapNs) {
        if(maxGapNs<=0)throw new IllegalArgumentException("Invalid history gap");
        if(timestampNs<=0||(sourceTimestampNs>0&&timestampNs<=sourceTimestampNs)) {
            sourceTimestampNs=0;
            return true;
        }
        boolean reset=sourceTimestampNs==0||timestampNs-sourceTimestampNs>maxGapNs;
        sourceTimestampNs=timestampNs;
        return reset;
    }

    void reset() { kind=-1; sourceTimestampNs=0; }

    private boolean observe(int nextKind,int nextTransfer,int nextGamut,boolean nextLimited) {
        boolean changed=kind!=nextKind||transfer!=nextTransfer||gamut!=nextGamut||limited!=nextLimited;
        if(changed)sourceTimestampNs=0;
        kind=nextKind;transfer=nextTransfer;gamut=nextGamut;limited=nextLimited;
        return changed;
    }
}
