package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

/** Analytic two-layer scene for the isolated GLES probe. No flow, masks, confidence,
 * renderer output or thresholds from the implementation are used to generate gold. */
final class EngineLayeredOcclusionOracle {
    static final int WIDTH=640, HEIGHT=360, DISTANCE=16;
    static final int LEFT=192, RIGHT=384, BOTTOM=96, TOP=256;
    static final String[] BANDS={"TRAIL_REVEALED","TRAIL_FOREGROUND","LEAD_COVERED","LEAD_BACKGROUND"};
    private EngineLayeredOcclusionOracle() {}

    // Disjoint RGB8 gamuts: rear in 16..79; front in 160..223. Opposite-layer
    // and out-of-both-gamuts counts complement, but do not replace, RGB error.
    private static int rear(int x,int y,int c) {
        return 16+((x*11+y*5+(x/9^y/13)*23+c*17)&63);
    }
    private static int front(int u,int v,int c) {
        return 160+((u*7+v*13+(u/7^v/9)*19+c*11)&63);
    }

    static void compose(ByteBuffer out,int shift) {
        if(shift<0||shift>DISTANCE||out.capacity()!=WIDTH*HEIGHT*4)
            throw new IllegalArgumentException("Unsupported layered fixture");
        // First paint the stationary textured rear plane. Then paint the nearer
        // opaque translating rectangle in sprite-local coordinates, as a separate blit.
        out.clear();
        for(int y=0;y<HEIGHT;y++)for(int x=0;x<WIDTH;x++){
            for(int c=0;c<3;c++)out.put((byte)rear(x,y,c));
            out.put((byte)255);
        }
        for(int v=0;v<TOP-BOTTOM;v++)for(int u=0;u<RIGHT-LEFT;u++){
            int i=4*((BOTTOM+v)*WIDTH+LEFT+shift+u);
            for(int c=0;c<3;c++)out.put(i+c,(byte)front(u,v,c));
        }
        out.flip();
    }

    static final class Scores {
        final int[] pixels=new int[4],wrong=new int[4],other=new int[4];
        final long[] sad=new long[4];
        String rows(int shift) {
            StringBuilder s=new StringBuilder();
            for(int i=0;i<4;i++)s.append("\nMOTIONFG_LAYERED_EDGE: shift=").append(shift)
                .append(" band=").append(BANDS[i]).append(" pixels=").append(pixels[i])
                .append(" wrong_layer=").append(wrong[i]).append(" outside_gamuts=").append(other[i])
                .append(" rgb_sad=").append(sad[i]).append(" scope=offscreen-only");
            return s.toString();
        }
    }

    static Scores score(ByteBuffer image,int shift) {
        if((shift!=4&&shift!=8&&shift!=12)||image.limit()!=WIDTH*HEIGHT*4)
            throw new IllegalArgumentException("Unsupported layered comparison");
        Scores result=new Scores();
        // Include *every* pixel of the two swept edges, and no stationary area
        // that could dilute their error. These masks follow the known geometry,
        // never the GPU's flow or an error threshold chosen after the run.
        for(int edge=0;edge<2;edge++)for(int dx=0;dx<DISTANCE;dx++){
            int x=(edge==0?LEFT:RIGHT)+dx;
            int band=2*edge+(dx<shift?0:1);
            boolean expectFront=(band==1||band==2);
            for(int y=BOTTOM;y<TOP;y++){
                int i=4*(y*WIDTH+x);
                if((image.get(i+3)&255)!=255)throw new IllegalStateException("Non-opaque layered output");
                boolean rearGamut=true,frontGamut=true;
                for(int c=0;c<3;c++){
                    int got=image.get(i+c)&255;
                    rearGamut&=got>=16&&got<=79;
                    frontGamut&=got>=160&&got<=223;
                    int expected=expectFront?front(x-LEFT-shift,y-BOTTOM,c):rear(x,y,c);
                    result.sad[band]+=Math.abs(got-expected);
                }
                if(!rearGamut&&!frontGamut)result.other[band]++;
                else if(expectFront!=frontGamut)result.wrong[band]++;
                result.pixels[band]++;
            }
        }
        return result;
    }
}
