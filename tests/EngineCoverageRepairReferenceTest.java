package dev.lsiwo.motionfg;

import java.io.DataInputStream;
import java.util.Arrays;

final class EngineCoverageRepairReferenceTest {
    private static void reject(Runnable r) {
        try { r.run(); } catch(IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid input accepted");
    }
    public static void main(String[] args) throws Exception {
        DataInputStream in=new DataInputStream(System.in);
        byte[] digest=new byte[32],raw=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        in.readFully(digest);in.readFully(raw);
        EngineNeuralFusionReference m=EngineNeuralFusionReference.load(raw,digest,
                EngineNeuralFusionReference.Kind.COVERAGE_REPAIR);
        int count=in.readInt(),pixels=0,changed=0;
        if(count!=15) throw new AssertionError("Unexpected fixture count");
        for(int c=0;c<count;c++) {
            int w=in.readInt(),h=in.readInt(),n=Math.multiplyExact(w,h);
            double phase=in.readDouble();
            if(n<1 || n>EngineCoverageRepairReference.MAX_PIXELS) throw new AssertionError("Invalid fixture");
            byte[] a=new byte[n],b=new byte[n];
            in.readFully(a);in.readFully(b);
            int[][] vectors=new int[4][n];
            double[][] rel=new double[2][n];
            for(int d=0;d<2;d++) for(int i=0;i<n;i++) {
                vectors[2*d][i]=in.readInt();vectors[2*d+1][i]=in.readInt();
                rel[d][i]=in.readDouble();
            }
            byte[] base=null;
            for(EngineCoverageRepairReference.Mode mode:EngineCoverageRepairReference.Mode.values()) {
                byte[] expected=new byte[n];
                in.readFully(expected);
                byte[] actual=EngineCoverageRepairReference.render(a,b,w,h,phase,16_000_000L,false,
                        vectors[0],vectors[1],rel[0],vectors[2],vectors[3],rel[1],m,mode);
                for(int i=0;i<n;i++) if(expected[i]!=actual[i])
                    throw new AssertionError("Coverage parity mismatch fixture="+c+" mode="+mode
                            +" pixel="+i+" expected="+(expected[i]&255)+" actual="+(actual[i]&255));
                if(mode==EngineCoverageRepairReference.Mode.BASELINE) base=actual;
                else if(mode==EngineCoverageRepairReference.Mode.LEARNED)
                    for(int i=0;i<n;i++) if(actual[i]!=base[i]) changed++;
                pixels+=n;
            }
        }
        if(in.read()!=-1) throw new AssertionError("Trailing fixture data");
        if(changed==0) throw new AssertionError("No learned correction exercised");
        byte[] a={17},b={42};
        byte[] fallback=EngineCoverageRepairReference.render(a,b,1,1,.5,1,true,
                null,null,null,null,null,null,null,EngineCoverageRepairReference.Mode.LEARNED);
        if(!Arrays.equals(fallback,b)||fallback==b) throw new AssertionError("Reset ownership");
        byte[] gap=EngineCoverageRepairReference.render(a,b,1,1,.5,100_000_001L,false,
                null,null,null,null,null,null,null,EngineCoverageRepairReference.Mode.LEARNED);
        if(!Arrays.equals(gap,b)) throw new AssertionError("Gap fallback");
        byte[] endpoint=EngineCoverageRepairReference.render(a,b,1,1,0.,1,false,
                null,null,null,null,null,null,null,EngineCoverageRepairReference.Mode.LEARNED);
        if(!Arrays.equals(endpoint,a)||endpoint==a) throw new AssertionError("Endpoint ownership");
        reject(()->EngineCoverageRepairReference.render(a,b,1,1,.5,1,false,
                null,null,null,null,null,null,m,EngineCoverageRepairReference.Mode.LEARNED));
        reject(()->EngineCoverageRepairReference.render(a,b,1,1,.5,1,false,
                new int[]{5},new int[]{0},new double[]{1},new int[]{0},new int[]{0},new double[]{1},
                m,EngineCoverageRepairReference.Mode.LEARNED));
        reject(()->EngineCoverageRepairReference.render(a,b,1,1,.5,1,false,
                new int[]{0},new int[]{0},new double[]{Double.NaN},new int[]{0},new int[]{0},new double[]{1},
                m,EngineCoverageRepairReference.Mode.LEARNED));
        System.out.println("COVERAGE_JAVA_PARITY frames="+(count*3)+" pixels="+pixels
                +" learned_changed_pixels="+changed+" exact_code_parity=true");
    }
}
