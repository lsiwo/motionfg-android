package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;

final class EngineNativeMotionReferenceTest {
    private static void check(boolean b) { if(!b) throw new AssertionError(); }
    private static void reject(Runnable r) {
        try { r.run(); } catch(IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid request accepted");
    }
    private static void parity(byte[] a,byte[] b) {
        check(a!=null && b!=null && a.length==b.length);
        ByteBuffer x=ByteBuffer.wrap(a),y=ByteBuffer.wrap(b);
        while(x.hasRemaining()) {
            check(x.getInt()==y.getInt()); check(x.getInt()==y.getInt());
            check(Math.abs(x.getDouble()-y.getDouble())<=2e-12);
            check(Math.abs(x.getDouble()-y.getDouble())<=2e-12);
        }
    }
    public static void main(String[] args) throws Exception {
        short[] pixel={0,42,255};
        check(EngineNativeMotionReference.encode(pixel,pixel,1,1,255).length==22);
        reject(()->EngineNativeMotionReference.encode(pixel,pixel,0,1,255));
        reject(()->EngineNativeMotionReference.encode(pixel,pixel,1,1,256));
        reject(()->EngineNativeMotionReference.encode(new short[]{-1,0,0},pixel,1,1,255));
        reject(()->EngineNativeMotionReference.encode(pixel,pixel,1,1,1024));
        byte[] zero=new byte[48];
        check(EngineNativeMotionReference.valid(zero,1,1));
        check(!EngineNativeMotionReference.valid(new byte[47],1,1));
        byte[] bad=zero.clone(); ByteBuffer.wrap(bad).putDouble(8,Double.NaN);
        check(!EngineNativeMotionReference.valid(bad,1,1));
        bad=zero.clone(); ByteBuffer.wrap(bad).putInt(0,1);
        check(!EngineNativeMotionReference.valid(bad,1,1));
        EngineNativeMotionReference bridge=EngineNativeMotionReference.open();
        if(args.length==0) {
            check(bridge==null);
            System.out.println("NATIVE_MOTION: unavailable fallback and protocol guards passed"); return;
        }
        check(bridge!=null);
        check(Arrays.equals(bridge.estimate(pixel,pixel,1,1,255),zero));
        if(args[0].equals("--shim-only")) {
            System.out.println("NATIVE_MOTION: local C/JNI fixture passed (not Rust parity)"); return;
        }
        int cases=0;
        for(int maximum:new int[]{255,1023}) for(int[] shape:new int[][]{{1,1},{17,19},{48,40},{64,64}}) {
            int w=shape[0],h=shape[1],n=w*h;
            short[] a=new short[3*n],b=new short[3*n];
            for(int i=0;i<n;i++) for(int c=0;c<3;c++)
                a[3*i+c]=(short)(((i/w/4)*73+(i%w/4)*19+c*137)% (maximum+1));
            for(int i=0;i<n;i++) System.arraycopy(a,3*(i/w*w+Math.max(0,i%w-12)),b,3*i,3);
            Process p=new ProcessBuilder(Path.of(args[0]).toAbsolutePath().toString(),"--rgb-trajectory").start();
            try {
                try(java.io.OutputStream stdin=p.getOutputStream()) { stdin.write(EngineNativeMotionReference.encode(a,b,w,h,maximum)); }
                byte[] expected=p.getInputStream().readAllBytes();
                check(p.waitFor()==0 && EngineNativeMotionReference.valid(expected,w,h));
                parity(bridge.estimate(a,b,w,h,maximum),expected); cases++;
            } finally { p.destroyForcibly(); }
        }
        System.out.println("NATIVE_MOTION: "+cases+" Rust CLI/JNI field parity cases passed");
    }
}
