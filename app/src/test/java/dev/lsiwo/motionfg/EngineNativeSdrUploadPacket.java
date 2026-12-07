package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

/** Immutable test-only SDR RGBA8 upload payload, bottom-left row origin. */
final class EngineNativeSdrUploadPacket {
    final int width,height;
    final long generation,sequence,target;
    private final byte[] rgba;
    EngineNativeSdrUploadPacket(int width,int height,long generation,long sequence,long target,short[] rgb) {
        long n=(long)width*height;
        if(width<=0||height<=0||n>4096||generation<0||sequence<0||target<0
                ||rgb==null||rgb.length!=3*n)
            throw new IllegalArgumentException("Invalid SDR upload metadata");
        this.width=width;this.height=height;this.generation=generation;this.sequence=sequence;this.target=target;
        rgba=new byte[(int)n*4];
        for(int y=0;y<height;y++)for(int x=0;x<width;x++) {
            int src=3*(y*width+x),dst=4*((height-1-y)*width+x);
            for(int c=0;c<3;c++) {
                short v=rgb[src+c];
                if(v<0||v>255)throw new IllegalArgumentException("Not an SDR code");
                rgba[dst+c]=(byte)v;
            }
            rgba[dst+3]=(byte)255;
        }
    }
    /** Caller-owned direct staging; reset position and limit to exact payload. */
    void copyInto(ByteBuffer dst) {
        if(dst==null||!dst.isDirect()||dst.isReadOnly()||dst.capacity()<rgba.length)
            throw new IllegalArgumentException("Invalid direct staging buffer");
        dst.clear();dst.put(rgba);dst.flip();
    }
}
