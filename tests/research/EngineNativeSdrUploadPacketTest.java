package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.util.Arrays;

final class EngineNativeSdrUploadPacketTest {
    private static int checks;
    private static void check(boolean ok) {if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void invalid(Runnable r) {
        try {r.run();}catch(IllegalArgumentException expected){checks++;return;}
        throw new AssertionError("Invalid input accepted");
    }
    public static void main(String[] args) {
        short[] rgb={255,128,9,10,11,12,1,2,3,4,5,6};
        EngineNativeSdrUploadPacket p=new EngineNativeSdrUploadPacket(2,2,4,7,9,rgb);
        rgb[0]=0;
        ByteBuffer b=ByteBuffer.allocateDirect(32);
        b.position(3);b.limit(5);p.copyInto(b);
        check(b.position()==0&&b.limit()==16);
        byte[] raw=new byte[16];b.get(raw);
        check(Arrays.equals(raw,new byte[]{1,2,3,-1,4,5,6,-1,-1,-128,9,-1,10,11,12,-1}));
        EngineNativeCapturePair.Frame frame=new EngineNativeCapturePair.Frame(4,7,9,2,2,raw);
        check(Arrays.equals(frame.pixels(),new short[]{255,128,9,10,11,12,1,2,3,4,5,6}));
        check(p.generation==4&&p.sequence==7&&p.target==9&&p.width==2&&p.height==2);
        invalid(()->p.copyInto(ByteBuffer.allocate(16)));
        invalid(()->p.copyInto(ByteBuffer.allocateDirect(15)));
        invalid(()->p.copyInto(ByteBuffer.allocateDirect(16).asReadOnlyBuffer()));
        invalid(()->new EngineNativeSdrUploadPacket(1,1,0,0,0,new short[]{0,256,1}));
        invalid(()->new EngineNativeSdrUploadPacket(1,1,0,0,0,new short[]{-1,0,1}));
        invalid(()->new EngineNativeSdrUploadPacket(1,1,0,0,0,new short[2]));
        invalid(()->new EngineNativeSdrUploadPacket(65,64,0,0,0,new short[3]));
        invalid(()->new EngineNativeSdrUploadPacket(1,1,-1,0,0,new short[3]));
        System.out.println("NATIVE_SDR_UPLOAD_PACKET: "+checks+" checks passed");
    }
}
