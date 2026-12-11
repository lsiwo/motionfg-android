package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Optional bounded RGB trajectory reference. Never invoke on the GL thread. */
final class EngineNativeMotionReference {
    static final int MAX_PIXELS=4096, RECORD_BYTES=24, ABI=1;
    private EngineNativeMotionReference() {}
    private static native int abiVersion();
    private static native byte[] solveTrajectory(byte[] request);

    /** Explicit probe only; absent/incompatible native library means unavailable. */
    static EngineNativeMotionReference open() {
        try {
            System.loadLibrary("motionfg_motion_jni");
            return abiVersion()==ABI ? new EngineNativeMotionReference() : null;
        } catch (LinkageError | SecurityException unavailable) { return null; }
    }

    static byte[] encode(short[] a, short[] b, int w, int h, int maximum) {
        long n=(long)w*h;
        if(w<=0 || h<=0 || n>MAX_PIXELS || (maximum!=255 && maximum!=1023)
                || a==null || b==null || a.length!=3*n || b.length!=3*n)
            throw new IllegalArgumentException("Invalid RGB geometry");
        ByteBuffer out=ByteBuffer.allocate(10+12*(int)n).order(ByteOrder.BIG_ENDIAN);
        out.putInt(w).putInt(h).putShort((short)maximum);
        for(short[] frame:new short[][]{a,b}) for(short c:frame) {
            if(c<0 || c>maximum) throw new IllegalArgumentException("Invalid RGB code");
            out.putShort(c);
        }
        return out.array();
    }

    static boolean valid(byte[] raw,int w,int h) {
        long count=(long)w*h;
        if(w<=0 || h<=0 || count>MAX_PIXELS || raw==null || raw.length!=48*count) return false;
        int n=(int)count;
        ByteBuffer in=ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        for(int i=0;i<2*n;i++) {
            int dx=in.getInt(),dy=in.getInt();
            double c=in.getDouble(),r=in.getDouble();
            int x=i%n%w,y=i%n/w;
            if(dx< -16 || dx>16 || dy< -16 || dy>16 || x+dx<0 || x+dx>=w
                    || y+dy<0 || y+dy>=h || !Double.isFinite(c) || !Double.isFinite(r)
                    || c<0 || c>1 || r<0 || r>1) return false;
        }
        return true;
    }

    /** Owned protocol bytes, or null on unavailable/malformed native output.
     * Caller must provide its own scheduling, freshness and GLES fallback. */
    byte[] estimate(short[] a,short[] b,int w,int h,int maximum) {
        byte[] request=encode(a,b,w,h,maximum);
        try {
            byte[] result=solveTrajectory(request);
            return valid(result,w,h) ? result : null;
        } catch (LinkageError unavailable) { return null; }
    }
}
