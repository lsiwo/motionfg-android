package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

/** A known instantaneous edit, not an inferred cut: two different high-contrast
 * stripe orientations and spacings, with no global motion mapping one into the other.
 * Use A before 1/2, B at and after 1/2. Shared colors are not evidence of a decision. */
final class EngineScriptedCutOracle {
    static final int W=640,H=360;
    private static final int[] DARK={17,23,24},LIGHT={232,242,226};
    private EngineScriptedCutOracle() {}
    private static int band(int x,int y,boolean newer) {
        return (newer?Math.floorDiv(2*x-y,43):(x+2*y)/29)&1;
    }
    static void source(ByteBuffer bytes,boolean newer) {
        if(bytes.capacity()!=4*W*H)throw new IllegalArgumentException("Expected 640x360 RGBA8");
        bytes.clear();
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){
            int[] color=band(x,y,newer)==0?DARK:LIGHT;
            for(int c:color)bytes.put((byte)c);
            bytes.put((byte)255);
        }
        bytes.flip();
    }
    static final class Scores {
        int changed,shared,expected,opposite,other,sharedWrong;
        String row(int tick) {
            return "\nMOTIONFG_SCRIPTED_CUT: tick="+tick+" expected_source="+(tick<6?"A":"B")
                    +" changed="+changed+" shared="+shared+" expected="+expected+" opposite="+opposite
                    +" other="+other+" shared_wrong="+sharedWrong+" scope=offscreen-only";
        }
    }
    static Scores score(ByteBuffer data,int tick) {
        if(data.limit()!=4*W*H||(tick!=3&&tick!=4&&tick!=6&&tick!=8&&tick!=9))
            throw new IllegalArgumentException("Unsupported cut geometry or phase");
        Scores s=new Scores();
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){
            int i=4*(y*W+x);
            if((data.get(i+3)&255)!=255)throw new IllegalStateException("Non-opaque scripted cut");
            boolean dark=true,light=true;
            for(int c=0;c<3;c++){
                int got=data.get(i+c)&255;
                // Permit one stored code from conversion through the RGBA16F
                // validation target. Endpoint color neighborhoods cannot overlap.
                dark&=Math.abs(got-DARK[c])<=1;
                light&=Math.abs(got-LIGHT[c])<=1;
            }
            int got=dark?0:light?1:-1;
            int a=band(x,y,false),b=band(x,y,true);
            if(a==b){
                s.shared++;
                if(got!=a)s.sharedWrong++;
            } else {
                s.changed++;
                if(got==(tick<6?a:b))s.expected++;
                else if(got<0)s.other++;
                else s.opposite++;
            }
        }
        return s;
    }
}
