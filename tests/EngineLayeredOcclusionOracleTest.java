package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

public final class EngineLayeredOcclusionOracleTest {
    private static void check(boolean v){if(!v)throw new AssertionError();}
    private static ByteBuffer frame(int shift) {
        ByteBuffer b=ByteBuffer.allocate(640*360*4);
        EngineLayeredOcclusionOracle.compose(b,shift);return b;
    }
    public static void main(String[] args) {
        ByteBuffer a=frame(0),b=frame(16),blend=ByteBuffer.allocate(640*360*4);
        // Deliberately impossible in either RGB gamut. A neutral placeholder
        // or washed-out edge must not silently count as the correct surface.
        for(int p=0;p<640*360;p++)blend.put((byte)120).put((byte)120).put((byte)120).put((byte)255);
        blend.flip();
        int comparisons=0;
        for(int s:new int[]{4,8,12}){
            ByteBuffer exact=frame(s);
            EngineLayeredOcclusionOracle.Scores ref=EngineLayeredOcclusionOracle.score(exact,s),
                    old=EngineLayeredOcclusionOracle.score(a,s),next=EngineLayeredOcclusionOracle.score(b,s),
                    ghost=EngineLayeredOcclusionOracle.score(blend,s);
            for(int band=0;band<4;band++){
                boolean changed=band==0||band==2;
                int pixels=(changed?s:(16-s))*160;
                check(ref.pixels[band]==pixels&&ref.sad[band]==0&&ref.wrong[band]==0&&ref.other[band]==0);
                check(old.wrong[band]==(changed?pixels:0)&&next.wrong[band]==(changed?0:pixels));
                check(old.other[band]+next.other[band]==0);
                check((changed?old:next).sad[band]>=3L*81*pixels);
                check(ghost.wrong[band]==0&&ghost.other[band]==pixels&&ghost.sad[band]>0);
                comparisons+=pixels;
            }
            // Force one wrong-layer pixel on one specific edge, and only there.
            // Coordinate is the new left edge's first foreground pixel.
            int off=4*(96*640+192+s);
            for(int c=0;c<3;c++)exact.put(off+c,(byte)32);
            EngineLayeredOcclusionOracle.Scores one=EngineLayeredOcclusionOracle.score(exact,s);
            for(int j=0;j<4;j++)check(one.wrong[j]==(j==1?1:0)&&one.other[j]==0);
            exact.put(off+3,(byte)128);
            try {EngineLayeredOcclusionOracle.score(exact,s);throw new AssertionError("Invalid alpha accepted");}
            catch(IllegalStateException expected){/* nonopaque output is not a valid RGB8 probe */}
        }
        check(comparisons==15360);
        System.out.println("LAYERED_EDGE_ORACLE_PASS: 3 phases, 4 disjoint bands, 15360 pixel samples, exact/A/B/gamut/single-pixel/alpha controls");
    }
}
