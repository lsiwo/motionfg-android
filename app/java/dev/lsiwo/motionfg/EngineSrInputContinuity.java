package dev.lsiwo.motionfg;

/** Render-thread-confined identity of the actual source interpretation.
 * Compare values, not ColorSignal object identity. No per-frame allocation.
 */
final class EngineSrInputContinuity {
    private static final int SCREEN=0, DECODER_RGB=1, DECODER_YUV=2, DEMO=3;
    private int kind=-1, transfer, gamut;
    private boolean limited;

    boolean observeCapture(boolean decoder, boolean usesYuv, int nextTransfer,
            int nextGamut, boolean nextLimited) {
        if(usesYuv&&!decoder)throw new IllegalArgumentException("YUV requires decoder");
        return observe(decoder?(usesYuv?DECODER_YUV:DECODER_RGB):SCREEN,
                nextTransfer,nextGamut,nextLimited);
    }

    boolean observeDemo() { return observe(DEMO,0,0,false); }

    void reset() { kind=-1; }

    private boolean observe(int nextKind,int nextTransfer,int nextGamut,boolean nextLimited) {
        boolean changed=kind!=nextKind||transfer!=nextTransfer||gamut!=nextGamut||limited!=nextLimited;
        kind=nextKind;transfer=nextTransfer;gamut=nextGamut;limited=nextLimited;
        return changed;
    }
}
