package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

public final class EngineScriptedCutOracleTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args) {
        int bytes=640*360*4;
        ByteBuffer a=ByteBuffer.allocate(bytes),b=ByteBuffer.allocate(bytes),mix=ByteBuffer.allocate(bytes);
        EngineScriptedCutOracle.source(a,false);EngineScriptedCutOracle.source(b,true);
        int changed=0;
        for(int i=0;i<bytes;i+=4){
            if(a.get(i)!=b.get(i))changed++;
            for(int c=0;c<3;c++)mix.put(i+c,(byte)(((a.get(i+c)&255)+(b.get(i+c)&255))/2));
            mix.put(i+3,(byte)255);
        }
        check(changed==115154);
        for(int tick:new int[]{3,4,6,8,9}){
            EngineScriptedCutOracle.Scores correct=EngineScriptedCutOracle.score(tick<6?a:b,tick),
                    wrong=EngineScriptedCutOracle.score(tick<6?b:a,tick),
                    ghost=EngineScriptedCutOracle.score(mix,tick);
            check(correct.changed==changed&&correct.shared==115246&&correct.sharedWrong==0);
            check(correct.expected==changed&&correct.opposite+correct.other==0);
            check(wrong.opposite==changed&&wrong.expected+wrong.other+wrong.sharedWrong==0);
            check(ghost.other==changed&&ghost.expected+ghost.opposite+ghost.sharedWrong==0);
        }
        // First pixel is shared and dark in both sources. Changing its color cannot
        // count as choosing the other endpoint, and is visible separately.
        a.put(0,(byte)128);
        check(EngineScriptedCutOracle.score(a,3).sharedWrong==1);
        System.out.println("SCRIPTED_CUT_ORACLE_PASS: 5 phases, 115154 discriminative and 115246 shared pixels; hold/mix/corruption controls");
    }
}
