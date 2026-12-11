package dev.lsiwo.motionfg;

import java.util.Arrays;
import java.util.Random;

final class EngineSpatialSrReferenceTest {
    public static void main(String[] args) {
        Random rng = new Random(20261208L);
        int checked = 0;
        for (int scale = 2; scale <= 4; scale++) {
            for (int w = 1; w <= 9; w++) for (int h = 1; h <= 7; h++) {
                EngineSpatialSrReference sr = new EngineSpatialSrReference(w, h, scale);
                float[] in = new float[w * h * 3], out = new float[sr.outputLength()];
                for (int i = 0; i < in.length; i++) in[i] = rng.nextFloat();
                float[] original = in.clone();
                sr.reconstruct(in, out);
                check(Arrays.equals(in, original), "input immutable");
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) for (int c = 0; c < 3; c++) {
                    double sum = 0;
                    float lo = 1, hi = 0;
                    for (int yy = Math.max(0, y-1); yy <= Math.min(h-1,y+1); yy++)
                        for (int xx = Math.max(0,x-1); xx <= Math.min(w-1,x+1); xx++) {
                            float v = in[(yy*w+xx)*3+c]; lo = Math.min(lo,v); hi = Math.max(hi,v);
                        }
                    for (int dy=0;dy<scale;dy++) for(int dx=0;dx<scale;dx++) {
                        float v = out[((y*scale+dy)*w*scale+x*scale+dx)*3+c];
                        check(Float.isFinite(v) && v >= lo && v <= hi, "local color range");
                        sum += v;
                    }
                    check(Math.abs(sum/(scale*scale)-in[(y*w+x)*3+c]) <= 1e-6, "box mean");
                    checked++;
                }
                float[] repeat = new float[out.length]; sr.reconstruct(in, repeat);
                check(Arrays.equals(out, repeat), "reused scratch deterministic");
                for (int i=0;i<in.length;i++) in[i] = (i%3)*0.25f;
                sr.reconstruct(in,out);
                for (int i=0;i<out.length;i++) check(out[i]==(i%3)*0.25f,"flat RGB exact");
                in[0]=Float.NaN;
                expect(() -> sr.reconstruct(in,out));
            }
        }
        expect(() -> new EngineSpatialSrReference(Integer.MAX_VALUE,Integer.MAX_VALUE,4));
        expect(() -> new EngineSpatialSrReference(1,1,1));
        expect(() -> new EngineSpatialSrReference(512,512,2));
        EngineSpatialSrReference sr = new EngineSpatialSrReference(1,1,2);
        expect(() -> sr.reconstruct(new float[3],new float[1]));
        System.out.println("SPATIAL_SR_REFERENCE: " + checked + " RGB block-mean and range checks passed");
    }
    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    private static void expect(Runnable action) {
        try { action.run(); } catch(IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid SR input accepted");
    }
}
